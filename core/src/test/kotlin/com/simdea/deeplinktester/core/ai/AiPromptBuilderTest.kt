package com.simdea.deeplinktester.core.ai

import com.simdea.deeplinktester.core.diagnostics.AasaValidationResult
import com.simdea.deeplinktester.core.diagnostics.AssetLinksValidationResult
import com.simdea.deeplinktester.core.diagnostics.AttributionDecoder
import com.simdea.deeplinktester.core.diagnostics.CheckStatus
import com.simdea.deeplinktester.core.diagnostics.HopHintType
import com.simdea.deeplinktester.core.diagnostics.RedirectHop
import com.simdea.deeplinktester.core.diagnostics.RedirectTraceResult
import com.simdea.deeplinktester.core.diagnostics.ValidationCheck
import com.simdea.deeplinktester.core.model.ExtraType
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.core.model.IntentExtra
import com.simdea.deeplinktester.core.template.EnvironmentVariableValue
import com.simdea.deeplinktester.core.template.TemplateResolver
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiPromptBuilderTest {

    @Test
    fun `buildDiagnosticPrompt redacts secret variables across URI, intent extras, trace hops, and validation checks`() {
        val secrets = mapOf(
            "auth_token" to EnvironmentVariableValue("sk_live_super_secret_98765", isSecret = true),
            "session_id" to EnvironmentVariableValue("sess_abc123xyz", isSecret = true),
            "public_host" to EnvironmentVariableValue("shop.example.com", isSecret = false)
        )

        val rawUrl = "https://shop.example.com/checkout?token=sk_live_super_secret_98765&sid=sess_abc123xyz"
        val attribution = AttributionDecoder.decode(rawUrl)
        val trace = RedirectTraceResult(
            initialUrl = rawUrl,
            finalUrl = "myapp://checkout?token=sk_live_super_secret_98765",
            userAgent = "Android",
            totalHops = 2,
            totalLatencyMs = 45,
            loopDetected = false,
            maxHopsReached = false,
            hasHttpsDowngrade = false,
            customSchemeHandoff = "myapp://checkout?token=sk_live_super_secret_98765",
            hops = listOf(
                RedirectHop(
                    hopIndex = 0,
                    url = rawUrl,
                    statusCode = 302,
                    location = "myapp://checkout?token=sk_live_super_secret_98765",
                    hintType = HopHintType.CUSTOM_SCHEME_HANDOFF,
                    queryParams = mapOf("token" to "sk_live_super_secret_98765"),
                    attribution = attribution,
                    error = "Auth failed for sess_abc123xyz"
                )
            ),
            aggregatedAttribution = attribution
        )

        val context = DiagnosticContext(
            uri = rawUrl,
            intentConfig = IntentConfig(
                targetPackage = "com.shop.app",
                extras = listOf(
                    IntentExtra("Authorization", ExtraType.STRING, "Bearer sk_live_super_secret_98765"),
                    IntentExtra("session", ExtraType.STRING, "sess_abc123xyz"),
                    IntentExtra("env", ExtraType.STRING, "staging")
                )
            ),
            launchOutcome = "NoMatchingHandler",
            launchError = "ActivityNotFoundException for token=sk_live_super_secret_98765",
            assetLinks = AssetLinksValidationResult(
                url = "https://shop.example.com/.well-known/assetlinks.json",
                status = CheckStatus.FAIL,
                checks = listOf(
                    ValidationCheck("c1", "Check", CheckStatus.FAIL, "Rejected sess_abc123xyz")
                ),
                rawJson = """{"debug_secret":"sk_live_super_secret_98765"}"""
            ),
            aasa = AasaValidationResult(
                url = "https://shop.example.com/.well-known/apple-app-site-association",
                status = CheckStatus.PASS,
                checks = emptyList(),
                testedPath = "/checkout?sid=sess_abc123xyz"
            ),
            attribution = attribution,
            redirectTrace = trace,
            diagnosticNotes = "User token sk_live_super_secret_98765 leaked in notes",
            secretVariables = secrets
        )

        val prompt = AiPromptBuilder.buildDiagnosticPrompt(context)

        assertFalse(prompt.userPrompt.contains("sk_live_super_secret_98765"))
        assertFalse(prompt.userPrompt.contains("sess_abc123xyz"))
        assertTrue(prompt.userPrompt.contains(TemplateResolver.REDACTED_PLACEHOLDER))
        assertTrue(prompt.userPrompt.contains("shop.example.com"))
        assertTrue(prompt.userPrompt.contains("staging"))
        assertTrue(prompt.systemInstruction.contains("probableRootCauses"))
    }

    @Test
    fun `buildAttributionAuditPrompt redacts secrets passed via extraSecrets`() {
        val extraSecrets = mapOf(
            "api_key" to EnvironmentVariableValue("key_secret_445566", isSecret = true)
        )
        val url = "https://click.example.com/ad?utm_source=meta&api_key=key_secret_445566&af_dp=myapp%3A%2F%2Fhome"
        val input = AttributionAuditInput(
            url = url,
            decodedAttribution = AttributionDecoder.decode(url),
            intentConfig = IntentConfig(
                extras = listOf(IntentExtra("key", ExtraType.STRING, "key_secret_445566"))
            )
        )

        val prompt = AiPromptBuilder.buildAttributionAuditPrompt(input, extraSecrets)

        assertFalse(prompt.userPrompt.contains("key_secret_445566"))
        assertTrue(prompt.userPrompt.contains(TemplateResolver.REDACTED_PLACEHOLDER))
        assertTrue(prompt.userPrompt.contains("utm_source"))
        assertTrue(prompt.userPrompt.contains("meta"))
        assertTrue(prompt.systemInstruction.contains("plainEnglishSummary"))
    }

    @Test
    fun `buildTestSuitePrompt includes mode, target package, categories, and redacted specification`() {
        val input = TestSuiteGenerationInput(
            mode = TestSuiteInputMode.INTENT_FILTER_XML,
            content = """
                <intent-filter android:autoVerify="true">
                    <data android:scheme="https" android:host="shop.example.com" android:pathPrefix="/deal" />
                </intent-filter>
                <!-- internal token: secret_xml_token -->
            """.trimIndent(),
            targetPackage = "com.shop.app",
            maxCases = 6,
            includeEdgeCases = true,
            includeSecurityFuzz = false,
            includeAttribution = true,
            secretVariables = mapOf(
                "xml_tok" to EnvironmentVariableValue("secret_xml_token", isSecret = true)
            )
        )

        val prompt = AiPromptBuilder.buildTestSuitePrompt(input)

        assertFalse(prompt.userPrompt.contains("secret_xml_token"))
        assertTrue(prompt.userPrompt.contains("INTENT_FILTER_XML"))
        assertTrue(prompt.userPrompt.contains("com.shop.app"))
        assertTrue(prompt.userPrompt.contains("HAPPY_PATH, EDGE_CASE, ATTRIBUTION"))
        assertFalse(prompt.userPrompt.contains("SECURITY_FUZZ"))
    }
}
