package com.simdea.deeplinktester.ui.main

import com.simdea.deeplinktester.ai.AiCopilotException
import com.simdea.deeplinktester.ai.AiPreferences
import com.simdea.deeplinktester.ai.AiPreferencesStore
import com.simdea.deeplinktester.ai.ByokProviderType
import com.simdea.deeplinktester.core.ai.AiCopilotService
import com.simdea.deeplinktester.core.ai.AiProviderTier
import com.simdea.deeplinktester.core.ai.AttributionAuditInput
import com.simdea.deeplinktester.core.ai.AttributionAuditReport
import com.simdea.deeplinktester.core.ai.DiagnosticContext
import com.simdea.deeplinktester.core.ai.DiagnosticExplanation
import com.simdea.deeplinktester.core.ai.GeneratedTestSuite
import com.simdea.deeplinktester.core.ai.TestSuiteGenerationInput
import com.simdea.deeplinktester.core.template.EnvironmentVariableValue
import com.simdea.deeplinktester.core.template.TemplateResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModelAuditTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `auditLink redacts secrets handles cloud consent and populates AiAuditUiState`() = runTest {
        var capturedAuditInput: AttributionAuditInput? = null
        val prefs = MutableStateFlow(AiPreferences(hasAcceptedCloudDisclosure = false))
        val fakePrefs = object : AiPreferencesStore {
            override val preferencesFlow: Flow<AiPreferences> = prefs
            override suspend fun getPreferences(): AiPreferences = prefs.value
            override suspend fun setPreferOnDeviceWhenOffline(enabled: Boolean) {}
            override suspend fun setHasAcceptedCloudDisclosure(accepted: Boolean) {
                prefs.value = prefs.value.copy(hasAcceptedCloudDisclosure = accepted)
            }
            override suspend fun updateByokConfig(providerType: ByokProviderType, modelName: String, baseUrl: String) {}
        }

        val fakeAi = object : AiCopilotService {
            override suspend fun diagnoseFailure(context: DiagnosticContext): Result<DiagnosticExplanation> =
                error("unused")
            override suspend fun generateTestSuite(input: TestSuiteGenerationInput): Result<GeneratedTestSuite> =
                error("unused")
            override suspend fun auditAttributionLink(report: AttributionAuditInput): Result<AttributionAuditReport> {
                capturedAuditInput = report
                return if (!prefs.value.hasAcceptedCloudDisclosure) {
                    Result.failure(AiCopilotException.CloudConsentRequiredException())
                } else {
                    Result.success(
                        AttributionAuditReport(
                            plainEnglishSummary = "Campaign link preserves utm_source=meta.",
                            providerTier = AiProviderTier.FIREBASE_AI
                        )
                    )
                }
            }
        }

        val vm = MainViewModel(
            userPreferencesRepository = null,
            aiCopilotService = fakeAi,
            aiPreferencesStore = fakePrefs,
            ioDispatcher = testDispatcher
        )

        vm.auditLink(
            rawUri = "https://{{host}}/promo?utm_source=meta&api_key={{secret_key}}",
            secretVariables = mapOf(
                "host" to EnvironmentVariableValue("stg.example.com", isSecret = false),
                "secret_key" to EnvironmentVariableValue("top-secret-key", isSecret = true)
            )
        )

        assertTrue(vm.aiAuditState.value.isVisible)
        assertTrue(vm.aiAuditState.value.showCloudDisclosureDialog)
        assertFalse(vm.aiAuditState.value.auditedUrl.contains("top-secret-key"))
        assertTrue(vm.aiAuditState.value.auditedUrl.contains("stg.example.com"))
        assertTrue(vm.aiAuditState.value.auditedUrl.contains(TemplateResolver.REDACTED_PLACEHOLDER))
        assertEquals("meta", capturedAuditInput!!.decodedAttribution?.utm?.get("utm_source"))

        vm.acceptCloudDisclosureAndRetryAudit()

        assertFalse(vm.aiAuditState.value.showCloudDisclosureDialog)
        assertNull(vm.aiAuditState.value.error)
        assertEquals(
            "Campaign link preserves utm_source=meta.",
            vm.aiAuditState.value.report?.plainEnglishSummary
        )

        vm.dismissAuditSheet()
        assertFalse(vm.aiAuditState.value.isVisible)
    }
}
