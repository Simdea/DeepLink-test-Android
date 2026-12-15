package com.simdea.deeplinktester.ai

import com.simdea.deeplinktester.core.ai.AiProviderTier
import com.simdea.deeplinktester.core.ai.AiTaskType

/**
 * Typed exceptions emitted by [AiRouter] and AI providers so UI components
 * can present tailored CTAs (Add API key, Upgrade to Pro, Cloud Consent, Download Nano).
 */
sealed class AiCopilotException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause) {

    class ProviderNotConfiguredException(
        val taskType: AiTaskType,
        message: String = "No AI provider configured. Add your own API key (Free) or unlock Managed Cloud AI with Pro."
    ) : AiCopilotException(message)

    class CloudConsentRequiredException(
        message: String = "Cloud AI consent is required before sending redacted diagnostic data to Gemini."
    ) : AiCopilotException(message)

    class ProEntitlementRequiredException(
        message: String = "Managed Cloud AI requires DeepLink Tester Pro."
    ) : AiCopilotException(message)

    class QuotaExceededException(
        message: String = "Monthly Managed Cloud AI quota reached. Configure a BYOK key or wait for quota reset."
    ) : AiCopilotException(message)

    class UnsupportedOnDeviceTaskException(
        val taskType: AiTaskType,
        message: String = "This AI workflow requires Managed Cloud AI or a BYOK API key."
    ) : AiCopilotException(message)

    class ProviderExecutionException(
        val tier: AiProviderTier,
        message: String,
        cause: Throwable? = null
    ) : AiCopilotException(message, cause)
}
