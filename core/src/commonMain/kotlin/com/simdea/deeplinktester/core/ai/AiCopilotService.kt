package com.simdea.deeplinktester.core.ai

import com.simdea.deeplinktester.core.diagnostics.AasaValidationResult
import com.simdea.deeplinktester.core.diagnostics.AssetLinksValidationResult
import com.simdea.deeplinktester.core.diagnostics.DecodedAttribution
import com.simdea.deeplinktester.core.diagnostics.RedirectTraceResult
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.core.template.EnvironmentVariableValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * Execution tier used to fulfill an AI Copilot request.
 */
@Serializable
enum class AiProviderTier {
    FIREBASE_AI,
    GEMINI_NANO,
    BYOK,
    UNCONFIGURED
}

/**
 * High-level AI Copilot capability category used for provider routing decisions.
 */
@Serializable
enum class AiTaskType {
    DIAGNOSE_FAILURE,
    GENERATE_TEST_SUITE,
    AUDIT_ATTRIBUTION
}

/**
 * Abstraction for entitlement and quota checks implemented by the billing/entitlement layer.
 */
interface AiEntitlementChecker {
    suspend fun isProEntitled(): Boolean
    suspend fun hasRemainingCloudQuota(): Boolean = true
    suspend fun recordCloudAiUsage(): Result<Unit> = Result.success(Unit)
}

/**
 * Contract for AI Copilot diagnostics, test suite generation, and marketing link audits.
 */
interface AiCopilotService {
    suspend fun diagnoseFailure(context: DiagnosticContext): Result<DiagnosticExplanation>
    suspend fun generateTestSuite(input: TestSuiteGenerationInput): Result<GeneratedTestSuite>
    suspend fun auditAttributionLink(report: AttributionAuditInput): Result<AttributionAuditReport>
}

@Serializable
enum class DiagnosticSeverity {
    CRITICAL,
    HIGH,
    MEDIUM,
    LOW,
    INFO
}

@Serializable
data class DiagnosticContext(
    val uri: String,
    val intentConfig: IntentConfig = IntentConfig(),
    val launchOutcome: String? = null,
    val launchError: String? = null,
    val resolvedPackage: String? = null,
    val resolvedActivity: String? = null,
    val expectedPackageName: String? = null,
    val expectedSha256: String? = null,
    val expectedBundleId: String? = null,
    val redirectTrace: RedirectTraceResult? = null,
    val assetLinks: AssetLinksValidationResult? = null,
    val aasa: AasaValidationResult? = null,
    val attribution: DecodedAttribution? = null,
    val diagnosticNotes: String? = null,
    @Transient
    val secretVariables: Map<String, EnvironmentVariableValue> = emptyMap()
)

@Serializable
data class RootCause(
    val title: String,
    val explanation: String,
    val severity: DiagnosticSeverity = DiagnosticSeverity.MEDIUM
)

@Serializable
data class CodeFixSnippet(
    val title: String,
    val language: String,
    val code: String
)

@Serializable
data class DiagnosticExplanation(
    val summary: String,
    val probableRootCauses: List<RootCause> = emptyList(),
    val recommendedFixes: List<CodeFixSnippet> = emptyList(),
    val verificationSteps: List<String> = emptyList(),
    val providerTier: AiProviderTier? = null
)

@Serializable
enum class TestSuiteInputMode {
    INTENT_FILTER_XML,
    URL_PATTERN,
    PROMPT
}

@Serializable
enum class TestCaseCategory {
    HAPPY_PATH,
    EDGE_CASE,
    SECURITY_FUZZ,
    ATTRIBUTION
}

@Serializable
data class TestSuiteGenerationInput(
    val mode: TestSuiteInputMode = TestSuiteInputMode.PROMPT,
    val content: String,
    val targetPackage: String? = null,
    val maxCases: Int = 8,
    val includeEdgeCases: Boolean = true,
    val includeSecurityFuzz: Boolean = true,
    val includeAttribution: Boolean = true,
    @Transient
    val secretVariables: Map<String, EnvironmentVariableValue> = emptyMap()
)

@Serializable
data class GeneratedTestCase(
    val title: String,
    val uri: String,
    val intentConfig: IntentConfig = IntentConfig(),
    val rationale: String = "",
    val category: TestCaseCategory = TestCaseCategory.HAPPY_PATH,
    val isValidUri: Boolean = true,
    val validationWarning: String? = null
)

@Serializable
data class GeneratedTestSuite(
    val suggestedCollectionName: String,
    val cases: List<GeneratedTestCase> = emptyList(),
    val providerTier: AiProviderTier? = null
)

@Serializable
data class AttributionAuditInput(
    val url: String,
    val decodedAttribution: DecodedAttribution? = null,
    val redirectTrace: RedirectTraceResult? = null,
    val intentConfig: IntentConfig? = null,
    @Transient
    val secretVariables: Map<String, EnvironmentVariableValue> = emptyMap()
)

@Serializable
data class AuditWarning(
    val title: String,
    val details: String,
    val severity: DiagnosticSeverity = DiagnosticSeverity.MEDIUM
)

@Serializable
data class AttributionAuditReport(
    val plainEnglishSummary: String,
    val warnings: List<AuditWarning> = emptyList(),
    val droppedParamsAcrossHops: List<String> = emptyList(),
    val providerTier: AiProviderTier? = null
)
