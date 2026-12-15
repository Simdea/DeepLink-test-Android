package com.simdea.deeplinktester.ai

import com.simdea.deeplinktester.core.ai.AiCopilotService
import com.simdea.deeplinktester.core.ai.AiPrompt
import com.simdea.deeplinktester.core.ai.AiPromptBuilder
import com.simdea.deeplinktester.core.ai.AiProviderTier
import com.simdea.deeplinktester.core.ai.AiResponseParser
import com.simdea.deeplinktester.core.ai.AttributionAuditInput
import com.simdea.deeplinktester.core.ai.AttributionAuditReport
import com.simdea.deeplinktester.core.ai.DiagnosticContext
import com.simdea.deeplinktester.core.ai.DiagnosticExplanation
import com.simdea.deeplinktester.core.ai.GeneratedTestSuite
import com.simdea.deeplinktester.core.ai.TestSuiteGenerationInput
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.headers
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Minimal HTTP POST transport used by [ByokAiProvider] for testability on JVM.
 */
interface ByokHttpTransport {
    suspend fun postJson(
        url: String,
        headers: Map<String, String>,
        body: String
    ): ByokHttpResponse
}

data class ByokHttpResponse(
    val statusCode: Int,
    val body: String
)

class KtorByokHttpTransport(
    private val client: HttpClient = defaultClient()
) : ByokHttpTransport {

    override suspend fun postJson(
        url: String,
        headers: Map<String, String>,
        body: String
    ): ByokHttpResponse {
        val response = client.post(url) {
            contentType(ContentType.Application.Json)
            headers {
                headers.forEach { (k, v) -> append(k, v) }
            }
            setBody(body)
        }
        return ByokHttpResponse(
            statusCode = response.status.value,
            body = response.bodyAsText()
        )
    }

    companion object {
        fun defaultClient(): HttpClient = HttpClient(OkHttp) {
            expectSuccess = false
            install(HttpTimeout) {
                requestTimeoutMillis = 45_000L
                connectTimeoutMillis = 15_000L
                socketTimeoutMillis = 45_000L
            }
        }
    }
}

/**
 * Bring-Your-Own-Key (BYOK) AI provider for free & OSS users.
 * Supports Google Gemini REST API and OpenAI-compatible Chat Completions endpoints,
 * reading keys strictly from local Android Keystore-encrypted [ByokKeyStore].
 */
class ByokAiProvider(
    private val keyStore: ByokKeyStore,
    private val preferencesStore: AiPreferencesStore,
    private val transport: ByokHttpTransport = KtorByokHttpTransport()
) : AiCopilotService {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun isConfigured(): Boolean = keyStore.hasApiKey()

    override suspend fun diagnoseFailure(context: DiagnosticContext): Result<DiagnosticExplanation> {
        val prompt = AiPromptBuilder.buildDiagnosticPrompt(context)
        return executePrompt(prompt).mapCatching { raw ->
            AiResponseParser.parseDiagnosticExplanation(raw, AiProviderTier.BYOK).getOrThrow()
        }
    }

    override suspend fun generateTestSuite(input: TestSuiteGenerationInput): Result<GeneratedTestSuite> {
        val prompt = AiPromptBuilder.buildTestSuitePrompt(input)
        return executePrompt(prompt).mapCatching { raw ->
            AiResponseParser.parseGeneratedTestSuite(raw, AiProviderTier.BYOK).getOrThrow()
        }
    }

    override suspend fun auditAttributionLink(report: AttributionAuditInput): Result<AttributionAuditReport> {
        val prompt = AiPromptBuilder.buildAttributionAuditPrompt(report)
        return executePrompt(prompt).mapCatching { raw ->
            AiResponseParser.parseAttributionAuditReport(raw, AiProviderTier.BYOK).getOrThrow()
        }
    }

    internal suspend fun executePrompt(prompt: AiPrompt): Result<String> {
        val apiKey = keyStore.getApiKey()
            ?: return Result.failure(
                AiCopilotException.ProviderExecutionException(
                    tier = AiProviderTier.BYOK,
                    message = "No BYOK API key is configured."
                )
            )
        val prefs = preferencesStore.getPreferences()

        return try {
            when (prefs.byokProviderType) {
                ByokProviderType.GEMINI -> callGeminiRest(
                    apiKey = apiKey,
                    baseUrl = prefs.byokBaseUrl,
                    model = prefs.byokModelName,
                    prompt = prompt
                )
                ByokProviderType.OPENAI_COMPATIBLE -> callOpenAiCompatible(
                    apiKey = apiKey,
                    baseUrl = prefs.byokBaseUrl,
                    model = prefs.byokModelName,
                    prompt = prompt
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(
                AiCopilotException.ProviderExecutionException(
                    tier = AiProviderTier.BYOK,
                    message = t.message ?: "BYOK request failed.",
                    cause = t
                )
            )
        }
    }

    private suspend fun callGeminiRest(
        apiKey: String,
        baseUrl: String,
        model: String,
        prompt: AiPrompt
    ): Result<String> {
        val cleanBase = baseUrl.trim().trimEnd('/').ifEmpty { ByokProviderType.GEMINI.defaultBaseUrl }
        val cleanModel = model.trim().ifEmpty { ByokProviderType.GEMINI.defaultModel }
        val endpoint = "$cleanBase/v1beta/models/$cleanModel:generateContent"

        val payload = GeminiGenerateContentRequest(
            systemInstruction = GeminiContentDto(
                parts = listOf(GeminiPartDto(text = prompt.systemInstruction))
            ),
            contents = listOf(
                GeminiContentDto(
                    role = "user",
                    parts = listOf(GeminiPartDto(text = prompt.userPrompt))
                )
            ),
            generationConfig = GeminiGenerationConfigDto(
                temperature = 0.2f,
                responseMimeType = "application/json"
            )
        )

        val response = transport.postJson(
            url = endpoint,
            headers = mapOf("x-goog-api-key" to apiKey),
            body = json.encodeToString(GeminiGenerateContentRequest.serializer(), payload)
        )

        if (response.statusCode !in 200..299) {
            return Result.failure(
                AiCopilotException.ProviderExecutionException(
                    tier = AiProviderTier.BYOK,
                    message = extractErrorMessage(response.body, response.statusCode)
                )
            )
        }

        val text = extractGeminiText(response.body)
            ?: return Result.failure(
                AiCopilotException.ProviderExecutionException(
                    tier = AiProviderTier.BYOK,
                    message = "Gemini API returned an empty candidate."
                )
            )
        return Result.success(text)
    }

    private suspend fun callOpenAiCompatible(
        apiKey: String,
        baseUrl: String,
        model: String,
        prompt: AiPrompt
    ): Result<String> {
        val cleanBase = baseUrl.trim().trimEnd('/').ifEmpty { ByokProviderType.OPENAI_COMPATIBLE.defaultBaseUrl }
        val endpoint = if (cleanBase.endsWith("/chat/completions")) {
            cleanBase
        } else {
            "$cleanBase/chat/completions"
        }
        val cleanModel = model.trim().ifEmpty { ByokProviderType.OPENAI_COMPATIBLE.defaultModel }

        val payload = OpenAiChatRequest(
            model = cleanModel,
            temperature = 0.2f,
            responseFormat = OpenAiResponseFormat(type = "json_object"),
            messages = listOf(
                OpenAiMessageDto(role = "system", content = prompt.systemInstruction),
                OpenAiMessageDto(role = "user", content = prompt.userPrompt)
            )
        )

        val response = transport.postJson(
            url = endpoint,
            headers = mapOf("Authorization" to "Bearer $apiKey"),
            body = json.encodeToString(OpenAiChatRequest.serializer(), payload)
        )

        if (response.statusCode !in 200..299) {
            return Result.failure(
                AiCopilotException.ProviderExecutionException(
                    tier = AiProviderTier.BYOK,
                    message = extractErrorMessage(response.body, response.statusCode)
                )
            )
        }

        val text = extractOpenAiText(response.body)
            ?: return Result.failure(
                AiCopilotException.ProviderExecutionException(
                    tier = AiProviderTier.BYOK,
                    message = "OpenAI-compatible API returned an empty message."
                )
            )
        return Result.success(text)
    }

    private fun extractGeminiText(body: String): String? {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val candidates = root["candidates"] as? JsonArray ?: return null
        val first = candidates.firstOrNull() as? JsonObject ?: return null
        val content = first["content"] as? JsonObject ?: return null
        val parts = content["parts"] as? JsonArray ?: return null
        return parts.mapNotNull { (it as? JsonObject)?.get("text")?.let { p -> (p as? JsonPrimitive)?.contentOrNull } }
            .joinToString("\n")
            .takeIf { it.isNotBlank() }
    }

    private fun extractOpenAiText(body: String): String? {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val choices = root["choices"] as? JsonArray ?: return null
        val first = choices.firstOrNull() as? JsonObject ?: return null
        val message = first["message"] as? JsonObject ?: return null
        return (message["content"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }

    private fun extractErrorMessage(body: String, statusCode: Int): String {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
        val apiError = (root?.get("error") as? JsonObject)?.get("message") as? JsonPrimitive
        val detail = apiError?.contentOrNull?.takeIf { it.isNotBlank() }
        return if (detail != null) {
            "HTTP $statusCode: $detail"
        } else {
            "AI endpoint returned HTTP $statusCode"
        }
    }

    @Serializable
    private data class GeminiPartDto(val text: String)

    @Serializable
    private data class GeminiContentDto(
        val role: String? = null,
        val parts: List<GeminiPartDto>
    )

    @Serializable
    private data class GeminiGenerationConfigDto(
        val temperature: Float = 0.2f,
        val responseMimeType: String = "application/json"
    )

    @Serializable
    private data class GeminiGenerateContentRequest(
        @SerialName("system_instruction")
        val systemInstruction: GeminiContentDto,
        val contents: List<GeminiContentDto>,
        val generationConfig: GeminiGenerationConfigDto
    )

    @Serializable
    private data class OpenAiMessageDto(
        val role: String,
        val content: String
    )

    @Serializable
    private data class OpenAiResponseFormat(
        val type: String
    )

    @Serializable
    private data class OpenAiChatRequest(
        val model: String,
        val temperature: Float = 0.2f,
        @SerialName("response_format")
        val responseFormat: OpenAiResponseFormat,
        val messages: List<OpenAiMessageDto>
    )
}
