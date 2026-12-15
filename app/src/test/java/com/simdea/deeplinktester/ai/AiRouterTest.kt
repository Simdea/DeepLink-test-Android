package com.simdea.deeplinktester.ai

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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRouterTest {

    private class FakePreferencesStore(
        initial: AiPreferences = AiPreferences()
    ) : AiPreferencesStore {
        private val state = MutableStateFlow(initial)
        override val preferencesFlow: Flow<AiPreferences> = state
        override suspend fun getPreferences(): AiPreferences = state.value
        override suspend fun setPreferOnDeviceWhenOffline(enabled: Boolean) {
            state.value = state.value.copy(preferOnDeviceWhenOffline = enabled)
        }
        override suspend fun setHasAcceptedCloudDisclosure(accepted: Boolean) {
            state.value = state.value.copy(hasAcceptedCloudDisclosure = accepted)
        }
        override suspend fun updateByokConfig(
            providerType: ByokProviderType,
            modelName: String,
            baseUrl: String
        ) {
            state.value = state.value.copy(
                byokProviderType = providerType,
                byokModelName = modelName,
                byokBaseUrl = baseUrl
            )
        }
    }

    private class InMemoryByokPersistence : ByokPersistence {
        var stored: String? = null
        override fun readEncoded(): String? = stored
        override fun writeEncoded(value: String) {
            stored = value
        }
        override fun clear() {
            stored = null
        }
    }

    private class FakeProvider(private val tier: AiProviderTier) : AiCopilotService {
        var diagnoseCalls = 0
        var generateCalls = 0
        var auditCalls = 0

        override suspend fun diagnoseFailure(context: DiagnosticContext): Result<DiagnosticExplanation> {
            diagnoseCalls++
            return Result.success(DiagnosticExplanation(summary = "from $tier", providerTier = tier))
        }

        override suspend fun generateTestSuite(input: TestSuiteGenerationInput): Result<GeneratedTestSuite> {
            generateCalls++
            return Result.success(GeneratedTestSuite(suggestedCollectionName = "Suite $tier", providerTier = tier))
        }

        override suspend fun auditAttributionLink(report: AttributionAuditInput): Result<AttributionAuditReport> {
            auditCalls++
            return Result.success(AttributionAuditReport(plainEnglishSummary = "audit $tier", providerTier = tier))
        }
    }

    private class FakeNanoProvider(
        private val availability: NanoAvailability
    ) : OnDeviceAiCapability {
        var auditCalls = 0
        var diagnoseCalls = 0

        override suspend fun checkAvailability(): NanoAvailability = availability

        override fun supportsTask(taskType: AiTaskType): Boolean =
            taskType != AiTaskType.GENERATE_TEST_SUITE

        override suspend fun diagnoseFailure(context: DiagnosticContext): Result<DiagnosticExplanation> {
            diagnoseCalls++
            return Result.success(DiagnosticExplanation(summary = "from NANO", providerTier = AiProviderTier.GEMINI_NANO))
        }

        override suspend fun generateTestSuite(input: TestSuiteGenerationInput): Result<GeneratedTestSuite> =
            Result.failure(AiCopilotException.UnsupportedOnDeviceTaskException(AiTaskType.GENERATE_TEST_SUITE))

        override suspend fun auditAttributionLink(report: AttributionAuditInput): Result<AttributionAuditReport> {
            auditCalls++
            return Result.success(AttributionAuditReport(plainEnglishSummary = "audit NANO", providerTier = AiProviderTier.GEMINI_NANO))
        }
    }

    private fun createRouter(
        isPro: Boolean = false,
        hasQuota: Boolean = true,
        prefs: AiPreferences = AiPreferences(hasAcceptedCloudDisclosure = true),
        byokKey: String? = null,
        nanoAvailability: NanoAvailability = NanoAvailability.UNAVAILABLE,
        isOnline: Boolean = true
    ): Triple<AiRouter, FakeProvider, FakeProvider> {
        val entitlement = object : AiEntitlementChecker {
            override suspend fun isProEntitled(): Boolean = isPro
            override suspend fun hasRemainingCloudQuota(): Boolean = hasQuota
        }
        val keyStore = ByokKeyStore(InMemoryByokPersistence(), JvmAesGcmByokCipher())
        if (byokKey != null) keyStore.saveApiKey(byokKey)

        val firebase = FakeProvider(AiProviderTier.FIREBASE_AI)
        val byok = FakeProvider(AiProviderTier.BYOK)
        val nano = FakeNanoProvider(nanoAvailability)
        val router = AiRouter(
            entitlementChecker = entitlement,
            preferencesStore = FakePreferencesStore(prefs),
            byokKeyStore = keyStore,
            firebaseAiProvider = firebase,
            byokAiProvider = byok,
            geminiNanoProvider = nano,
            connectivityChecker = NetworkConnectivityChecker { isOnline }
        )
        return Triple(router, firebase, byok)
    }

    @Test
    fun `pro user with accepted disclosure routes to Firebase AI`() = runTest {
        val (router, firebase, byok) = createRouter(
            isPro = true,
            prefs = AiPreferences(hasAcceptedCloudDisclosure = true),
            byokKey = "sk-unused"
        )

        val result = router.diagnoseFailure(DiagnosticContext(uri = "https://example.com"))
        assertTrue(result.isSuccess)
        assertEquals(AiProviderTier.FIREBASE_AI, result.getOrThrow().providerTier)
        assertEquals(1, firebase.diagnoseCalls)
        assertEquals(0, byok.diagnoseCalls)
    }

    @Test
    fun `pro user without cloud consent fails with CloudConsentRequiredException`() = runTest {
        val (router, firebase, _) = createRouter(
            isPro = true,
            prefs = AiPreferences(hasAcceptedCloudDisclosure = false)
        )

        val result = router.generateTestSuite(TestSuiteGenerationInput(content = "checkout flow"))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is AiCopilotException.CloudConsentRequiredException)
        assertEquals(0, firebase.generateCalls)
    }

    @Test
    fun `pro user offline with preferOnDevice and Nano available uses Gemini Nano for lightweight tasks`() = runTest {
        val (router, firebase, _) = createRouter(
            isPro = true,
            prefs = AiPreferences(preferOnDeviceWhenOffline = true, hasAcceptedCloudDisclosure = true),
            nanoAvailability = NanoAvailability.AVAILABLE,
            isOnline = false
        )

        val auditResult = router.auditAttributionLink(AttributionAuditInput(url = "https://example.com?utm_source=x"))
        assertTrue(auditResult.isSuccess)
        assertEquals(AiProviderTier.GEMINI_NANO, auditResult.getOrThrow().providerTier)
        assertEquals(0, firebase.auditCalls)

        val suiteResult = router.generateTestSuite(TestSuiteGenerationInput(content = "test"))
        assertTrue(suiteResult.isFailure)
    }

    @Test
    fun `pro user over quota falls back to BYOK if configured else fails with QuotaExceededException`() = runTest {
        val (routerWithByok, _, byok) = createRouter(
            isPro = true,
            hasQuota = false,
            byokKey = "sk-byok-1234"
        )
        val okResult = routerWithByok.diagnoseFailure(DiagnosticContext(uri = "myapp://open"))
        assertTrue(okResult.isSuccess)
        assertEquals(AiProviderTier.BYOK, okResult.getOrThrow().providerTier)
        assertEquals(1, byok.diagnoseCalls)

        val (routerNoByok, _, _) = createRouter(
            isPro = true,
            hasQuota = false,
            byokKey = null
        )
        val failResult = routerNoByok.diagnoseFailure(DiagnosticContext(uri = "myapp://open"))
        assertTrue(failResult.isFailure)
        assertTrue(failResult.exceptionOrNull() is AiCopilotException.QuotaExceededException)
    }

    @Test
    fun `free user with BYOK key routes to BYOK`() = runTest {
        val (router, firebase, byok) = createRouter(
            isPro = false,
            byokKey = "AIzaSyTestKey9999",
            nanoAvailability = NanoAvailability.AVAILABLE
        )

        val result = router.generateTestSuite(TestSuiteGenerationInput(content = "https://example.com/item/{id}"))
        assertTrue(result.isSuccess)
        assertEquals(AiProviderTier.BYOK, result.getOrThrow().providerTier)
        assertEquals(1, byok.generateCalls)
        assertEquals(0, firebase.generateCalls)
    }

    @Test
    fun `free user without BYOK key uses Nano for supported tasks and prompts setup otherwise`() = runTest {
        val (routerWithNano, _, _) = createRouter(
            isPro = false,
            byokKey = null,
            nanoAvailability = NanoAvailability.AVAILABLE
        )
        val nanoAudit = routerWithNano.auditAttributionLink(AttributionAuditInput(url = "https://example.com"))
        assertTrue(nanoAudit.isSuccess)
        assertEquals(AiProviderTier.GEMINI_NANO, nanoAudit.getOrThrow().providerTier)

        val suitePrompt = routerWithNano.generateTestSuite(TestSuiteGenerationInput(content = "checkout"))
        assertTrue(suitePrompt.isFailure)
        assertTrue(suitePrompt.exceptionOrNull() is AiCopilotException.ProviderNotConfiguredException)

        val (routerNoProviders, _, _) = createRouter(
            isPro = false,
            byokKey = null,
            nanoAvailability = NanoAvailability.UNAVAILABLE
        )
        val diagnosePrompt = routerNoProviders.diagnoseFailure(DiagnosticContext(uri = "myapp://open"))
        assertTrue(diagnosePrompt.isFailure)
        assertTrue(diagnosePrompt.exceptionOrNull() is AiCopilotException.ProviderNotConfiguredException)
    }
}
