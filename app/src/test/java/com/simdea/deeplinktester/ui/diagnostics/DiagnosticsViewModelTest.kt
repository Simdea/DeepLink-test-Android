package com.simdea.deeplinktester.ui.diagnostics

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
import com.simdea.deeplinktester.core.diagnostics.CheckStatus
import com.simdea.deeplinktester.core.diagnostics.UserAgentPreset
import com.simdea.deeplinktester.core.network.HttpInspectorClient
import com.simdea.deeplinktester.core.network.HttpResponseSnapshot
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticsViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun fakeClient(): HttpInspectorClient = object : HttpInspectorClient {
        override suspend fun request(
            method: String,
            url: String,
            headers: Map<String, String>,
            followRedirects: Boolean,
            timeoutMs: Long
        ): HttpResponseSnapshot = when (url) {
            "https://shop.example.com/deal/42?utm_source=meta" -> HttpResponseSnapshot(
                url = url,
                statusCode = 302,
                headers = mapOf("Location" to listOf("myapp://deal?pid=social"))
            )
            "https://shop.example.com/.well-known/assetlinks.json" -> HttpResponseSnapshot(
                url = url,
                statusCode = 200,
                headers = mapOf("Content-Type" to listOf("application/json")),
                body = """
                    [
                      {
                        "relation": ["delegate_permission/common.handle_all_urls"],
                        "target": {
                          "namespace": "android_app",
                          "package_name": "com.simdea.deeplinktester",
                          "sha256_cert_fingerprints": [
                            "14:6D:E9:83:C5:73:06:50:D8:EE:B9:95:2F:34:FC:64:16:A0:83:42:E6:1D:BE:A8:8A:04:96:B2:3F:CF:44:E5"
                          ]
                        }
                      }
                    ]
                """.trimIndent()
            )
            "https://shop.example.com/.well-known/apple-app-site-association" -> HttpResponseSnapshot(
                url = url,
                statusCode = 200,
                headers = mapOf("Content-Type" to listOf("application/json")),
                body = """
                    {
                      "applinks": {
                        "details": [
                          {
                            "appIDs": ["TEAM123.com.simdea.deeplinktester"],
                            "components": [{"/": "/deal/*"}]
                          }
                        ]
                      }
                    }
                """.trimIndent()
            )
            else -> HttpResponseSnapshot(url = url, statusCode = 404)
        }
    }

    @Test
    fun `onUrlChanged decodes attribution immediately and inspectAll populates trace and domain checks`() = runTest {
        val vm = DiagnosticsViewModel(
            httpClient = fakeClient(),
            ioDispatcher = testDispatcher
        )

        vm.onUrlChanged("https://shop.example.com/deal/42?utm_source=meta")
        assertEquals("meta", vm.uiState.value.attribution?.utm?.get("utm_source"))

        vm.onExpectedPackageNameChanged("com.simdea.deeplinktester")
        vm.onExpectedBundleIdChanged("com.simdea.deeplinktester")
        vm.onUserAgentSelected(UserAgentPreset.IOS_SAFARI)
        vm.inspectAll()

        val state = vm.uiState.value
        assertFalse(state.isBusy)
        assertNull(state.errorMessage)

        assertNotNull(state.traceResult)
        assertEquals(2, state.traceResult?.totalHops)
        assertEquals("myapp://deal?pid=social", state.traceResult?.customSchemeHandoff)
        assertEquals("social", state.attribution?.appsflyer?.get("pid"))

        assertEquals(CheckStatus.PASS, state.assetLinksResult?.status)
        assertEquals(CheckStatus.PASS, state.aasaResult?.status)
    }

    @Test
    fun `inspectAll sets validation error when urlInput is blank`() = runTest {
        val vm = DiagnosticsViewModel(
            httpClient = fakeClient(),
            ioDispatcher = testDispatcher
        )

        vm.inspectAll()

        assertTrue(vm.uiState.value.errorMessage?.isNotBlank() == true)
        assertNull(vm.uiState.value.traceResult)
    }

    @Test
    fun `explainWithAi redacts secrets passes full diagnostic context and handles cloud consent`() = runTest {
        var capturedContext: DiagnosticContext? = null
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
            override suspend fun diagnoseFailure(context: DiagnosticContext): Result<DiagnosticExplanation> {
                capturedContext = context
                return if (!prefs.value.hasAcceptedCloudDisclosure) {
                    Result.failure(AiCopilotException.CloudConsentRequiredException())
                } else {
                    Result.success(
                        DiagnosticExplanation(
                            summary = "Missing autoVerify on intent-filter",
                            providerTier = AiProviderTier.FIREBASE_AI
                        )
                    )
                }
            }
            override suspend fun generateTestSuite(input: TestSuiteGenerationInput): Result<GeneratedTestSuite> =
                error("unused")
            override suspend fun auditAttributionLink(report: AttributionAuditInput): Result<AttributionAuditReport> =
                error("unused")
        }

        val vm = DiagnosticsViewModel(
            httpClient = fakeClient(),
            initialUrl = "https://shop.example.com/deal/42?token=super-secret-value",
            ioDispatcher = testDispatcher,
            initialLaunchError = "No app found to handle super-secret-value",
            aiCopilotService = fakeAi,
            aiPreferencesStore = fakePrefs,
            secretVariablesProvider = {
                mapOf("token" to EnvironmentVariableValue(value = "super-secret-value", isSecret = true))
            }
        )

        vm.inspectAll()
        vm.explainWithAi("assetlinks check failed")

        assertTrue(vm.uiState.value.showCloudDisclosureDialog)
        assertNull(vm.uiState.value.aiExplanation)
        assertFalse(capturedContext!!.uri.contains("super-secret-value"))
        assertTrue(capturedContext!!.uri.contains(TemplateResolver.REDACTED_PLACEHOLDER))
        assertFalse(capturedContext!!.launchError!!.contains("super-secret-value"))
        assertNotNull(capturedContext!!.redirectTrace)
        assertNotNull(capturedContext!!.assetLinks)
        assertNotNull(capturedContext!!.aasa)

        vm.acceptCloudDisclosureAndRetry()

        assertFalse(vm.uiState.value.showCloudDisclosureDialog)
        assertNull(vm.uiState.value.aiError)
        assertEquals("Missing autoVerify on intent-filter", vm.uiState.value.aiExplanation?.summary)
        assertTrue(prefs.value.hasAcceptedCloudDisclosure)
    }
}
