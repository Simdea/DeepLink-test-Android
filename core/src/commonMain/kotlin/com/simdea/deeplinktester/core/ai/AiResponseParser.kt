package com.simdea.deeplinktester.core.ai

import com.simdea.deeplinktester.core.adb.AdbCommandCodec
import com.simdea.deeplinktester.core.model.ExtraType
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.core.model.IntentExtra
import com.simdea.deeplinktester.core.model.IntentFlag
import com.simdea.deeplinktester.core.validation.UriValidationResult
import com.simdea.deeplinktester.core.validation.UriValidator
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Parses LLM JSON responses (including Markdown-fenced or mixed-case outputs) into typed Copilot models
 * and validates generated test URIs and Intent configs using [UriValidator] and [AdbCommandCodec].
 */
object AiResponseParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    fun parseDiagnosticExplanation(
        rawResponse: String,
        providerTier: AiProviderTier? = null
    ): Result<DiagnosticExplanation> = runCatching {
        val root = parseJsonObject(rawResponse)
        val summary = root.stringOrNull("summary")?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Missing 'summary' in AI diagnostic response")

        val rootCauses = root.arrayOrEmpty("probableRootCauses").mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val title = obj.stringOrNull("title")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val explanation = obj.stringOrNull("explanation").orEmpty()
            val severity = parseSeverity(obj.stringOrNull("severity"))
            RootCause(title = title, explanation = explanation, severity = severity)
        }

        val fixes = root.arrayOrEmpty("recommendedFixes").mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val title = obj.stringOrNull("title")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val language = obj.stringOrNull("language")?.ifBlank { "text" } ?: "text"
            val code = obj.stringOrNull("code").orEmpty()
            CodeFixSnippet(title = title, language = language, code = code)
        }

        val steps = root.arrayOrEmpty("verificationSteps").mapNotNull { el ->
            (el as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        }

        DiagnosticExplanation(
            summary = summary.trim(),
            probableRootCauses = rootCauses,
            recommendedFixes = fixes,
            verificationSteps = steps,
            providerTier = providerTier
        )
    }

    fun parseGeneratedTestSuite(
        rawResponse: String,
        providerTier: AiProviderTier? = null
    ): Result<GeneratedTestSuite> = runCatching {
        val root = parseJsonObject(rawResponse)
        val collectionName = root.stringOrNull("suggestedCollectionName")?.trim()?.takeIf { it.isNotEmpty() }
            ?: "AI Generated Suite"

        val cases = root.arrayOrEmpty("cases").mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val uri = obj.stringOrNull("uri")?.trim().orEmpty()
            if (uri.isEmpty()) return@mapNotNull null

            val title = obj.stringOrNull("title")?.trim()?.takeIf { it.isNotEmpty() } ?: uri
            val rationale = obj.stringOrNull("rationale")?.trim().orEmpty()
            val category = parseCategory(obj.stringOrNull("category"))
            val intentConfig = parseIntentConfig(obj["intentConfig"] as? JsonObject)

            val (isValid, warning) = validateTestCase(uri, intentConfig)
            GeneratedTestCase(
                title = title,
                uri = uri,
                intentConfig = intentConfig,
                rationale = rationale,
                category = category,
                isValidUri = isValid,
                validationWarning = warning
            )
        }

        require(cases.isNotEmpty()) {
            "AI test suite response did not contain any test cases"
        }

        GeneratedTestSuite(
            suggestedCollectionName = collectionName,
            cases = cases,
            providerTier = providerTier
        )
    }

    fun parseAttributionAuditReport(
        rawResponse: String,
        providerTier: AiProviderTier? = null
    ): Result<AttributionAuditReport> = runCatching {
        val root = parseJsonObject(rawResponse)
        val summary = root.stringOrNull("plainEnglishSummary")?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("Missing 'plainEnglishSummary' in AI audit response")

        val warnings = root.arrayOrEmpty("warnings").mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val title = obj.stringOrNull("title")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val details = obj.stringOrNull("details")?.trim().orEmpty()
            val severity = parseSeverity(obj.stringOrNull("severity"))
            AuditWarning(title = title, details = details, severity = severity)
        }

        val dropped = root.arrayOrEmpty("droppedParamsAcrossHops").mapNotNull { el ->
            (el as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        }

        AttributionAuditReport(
            plainEnglishSummary = summary,
            warnings = warnings,
            droppedParamsAcrossHops = dropped,
            providerTier = providerTier
        )
    }

    internal fun validateTestCase(uri: String, intentConfig: IntentConfig): Pair<Boolean, String?> {
        val uriResult = UriValidator.validate(uri, allowTemplates = true)
        if (uriResult is UriValidationResult.Invalid) {
            return false to uriResult.reason
        }
        val adbCommand = AdbCommandCodec.toAdbCommand(uri, intentConfig)
        val roundTrip = AdbCommandCodec.fromAdbCommand(adbCommand)
        if (roundTrip.isFailure) {
            return false to (roundTrip.exceptionOrNull()?.message ?: "Invalid ADB intent command")
        }
        return true to null
    }

    internal fun extractJsonPayload(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("AI response was empty")
        }

        val fenceMatch = CODE_FENCE_REGEX.find(trimmed)
        if (fenceMatch != null) {
            val fencedContent = fenceMatch.groupValues[1].trim()
            if (fencedContent.startsWith("{")) {
                return fencedContent
            }
        }

        val start = trimmed.indexOf('{')
        if (start < 0) {
            throw IllegalArgumentException("AI response did not contain a JSON object")
        }

        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until trimmed.length) {
            val ch = trimmed[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (inString) {
                when (ch) {
                    '\\' -> escaped = true
                    '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        return trimmed.substring(start, i + 1)
                    }
                }
            }
        }
        return trimmed.substring(start)
    }

    private fun parseJsonObject(raw: String): JsonObject {
        val payload = extractJsonPayload(raw)
        return json.parseToJsonElement(payload) as? JsonObject
            ?: throw IllegalArgumentException("AI response JSON root must be an object")
    }

    private fun parseIntentConfig(obj: JsonObject?): IntentConfig {
        if (obj == null) return IntentConfig()
        val action = obj.stringOrNull("action")?.trim()?.takeIf { it.isNotEmpty() }
            ?: IntentConfig.DEFAULT_ACTION

        val categories = obj.arrayOrEmpty("categories").mapNotNull { el ->
            (el as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        }

        val flags = obj.arrayOrEmpty("flags").mapNotNull { el ->
            val rawFlag = (el as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            IntentFlag.fromNameOrNull(rawFlag)
        }.ifEmpty { listOf(IntentFlag.FLAG_ACTIVITY_NEW_TASK) }

        val targetPackage = obj.stringOrNull("targetPackage")?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
        val targetComponent = obj.stringOrNull("targetComponent")?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
        val mimeType = obj.stringOrNull("mimeType")?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

        val extras = obj.arrayOrEmpty("extras").mapNotNull { el ->
            val extraObj = el as? JsonObject ?: return@mapNotNull null
            val key = extraObj.stringOrNull("key")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val type = parseExtraType(extraObj.stringOrNull("type"))
            val value = extraObj.stringOrNull("value").orEmpty()
            IntentExtra(key = key, type = type, value = value)
        }

        return IntentConfig(
            action = action,
            categories = categories,
            flags = flags,
            targetPackage = targetPackage,
            targetComponent = targetComponent,
            mimeType = mimeType,
            extras = extras
        )
    }

    private fun parseSeverity(raw: String?): DiagnosticSeverity {
        val normalized = raw?.trim()?.uppercase()?.replace('-', '_')?.replace(' ', '_')
        return DiagnosticSeverity.entries.firstOrNull { it.name == normalized }
            ?: DiagnosticSeverity.MEDIUM
    }

    private fun parseCategory(raw: String?): TestCaseCategory {
        val normalized = raw?.trim()?.uppercase()?.replace('-', '_')?.replace(' ', '_')
        return TestCaseCategory.entries.firstOrNull { it.name == normalized }
            ?: TestCaseCategory.HAPPY_PATH
    }

    private fun parseExtraType(raw: String?): ExtraType {
        val normalized = raw?.trim()?.uppercase()
        return ExtraType.entries.firstOrNull { it.name == normalized }
            ?: ExtraType.STRING
    }

    private fun JsonObject.stringOrNull(key: String): String? {
        val element: JsonElement = this[key] ?: return null
        val primitive = element as? JsonPrimitive ?: return null
        if (!primitive.isString && primitive.contentOrNull == "null") return null
        return primitive.contentOrNull
    }

    private fun JsonObject.arrayOrEmpty(key: String): JsonArray =
        this[key] as? JsonArray ?: EMPTY_ARRAY

    private val EMPTY_ARRAY = JsonArray(emptyList())
    private val CODE_FENCE_REGEX = Regex("""```(?:json)?\s*([\s\S]*?)\s*```""", RegexOption.IGNORE_CASE)
}
