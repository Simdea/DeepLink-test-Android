package com.simdea.deeplinktester.ai

import com.simdea.deeplinktester.core.ai.AiProviderTier
import com.simdea.deeplinktester.core.ai.DiagnosticContext
import com.simdea.deeplinktester.core.model.ExtraType
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.core.model.IntentExtra
import com.simdea.deeplinktester.core.template.EnvironmentVariableValue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ByokKeyStoreTest {

    private class MemoryPersistence : ByokPersistence {
        var encoded: String? = null
        override fun readEncoded(): String? = encoded
        override fun writeEncoded(value: String) {
            encoded = value
        }
        override fun clear() {
            encoded = null
        }
    }

    private class StubPreferencesStore(initial: AiPreferences) : AiPreferencesStore {
        private val flow = MutableStateFlow(initial)
        override val preferencesFlow: Flow<AiPreferences> = flow
        override suspend fun getPreferences(): AiPreferences = flow.value
        override suspend fun setPreferOnDeviceWhenOffline(enabled: Boolean) = Unit
        override suspend fun setHasAcceptedCloudDisclosure(accepted: Boolean) = Unit
        override suspend fun updateByokConfig(
            providerType: ByokProviderType,
            modelName: String,
            baseUrl: String
        ) = Unit
    }

    @Test
    fun `saveApiKey encrypts payload at rest, round-trips key, masks preview, and clears cleanly`() {
        val persistence = MemoryPersistence()
        val keyStore = ByokKeyStore(persistence, JvmAesGcmByokCipher())

        assertFalse(keyStore.hasApiKey())
        assertNull(keyStore.getApiKey())
        assertNull(keyStore.getMaskedPreview())

        val rawSecretKey = "sk-proj-test-secret-1234567890"
        keyStore.saveApiKey("  $rawSecretKey  ")

        assertTrue(keyStore.hasApiKey())
        assertEquals(rawSecretKey, keyStore.getApiKey())
        assertEquals("sk-p••••7890", keyStore.getMaskedPreview())

        val storedCiphertext = persistence.encoded!!
        assertFalse(storedCiphertext.contains(rawSecretKey))
        assertFalse(storedCiphertext.contains("sk-proj"))

        keyStore.clearApiKey()
        assertFalse(keyStore.hasApiKey())
        assertNull(keyStore.getApiKey())
        assertNull(persistence.encoded)
    }

    @Test
    fun `tampered or corrupted ciphertext fails safely and returns null`() {
        val persistence = MemoryPersistence()
        val keyStore = ByokKeyStore(persistence, JvmAesGcmByokCipher())
        keyStore.saveApiKey("AIzaSyValidKey123456")

        persistence.encoded = "not-valid-base64!!!"
        assertNull(keyStore.getApiKey())
        assertFalse(keyStore.hasApiKey())

        persistence.encoded = "AAECAwQFBgcICQoLDA0ODw=="
        assertNull(keyStore.getApiKey())
    }

    @Test
    fun `ByokAiProvider calls Gemini REST and OpenAI-compatible endpoints with redacted prompts`() = runTest {
        val persistence = MemoryPersistence()
        val keyStore = ByokKeyStore(persistence, JvmAesGcmByokCipher())
        keyStore.saveApiKey("AIzaSyLocalKey1234")

        var capturedUrl: String? = null
        var capturedHeaders: Map<String, String> = emptyMap()
        var capturedBody = ""

        val geminiTransport = object : ByokHttpTransport {
            override suspend fun postJson(
                url: String,
                headers: Map<String, String>,
                body: String
            ): ByokHttpResponse {
                capturedUrl = url
                capturedHeaders = headers
                capturedBody = body
                return ByokHttpResponse(
                    statusCode = 200,
                    body = """
                        {
                          "candidates": [
                            {
                              "content": {
                                "parts": [
                                  {
                                    "text": "{\"summary\":\"Missing BROWSABLE category\",\"probableRootCauses\":[],\"recommendedFixes\":[],\"verificationSteps\":[]}"
                                  }
                                ]
                              }
                            }
                          ]
                        }
                    """.trimIndent()
                )
            }
        }

        val geminiProvider = ByokAiProvider(
            keyStore = keyStore,
            preferencesStore = StubPreferencesStore(
                AiPreferences(
                    byokProviderType = ByokProviderType.GEMINI,
                    byokModelName = "gemini-2.5-flash",
                    byokBaseUrl = "https://generativelanguage.googleapis.com"
                )
            ),
            transport = geminiTransport
        )

        val ctx = DiagnosticContext(
            uri = "https://shop.example.com/auth?token=super_secret_val",
            intentConfig = IntentConfig(
                extras = listOf(IntentExtra("api_token", ExtraType.STRING, "super_secret_val"))
            ),
            secretVariables = mapOf(
                "tok" to EnvironmentVariableValue("super_secret_val", isSecret = true)
            )
        )

        val geminiResult = geminiProvider.diagnoseFailure(ctx)
        assertTrue(geminiResult.isSuccess)
        assertEquals(AiProviderTier.BYOK, geminiResult.getOrThrow().providerTier)
        assertEquals("Missing BROWSABLE category", geminiResult.getOrThrow().summary)
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent",
            capturedUrl
        )
        assertEquals("AIzaSyLocalKey1234", capturedHeaders["x-goog-api-key"])
        assertFalse(capturedBody.contains("super_secret_val"))

        val openAiTransport = object : ByokHttpTransport {
            override suspend fun postJson(
                url: String,
                headers: Map<String, String>,
                body: String
            ): ByokHttpResponse {
                capturedUrl = url
                capturedHeaders = headers
                capturedBody = body
                return ByokHttpResponse(
                    statusCode = 200,
                    body = """
                        {
                          "choices": [
                            {
                              "message": {
                                "content": "{\"summary\":\"AssetLinks mismatch\",\"probableRootCauses\":[],\"recommendedFixes\":[],\"verificationSteps\":[]}"
                              }
                            }
                          ]
                        }
                    """.trimIndent()
                )
            }
        }

        val openAiProvider = ByokAiProvider(
            keyStore = keyStore,
            preferencesStore = StubPreferencesStore(
                AiPreferences(
                    byokProviderType = ByokProviderType.OPENAI_COMPATIBLE,
                    byokModelName = "gpt-4o-mini",
                    byokBaseUrl = "https://api.openai.com/v1"
                )
            ),
            transport = openAiTransport
        )

        val openAiResult = openAiProvider.diagnoseFailure(ctx)
        assertTrue(openAiResult.isSuccess)
        assertEquals("https://api.openai.com/v1/chat/completions", capturedUrl)
        assertEquals("Bearer AIzaSyLocalKey1234", capturedHeaders["Authorization"])
        assertFalse(capturedBody.contains("super_secret_val"))
    }
}
