package com.simdea.deeplinktester.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.simdea.deeplinktester.core.ai.AiCopilotService
import com.simdea.deeplinktester.core.ai.AiEntitlementChecker
import com.simdea.deeplinktester.core.ai.AiProviderTier
import com.simdea.deeplinktester.core.ai.AiTaskType
import com.simdea.deeplinktester.core.ai.AttributionAuditInput
import com.simdea.deeplinktester.core.ai.AttributionAuditReport
import com.simdea.deeplinktester.core.ai.DiagnosticContext
import com.simdea.deeplinktester.core.ai.DiagnosticExplanation
import com.simdea.deeplinktester.core.ai.GeneratedTestSuite
import com.simdea.deeplinktester.core.ai.TestSuiteGenerationInput

/**
 * Checks whether the device currently has an active internet connection.
 */
fun interface NetworkConnectivityChecker {
    fun isOnline(): Boolean
}

class AndroidNetworkConnectivityChecker(
    private val context: Context
) : NetworkConnectivityChecker {
    override fun isOnline(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}

sealed interface AiRouteDecision {
    data class Selected(
        val tier: AiProviderTier,
        val requiresCloudConsent: Boolean = false
    ) : AiRouteDecision

    data class Unavailable(
        val reason: AiCopilotException
    ) : AiRouteDecision
}

/**
 * Routes AI Copilot requests across Managed Cloud AI ([FirebaseAiProvider]),
 * local BYOK ([ByokAiProvider]), and optional on-device Gemini Nano ([GeminiNanoProvider])
 * based on entitlement, user preferences, offline state, and device capability.
 */
class AiRouter(
    private val entitlementChecker: AiEntitlementChecker,
    private val preferencesStore: AiPreferencesStore,
    private val byokKeyStore: ByokKeyStore,
    private val firebaseAiProvider: AiCopilotService,
    private val byokAiProvider: AiCopilotService,
    private val geminiNanoProvider: OnDeviceAiCapability,
    private val connectivityChecker: NetworkConnectivityChecker = NetworkConnectivityChecker { true }
) : AiCopilotService {

    suspend fun resolveRoute(taskType: AiTaskType): AiRouteDecision {
        val prefs = preferencesStore.getPreferences()
        val isOnline = connectivityChecker.isOnline()
        val isPro = entitlementChecker.isProEntitled()
        val hasByok = byokKeyStore.hasApiKey()
        val nanoAvailable = geminiNanoProvider.supportsTask(taskType) &&
            geminiNanoProvider.checkAvailability() == NanoAvailability.AVAILABLE

        if (!isOnline) {
            return if (prefs.preferOnDeviceWhenOffline && nanoAvailable) {
                AiRouteDecision.Selected(AiProviderTier.GEMINI_NANO)
            } else {
                AiRouteDecision.Unavailable(
                    AiCopilotException.ProviderExecutionException(
                        tier = AiProviderTier.UNCONFIGURED,
                        message = "Device is offline and on-device Gemini Nano is unavailable for this task."
                    )
                )
            }
        }

        if (isPro) {
            if (!entitlementChecker.hasRemainingCloudQuota()) {
                return if (hasByok) {
                    AiRouteDecision.Selected(AiProviderTier.BYOK)
                } else if (nanoAvailable) {
                    AiRouteDecision.Selected(AiProviderTier.GEMINI_NANO)
                } else {
                    AiRouteDecision.Unavailable(AiCopilotException.QuotaExceededException())
                }
            }
            return AiRouteDecision.Selected(
                tier = AiProviderTier.FIREBASE_AI,
                requiresCloudConsent = !prefs.hasAcceptedCloudDisclosure
            )
        }

        if (hasByok) {
            return AiRouteDecision.Selected(AiProviderTier.BYOK)
        }

        if (nanoAvailable) {
            return AiRouteDecision.Selected(AiProviderTier.GEMINI_NANO)
        }

        return AiRouteDecision.Unavailable(
            AiCopilotException.ProviderNotConfiguredException(taskType)
        )
    }

    override suspend fun diagnoseFailure(context: DiagnosticContext): Result<DiagnosticExplanation> {
        return when (val decision = resolveRoute(AiTaskType.DIAGNOSE_FAILURE)) {
            is AiRouteDecision.Unavailable -> Result.failure(decision.reason)
            is AiRouteDecision.Selected -> {
                if (decision.requiresCloudConsent) {
                    return Result.failure(AiCopilotException.CloudConsentRequiredException())
                }
                when (decision.tier) {
                    AiProviderTier.FIREBASE_AI -> firebaseAiProvider.diagnoseFailure(context)
                    AiProviderTier.BYOK -> byokAiProvider.diagnoseFailure(context)
                    AiProviderTier.GEMINI_NANO -> geminiNanoProvider.diagnoseFailure(context)
                    AiProviderTier.UNCONFIGURED ->
                        Result.failure(AiCopilotException.ProviderNotConfiguredException(AiTaskType.DIAGNOSE_FAILURE))
                }
            }
        }
    }

    override suspend fun generateTestSuite(input: TestSuiteGenerationInput): Result<GeneratedTestSuite> {
        return when (val decision = resolveRoute(AiTaskType.GENERATE_TEST_SUITE)) {
            is AiRouteDecision.Unavailable -> Result.failure(decision.reason)
            is AiRouteDecision.Selected -> {
                if (decision.requiresCloudConsent) {
                    return Result.failure(AiCopilotException.CloudConsentRequiredException())
                }
                when (decision.tier) {
                    AiProviderTier.FIREBASE_AI -> firebaseAiProvider.generateTestSuite(input)
                    AiProviderTier.BYOK -> byokAiProvider.generateTestSuite(input)
                    AiProviderTier.GEMINI_NANO -> geminiNanoProvider.generateTestSuite(input)
                    AiProviderTier.UNCONFIGURED ->
                        Result.failure(AiCopilotException.ProviderNotConfiguredException(AiTaskType.GENERATE_TEST_SUITE))
                }
            }
        }
    }

    override suspend fun auditAttributionLink(report: AttributionAuditInput): Result<AttributionAuditReport> {
        return when (val decision = resolveRoute(AiTaskType.AUDIT_ATTRIBUTION)) {
            is AiRouteDecision.Unavailable -> Result.failure(decision.reason)
            is AiRouteDecision.Selected -> {
                if (decision.requiresCloudConsent) {
                    return Result.failure(AiCopilotException.CloudConsentRequiredException())
                }
                when (decision.tier) {
                    AiProviderTier.FIREBASE_AI -> firebaseAiProvider.auditAttributionLink(report)
                    AiProviderTier.BYOK -> byokAiProvider.auditAttributionLink(report)
                    AiProviderTier.GEMINI_NANO -> geminiNanoProvider.auditAttributionLink(report)
                    AiProviderTier.UNCONFIGURED ->
                        Result.failure(AiCopilotException.ProviderNotConfiguredException(AiTaskType.AUDIT_ATTRIBUTION))
                }
            }
        }
    }
}
