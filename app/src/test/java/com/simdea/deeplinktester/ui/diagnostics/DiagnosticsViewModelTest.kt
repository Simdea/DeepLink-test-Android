package com.simdea.deeplinktester.ui.diagnostics

import com.simdea.deeplinktester.core.diagnostics.CheckStatus
import com.simdea.deeplinktester.core.diagnostics.UserAgentPreset
import com.simdea.deeplinktester.core.network.HttpInspectorClient
import com.simdea.deeplinktester.core.network.HttpResponseSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
}
