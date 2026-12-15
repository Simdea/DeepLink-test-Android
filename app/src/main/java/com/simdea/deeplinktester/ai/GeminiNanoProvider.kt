package com.simdea.deeplinktester.ai

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.GenerateContentRequest
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.SystemInstruction
import com.google.mlkit.genai.prompt.TextPart
import com.simdea.deeplinktester.core.ai.AiCopilotService
import com.simdea.deeplinktester.core.ai.AiPrompt
import com.simdea.deeplinktester.core.ai.AiPromptBuilder
import com.simdea.deeplinktester.core.ai.AiProviderTier
import com.simdea.deeplinktester.core.ai.AiResponseParser
import com.simdea.deeplinktester.core.ai.AiTaskType
import com.simdea.deeplinktester.core.ai.AttributionAuditInput
import com.simdea.deeplinktester.core.ai.AttributionAuditReport
import com.simdea.deeplinktester.core.ai.DiagnosticContext
import com.simdea.deeplinktester.core.ai.DiagnosticExplanation
import com.simdea.deeplinktester.core.ai.GeneratedTestSuite
import com.simdea.deeplinktester.core.ai.TestSuiteGenerationInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.Closeable

enum class NanoAvailability {
    AVAILABLE,
    DOWNLOADABLE,
    DOWNLOADING,
    UNAVAILABLE
}

sealed interface NanoDownloadProgress {
    data class Started(val bytesToDownload: Long) : NanoDownloadProgress
    data class Progress(val bytesDownloaded: Long) : NanoDownloadProgress
    data object Completed : NanoDownloadProgress
    data class Failed(val message: String) : NanoDownloadProgress
}

/**
 * Contract for checking and invoking on-device Gemini Nano inference, abstracted for JVM unit tests.
 */
interface OnDeviceAiCapability : AiCopilotService {
    suspend fun checkAvailability(): NanoAvailability
    fun supportsTask(taskType: AiTaskType): Boolean
}

/**
 * Optional $0-cost on-device offload powered by ML Kit GenAI Prompt API (Gemini Nano via AICore).
 * Gracefully reports [NanoAvailability.UNAVAILABLE] on emulators and unsupported devices.
 */
class GeminiNanoProvider(
    private val clientFactory: () -> GenerativeModel = { Generation.getClient() }
) : OnDeviceAiCapability, Closeable {

    @Volatile
    private var cachedClient: GenerativeModel? = null

    private fun getOrCreateClient(): GenerativeModel? {
        cachedClient?.let { return it }
        return synchronized(this) {
            cachedClient ?: runCatching { clientFactory() }.getOrNull()?.also { cachedClient = it }
        }
    }

    override fun supportsTask(taskType: AiTaskType): Boolean = when (taskType) {
        AiTaskType.AUDIT_ATTRIBUTION,
        AiTaskType.DIAGNOSE_FAILURE -> true
        AiTaskType.GENERATE_TEST_SUITE -> false
    }

    override suspend fun checkAvailability(): NanoAvailability {
        val client = getOrCreateClient() ?: return NanoAvailability.UNAVAILABLE
        return try {
            when (client.checkStatus()) {
                FeatureStatus.AVAILABLE -> NanoAvailability.AVAILABLE
                FeatureStatus.DOWNLOADABLE -> NanoAvailability.DOWNLOADABLE
                FeatureStatus.DOWNLOADING -> NanoAvailability.DOWNLOADING
                else -> NanoAvailability.UNAVAILABLE
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            NanoAvailability.UNAVAILABLE
        }
    }

    fun downloadModel(): Flow<NanoDownloadProgress> {
        val client = getOrCreateClient()
            ?: return kotlinx.coroutines.flow.flowOf(
                NanoDownloadProgress.Failed("ML Kit GenAI client unavailable on this device.")
            )
        return client.download()
            .map { status ->
                when (status) {
                    is DownloadStatus.DownloadStarted ->
                        NanoDownloadProgress.Started(status.bytesToDownload)
                    is DownloadStatus.DownloadProgress ->
                        NanoDownloadProgress.Progress(status.totalBytesDownloaded)
                    is DownloadStatus.DownloadCompleted ->
                        NanoDownloadProgress.Completed
                    is DownloadStatus.DownloadFailed ->
                        NanoDownloadProgress.Failed(status.e.message ?: "Gemini Nano download failed")
                }
            }
            .catch { t ->
                if (t is CancellationException) throw t
                emit(NanoDownloadProgress.Failed(t.message ?: "Gemini Nano download error"))
            }
    }

    override suspend fun diagnoseFailure(context: DiagnosticContext): Result<DiagnosticExplanation> {
        val prompt = AiPromptBuilder.buildDiagnosticPrompt(context)
        return executeOnDevice(prompt).mapCatching { raw ->
            AiResponseParser.parseDiagnosticExplanation(raw, AiProviderTier.GEMINI_NANO).getOrThrow()
        }
    }

    override suspend fun generateTestSuite(input: TestSuiteGenerationInput): Result<GeneratedTestSuite> {
        return Result.failure(
            AiCopilotException.UnsupportedOnDeviceTaskException(
                taskType = AiTaskType.GENERATE_TEST_SUITE,
                message = "Full test suite generation requires Managed Cloud AI or a BYOK API key."
            )
        )
    }

    override suspend fun auditAttributionLink(report: AttributionAuditInput): Result<AttributionAuditReport> {
        val prompt = AiPromptBuilder.buildAttributionAuditPrompt(report)
        return executeOnDevice(prompt).mapCatching { raw ->
            AiResponseParser.parseAttributionAuditReport(raw, AiProviderTier.GEMINI_NANO).getOrThrow()
        }
    }

    private suspend fun executeOnDevice(prompt: AiPrompt): Result<String> {
        val availability = checkAvailability()
        if (availability != NanoAvailability.AVAILABLE) {
            return Result.failure(
                AiCopilotException.ProviderExecutionException(
                    tier = AiProviderTier.GEMINI_NANO,
                    message = when (availability) {
                        NanoAvailability.DOWNLOADABLE -> "Gemini Nano model is downloadable but not yet installed."
                        NanoAvailability.DOWNLOADING -> "Gemini Nano model is currently downloading."
                        NanoAvailability.UNAVAILABLE -> "Gemini Nano is not supported on this device."
                        NanoAvailability.AVAILABLE -> ""
                    }
                )
            )
        }

        val client = getOrCreateClient()
            ?: return Result.failure(
                AiCopilotException.ProviderExecutionException(
                    tier = AiProviderTier.GEMINI_NANO,
                    message = "ML Kit GenAI client unavailable."
                )
            )

        return try {
            val request = GenerateContentRequest.Builder(
                SystemInstruction(prompt.systemInstruction),
                TextPart(prompt.userPrompt)
            ).apply {
                temperature = 0.2f
            }.build()

            val response = client.generateContent(request)
            val text = response.candidates.firstOrNull()?.text?.takeIf { it.isNotBlank() }
                ?: return Result.failure(
                    AiCopilotException.ProviderExecutionException(
                        tier = AiProviderTier.GEMINI_NANO,
                        message = "Gemini Nano returned an empty response."
                    )
                )
            Result.success(text)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(
                AiCopilotException.ProviderExecutionException(
                    tier = AiProviderTier.GEMINI_NANO,
                    message = t.message ?: "On-device Gemini Nano inference failed.",
                    cause = t
                )
            )
        }
    }

    override fun close() {
        synchronized(this) {
            cachedClient?.let { runCatching { it.close() } }
            cachedClient = null
        }
    }
}
