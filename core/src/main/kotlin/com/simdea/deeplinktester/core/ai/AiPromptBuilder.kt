package com.simdea.deeplinktester.core.ai

import com.simdea.deeplinktester.core.diagnostics.AasaValidationResult
import com.simdea.deeplinktester.core.diagnostics.AssetLinksValidationResult
import com.simdea.deeplinktester.core.diagnostics.DecodedAttribution
import com.simdea.deeplinktester.core.diagnostics.RedirectHop
import com.simdea.deeplinktester.core.diagnostics.RedirectTraceResult
import com.simdea.deeplinktester.core.diagnostics.ValidationCheck
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.core.template.EnvironmentVariableValue
import com.simdea.deeplinktester.core.template.TemplateResolver
import kotlinx.serialization.json.Json

/**
 * Structured prompt pair ready for submission to any LLM provider.
 */
data class AiPrompt(
    val systemInstruction: String,
    val userPrompt: String
)

/**
 * Builds privacy-safe, structured prompts for all AI Copilot workflows.
 * Every URI, Intent extra, redirect hop, and diagnostic payload passes through
 * [TemplateResolver.redactSecrets] before prompt assembly.
 */
object AiPromptBuilder {

    private const val MAX_RAW_JSON_CHARS = 2500

    private val compactJson = Json {
        encodeDefaults = false
        prettyPrint = true
    }

    fun redactDiagnosticContext(
        context: DiagnosticContext,
        extraSecrets: Map<String, EnvironmentVariableValue> = emptyMap()
    ): DiagnosticContext {
        val secrets = mergeSecrets(context.secretVariables, extraSecrets)
        return context.copy(
            uri = redact(context.uri, secrets),
            intentConfig = redactIntentConfig(context.intentConfig, secrets),
            launchOutcome = context.launchOutcome?.let { redact(it, secrets) },
            launchError = context.launchError?.let { redact(it, secrets) },
            resolvedPackage = context.resolvedPackage?.let { redact(it, secrets) },
            resolvedActivity = context.resolvedActivity?.let { redact(it, secrets) },
            expectedPackageName = context.expectedPackageName?.let { redact(it, secrets) },
            expectedSha256 = context.expectedSha256?.let { redact(it, secrets) },
            expectedBundleId = context.expectedBundleId?.let { redact(it, secrets) },
            redirectTrace = context.redirectTrace?.let { redactRedirectTrace(it, secrets) },
            assetLinks = context.assetLinks?.let { redactAssetLinks(it, secrets) },
            aasa = context.aasa?.let { redactAasa(it, secrets) },
            attribution = context.attribution?.let { redactAttribution(it, secrets) },
            diagnosticNotes = context.diagnosticNotes?.let { redact(it, secrets) },
            secretVariables = emptyMap()
        )
    }

    fun redactTestSuiteInput(
        input: TestSuiteGenerationInput,
        extraSecrets: Map<String, EnvironmentVariableValue> = emptyMap()
    ): TestSuiteGenerationInput {
        val secrets = mergeSecrets(input.secretVariables, extraSecrets)
        return input.copy(
            content = redact(input.content, secrets),
            targetPackage = input.targetPackage?.let { redact(it, secrets) },
            secretVariables = emptyMap()
        )
    }

    fun redactAttributionAuditInput(
        input: AttributionAuditInput,
        extraSecrets: Map<String, EnvironmentVariableValue> = emptyMap()
    ): AttributionAuditInput {
        val secrets = mergeSecrets(input.secretVariables, extraSecrets)
        return input.copy(
            url = redact(input.url, secrets),
            decodedAttribution = input.decodedAttribution?.let { redactAttribution(it, secrets) },
            redirectTrace = input.redirectTrace?.let { redactRedirectTrace(it, secrets) },
            intentConfig = input.intentConfig?.let { redactIntentConfig(it, secrets) },
            secretVariables = emptyMap()
        )
    }

    fun buildDiagnosticPrompt(
        context: DiagnosticContext,
        extraSecrets: Map<String, EnvironmentVariableValue> = emptyMap()
    ): AiPrompt {
        val safeContext = redactDiagnosticContext(context, extraSecrets)
        val systemInstruction = """
            You are an expert Android App Links, iOS Universal Links, and mobile deep-linking engineer.
            Analyze the provided redacted diagnostic context and produce concrete, actionable root causes and exact fixes
            (e.g., AndroidManifest.xml <intent-filter>, /.well-known/assetlinks.json, apple-app-site-association, or server redirect rules).
            Never fabricate secret values or ask for credentials.
            Respond strictly with a single JSON object matching this schema:
            {
              "summary": "string",
              "probableRootCauses": [
                { "title": "string", "explanation": "string", "severity": "CRITICAL|HIGH|MEDIUM|LOW|INFO" }
              ],
              "recommendedFixes": [
                { "title": "string", "language": "xml|json|bash|nginx|kotlin", "code": "string" }
              ],
              "verificationSteps": ["string"]
            }
        """.trimIndent()

        val serializedContext = compactJson.encodeToString(DiagnosticContext.serializer(), safeContext)
        val userPrompt = buildString {
            appendLine("Diagnose why this deep link failed or behaved unexpectedly.")
            appendLine()
            appendLine("Diagnostic Context JSON:")
            appendLine(serializedContext)
        }.trim()

        return AiPrompt(systemInstruction = systemInstruction, userPrompt = userPrompt)
    }

    fun buildTestSuitePrompt(
        input: TestSuiteGenerationInput,
        extraSecrets: Map<String, EnvironmentVariableValue> = emptyMap()
    ): AiPrompt {
        val safeInput = redactTestSuiteInput(input, extraSecrets)
        val effectiveMaxCases = safeInput.maxCases.coerceIn(1, 20)

        val systemInstruction = """
            You are a QA and Android security engineer specializing in deep links and Intent testing.
            Generate up to $effectiveMaxCases runnable deep link test cases from the input specification.
            Ensure every URI is syntactically valid per RFC 3986 (optionally using {{variable}} template placeholders where appropriate).
            Respond strictly with a single JSON object matching this schema:
            {
              "suggestedCollectionName": "string",
              "cases": [
                {
                  "title": "string",
                  "uri": "string",
                  "intentConfig": {
                    "action": "android.intent.action.VIEW",
                    "categories": ["android.intent.category.BROWSABLE"],
                    "flags": ["FLAG_ACTIVITY_NEW_TASK"],
                    "targetPackage": "string or null",
                    "targetComponent": "string or null",
                    "mimeType": "string or null",
                    "extras": [{ "key": "string", "type": "STRING|INT|LONG|BOOLEAN|FLOAT|URI", "value": "string" }]
                  },
                  "rationale": "string",
                  "category": "HAPPY_PATH|EDGE_CASE|SECURITY_FUZZ|ATTRIBUTION"
                }
              ]
            }
        """.trimIndent()

        val enabledCategories = buildList {
            add("HAPPY_PATH")
            if (safeInput.includeEdgeCases) add("EDGE_CASE")
            if (safeInput.includeSecurityFuzz) add("SECURITY_FUZZ")
            if (safeInput.includeAttribution) add("ATTRIBUTION")
        }

        val userPrompt = buildString {
            appendLine("Input Mode: ${safeInput.mode.name}")
            safeInput.targetPackage?.takeIf { it.isNotBlank() }?.let {
                appendLine("Target Package: $it")
            }
            appendLine("Max Cases: $effectiveMaxCases")
            appendLine("Requested Categories: ${enabledCategories.joinToString(", ")}")
            appendLine()
            appendLine("Specification:")
            appendLine(safeInput.content)
        }.trim()

        return AiPrompt(systemInstruction = systemInstruction, userPrompt = userPrompt)
    }

    fun buildAttributionAuditPrompt(
        input: AttributionAuditInput,
        extraSecrets: Map<String, EnvironmentVariableValue> = emptyMap()
    ): AiPrompt {
        val safeInput = redactAttributionAuditInput(input, extraSecrets)
        val systemInstruction = """
            You are a mobile growth & attribution engineering specialist (Branch, AppsFlyer OneLink, Adjust, UTM, Firebase/App Links).
            Explain what the marketing link does in plain English, highlight double-encoding issues, broken fallbacks, or dropped tracking parameters across redirect hops.
            Respond strictly with a single JSON object matching this schema:
            {
              "plainEnglishSummary": "string",
              "warnings": [
                { "title": "string", "details": "string", "severity": "CRITICAL|HIGH|MEDIUM|LOW|INFO" }
              ],
              "droppedParamsAcrossHops": ["string"]
            }
        """.trimIndent()

        val serializedInput = compactJson.encodeToString(AttributionAuditInput.serializer(), safeInput)
        val userPrompt = buildString {
            appendLine("Audit this marketing/attribution link and its redirect hops.")
            appendLine()
            appendLine("Attribution Audit Input JSON:")
            appendLine(serializedInput)
        }.trim()

        return AiPrompt(systemInstruction = systemInstruction, userPrompt = userPrompt)
    }

    private fun mergeSecrets(
        primary: Map<String, EnvironmentVariableValue>,
        secondary: Map<String, EnvironmentVariableValue>
    ): Map<String, EnvironmentVariableValue> {
        if (primary.isEmpty()) return secondary
        if (secondary.isEmpty()) return primary
        return LinkedHashMap<String, EnvironmentVariableValue>(primary.size + secondary.size).apply {
            putAll(primary)
            putAll(secondary)
        }
    }

    private fun redact(value: String, secrets: Map<String, EnvironmentVariableValue>): String =
        TemplateResolver.redactSecrets(value, secrets)

    private fun redactIntentConfig(
        config: IntentConfig,
        secrets: Map<String, EnvironmentVariableValue>
    ): IntentConfig = config.copy(
        action = redact(config.action, secrets),
        categories = config.categories.map { redact(it, secrets) },
        targetPackage = config.targetPackage?.let { redact(it, secrets) },
        targetComponent = config.targetComponent?.let { redact(it, secrets) },
        mimeType = config.mimeType?.let { redact(it, secrets) },
        extras = config.extras.map { extra ->
            extra.copy(
                key = redact(extra.key, secrets),
                value = redact(extra.value, secrets)
            )
        }
    )

    private fun redactAttribution(
        attribution: DecodedAttribution,
        secrets: Map<String, EnvironmentVariableValue>
    ): DecodedAttribution = attribution.copy(
        url = redact(attribution.url, secrets),
        sourceParam = attribution.sourceParam?.let { redact(it, secrets) },
        utm = redactMapValues(attribution.utm, secrets),
        branch = redactMapValues(attribution.branch, secrets),
        appsflyer = redactMapValues(attribution.appsflyer, secrets),
        adjust = redactMapValues(attribution.adjust, secrets),
        otherParams = redactMapValues(attribution.otherParams, secrets),
        nestedUrls = attribution.nestedUrls.map { redactAttribution(it, secrets) },
        doubleEncodedFlags = attribution.doubleEncodedFlags.map { redact(it, secrets) }
    )

    private fun redactRedirectTrace(
        trace: RedirectTraceResult,
        secrets: Map<String, EnvironmentVariableValue>
    ): RedirectTraceResult = trace.copy(
        initialUrl = redact(trace.initialUrl, secrets),
        finalUrl = redact(trace.finalUrl, secrets),
        customSchemeHandoff = trace.customSchemeHandoff?.let { redact(it, secrets) },
        hops = trace.hops.map { hop -> redactRedirectHop(hop, secrets) },
        aggregatedAttribution = redactAttribution(trace.aggregatedAttribution, secrets)
    )

    private fun redactRedirectHop(
        hop: RedirectHop,
        secrets: Map<String, EnvironmentVariableValue>
    ): RedirectHop = hop.copy(
        url = redact(hop.url, secrets),
        location = hop.location?.let { redact(it, secrets) },
        queryParams = redactMapValues(hop.queryParams, secrets),
        addedParams = hop.addedParams.map { redact(it, secrets) },
        droppedParams = hop.droppedParams.map { redact(it, secrets) },
        changedParams = hop.changedParams.map { redact(it, secrets) },
        attribution = redactAttribution(hop.attribution, secrets),
        error = hop.error?.let { redact(it, secrets) }
    )

    private fun redactAssetLinks(
        assetLinks: AssetLinksValidationResult,
        secrets: Map<String, EnvironmentVariableValue>
    ): AssetLinksValidationResult = assetLinks.copy(
        url = redact(assetLinks.url, secrets),
        checks = redactChecks(assetLinks.checks, secrets),
        rawJson = assetLinks.rawJson?.let { redact(it, secrets).take(MAX_RAW_JSON_CHARS) }
    )

    private fun redactAasa(
        aasa: AasaValidationResult,
        secrets: Map<String, EnvironmentVariableValue>
    ): AasaValidationResult = aasa.copy(
        url = redact(aasa.url, secrets),
        testedPath = aasa.testedPath?.let { redact(it, secrets) },
        checks = redactChecks(aasa.checks, secrets),
        rawJson = aasa.rawJson?.let { redact(it, secrets).take(MAX_RAW_JSON_CHARS) }
    )

    private fun redactChecks(
        checks: List<ValidationCheck>,
        secrets: Map<String, EnvironmentVariableValue>
    ): List<ValidationCheck> = checks.map { check ->
        check.copy(
            label = redact(check.label, secrets),
            details = redact(check.details, secrets)
        )
    }

    private fun redactMapValues(
        source: Map<String, String>,
        secrets: Map<String, EnvironmentVariableValue>
    ): Map<String, String> {
        if (source.isEmpty()) return source
        return source.entries.associate { (key, value) ->
            redact(key, secrets) to redact(value, secrets)
        }
    }
}
