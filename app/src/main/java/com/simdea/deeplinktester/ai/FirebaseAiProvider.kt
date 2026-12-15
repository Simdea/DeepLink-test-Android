package com.simdea.deeplinktester.ai

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.simdea.deeplinktester.core.ai.AiCopilotService
import com.simdea.deeplinktester.core.ai.AiEntitlementChecker
import com.simdea.deeplinktester.core.ai.AiPrompt
import com.simdea.deeplinktester.core.ai.AiPromptBuilder
import com.simdea.deeplinktester.core.ai.AiProviderTier
import com.simdea.deeplinktester.core.ai.AiResponseParser
import com.simdea.deeplinktester.core.ai.AttributionAuditInput
import com.simdea.deeplinktester.core.ai.AttributionAuditReport
import com.simdea.deeplinktester.core.ai.DiagnosticContext
import com.simdea.deeplinktester.core.ai.DiagnosticExplanation
import com.simdea.deeplinktester.core.ai.DiagnosticSeverity
import com.simdea.deeplinktester.core.ai.GeneratedTestSuite
import com.simdea.deeplinktester.core.ai.TestCaseCategory
import com.simdea.deeplinktester.core.ai.TestSuiteGenerationInput
import kotlinx.coroutines.CancellationException

/**
 * Managed Cloud AI provider powered by Firebase AI Logic (`gemini-2.5-flash`) with structured JSON
 * schema constraints and Firebase App Check protection (Play Integrity in release, Debug token in debug).
 */
class FirebaseAiProvider(
    private val context: Context,
    private val entitlementChecker: AiEntitlementChecker,
    private val modelName: String = DEFAULT_MODEL_NAME
) : AiCopilotService {

    override suspend fun diagnoseFailure(context: DiagnosticContext): Result<DiagnosticExplanation> {
        val prompt = AiPromptBuilder.buildDiagnosticPrompt(context)
        return executeStructured(prompt, diagnosticSchema()).mapCatching { raw ->
            AiResponseParser.parseDiagnosticExplanation(raw, AiProviderTier.FIREBASE_AI).getOrThrow()
        }
    }

    override suspend fun generateTestSuite(input: TestSuiteGenerationInput): Result<GeneratedTestSuite> {
        val prompt = AiPromptBuilder.buildTestSuitePrompt(input)
        return executeStructured(prompt, testSuiteSchema()).mapCatching { raw ->
            AiResponseParser.parseGeneratedTestSuite(raw, AiProviderTier.FIREBASE_AI).getOrThrow()
        }
    }

    override suspend fun auditAttributionLink(report: AttributionAuditInput): Result<AttributionAuditReport> {
        val prompt = AiPromptBuilder.buildAttributionAuditPrompt(report)
        return executeStructured(prompt, attributionAuditSchema()).mapCatching { raw ->
            AiResponseParser.parseAttributionAuditReport(raw, AiProviderTier.FIREBASE_AI).getOrThrow()
        }
    }

    private suspend fun executeStructured(prompt: AiPrompt, schema: Schema): Result<String> {
        if (!entitlementChecker.isProEntitled()) {
            return Result.failure(AiCopilotException.ProEntitlementRequiredException())
        }
        if (!entitlementChecker.hasRemainingCloudQuota()) {
            return Result.failure(AiCopilotException.QuotaExceededException())
        }

        return try {
            AppCheckProviderInstaller.ensureInstalled(context)
            val model = buildGenerativeModel(prompt.systemInstruction, schema)
            val response = model.generateContent(prompt.userPrompt)
            val text = response.text?.takeIf { it.isNotBlank() }
                ?: return Result.failure(
                    AiCopilotException.ProviderExecutionException(
                        tier = AiProviderTier.FIREBASE_AI,
                        message = "Firebase AI returned an empty response."
                    )
                )
            entitlementChecker.recordCloudAiUsage()
            Result.success(text)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(
                AiCopilotException.ProviderExecutionException(
                    tier = AiProviderTier.FIREBASE_AI,
                    message = t.message ?: "Firebase AI Logic request failed.",
                    cause = t
                )
            )
        }
    }

    private fun buildGenerativeModel(systemInstruction: String, schema: Schema): GenerativeModel {
        val config = generationConfig {
            temperature = 0.2f
            responseMimeType = "application/json"
            responseSchema = schema
        }
        return Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = modelName,
            generationConfig = config,
            systemInstruction = content { text(systemInstruction) }
        )
    }

    companion object {
        const val DEFAULT_MODEL_NAME = "gemini-2.5-flash"

        fun diagnosticSchema(): Schema {
            val severityEnum = Schema.enumeration(
                values = DiagnosticSeverity.entries.map { it.name },
                description = "Severity level"
            )
            val rootCauseSchema = Schema.obj(
                properties = mapOf(
                    "title" to Schema.string("Short root cause title"),
                    "explanation" to Schema.string("Detailed technical explanation"),
                    "severity" to severityEnum
                )
            )
            val fixSnippetSchema = Schema.obj(
                properties = mapOf(
                    "title" to Schema.string("Fix title"),
                    "language" to Schema.string("Code language (xml, json, nginx, bash, kotlin)"),
                    "code" to Schema.string("Exact actionable snippet")
                )
            )
            return Schema.obj(
                properties = mapOf(
                    "summary" to Schema.string("Concise summary of why the deep link failed"),
                    "probableRootCauses" to Schema.array(rootCauseSchema),
                    "recommendedFixes" to Schema.array(fixSnippetSchema),
                    "verificationSteps" to Schema.array(Schema.string("Verification step"))
                )
            )
        }

        fun testSuiteSchema(): Schema {
            val extraSchema = Schema.obj(
                properties = mapOf(
                    "key" to Schema.string("Intent extra key"),
                    "type" to Schema.enumeration(listOf("STRING", "INT", "LONG", "BOOLEAN", "FLOAT", "URI")),
                    "value" to Schema.string("Intent extra value")
                )
            )
            val intentConfigSchema = Schema.obj(
                properties = mapOf(
                    "action" to Schema.string("Android Intent action"),
                    "categories" to Schema.array(Schema.string()),
                    "flags" to Schema.array(Schema.string()),
                    "targetPackage" to Schema.string("Optional target package", nullable = true),
                    "targetComponent" to Schema.string("Optional target component", nullable = true),
                    "mimeType" to Schema.string("Optional MIME type", nullable = true),
                    "extras" to Schema.array(extraSchema)
                ),
                optionalProperties = listOf("targetPackage", "targetComponent", "mimeType")
            )
            val caseSchema = Schema.obj(
                properties = mapOf(
                    "title" to Schema.string("Test case title"),
                    "uri" to Schema.string("Valid deep link URI"),
                    "intentConfig" to intentConfigSchema,
                    "rationale" to Schema.string("Why this test case matters"),
                    "category" to Schema.enumeration(TestCaseCategory.entries.map { it.name })
                )
            )
            return Schema.obj(
                properties = mapOf(
                    "suggestedCollectionName" to Schema.string("Suggested collection name"),
                    "cases" to Schema.array(caseSchema)
                )
            )
        }

        fun attributionAuditSchema(): Schema {
            val warningSchema = Schema.obj(
                properties = mapOf(
                    "title" to Schema.string("Warning title"),
                    "details" to Schema.string("Detailed explanation of attribution or fallback issue"),
                    "severity" to Schema.enumeration(DiagnosticSeverity.entries.map { it.name })
                )
            )
            return Schema.obj(
                properties = mapOf(
                    "plainEnglishSummary" to Schema.string("Plain-English summary of what this marketing link does"),
                    "warnings" to Schema.array(warningSchema),
                    "droppedParamsAcrossHops" to Schema.array(Schema.string("Parameter name dropped across hops"))
                )
            )
        }
    }
}
