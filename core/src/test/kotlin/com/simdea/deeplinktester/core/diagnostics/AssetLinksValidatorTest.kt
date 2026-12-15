package com.simdea.deeplinktester.core.diagnostics

import com.simdea.deeplinktester.core.network.HttpInspectorClient
import com.simdea.deeplinktester.core.network.HttpResponseSnapshot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssetLinksValidatorTest {

    private val validFingerprint = "14:6D:E9:83:C5:73:06:50:D8:EE:B9:95:2F:34:FC:64:16:A0:83:42:E6:1D:BE:A8:8A:04:96:B2:3F:CF:44:E5"

    private fun validatorWith(response: HttpResponseSnapshot) = AssetLinksValidator(
        httpClient = object : HttpInspectorClient {
            override suspend fun request(
                method: String,
                url: String,
                headers: Map<String, String>,
                followRedirects: Boolean,
                timeoutMs: Long
            ): HttpResponseSnapshot {
                assertFalse(followRedirects)
                return response.copy(url = url)
            }
        }
    )

    @Test
    fun `passes valid assetlinks json with matching package and normalized fingerprint`() = runTest {
        val body = """
            [
              {
                "relation": ["delegate_permission/common.handle_all_urls"],
                "target": {
                  "namespace": "android_app",
                  "package_name": "com.simdea.deeplinktester",
                  "sha256_cert_fingerprints": ["$validFingerprint"]
                }
              }
            ]
        """.trimIndent()

        val result = validatorWith(
            HttpResponseSnapshot(
                url = "",
                statusCode = 200,
                headers = mapOf("Content-Type" to listOf("application/json; charset=utf-8")),
                body = body
            )
        ).validate(
            domainOrUrl = "https://example.com/product/42",
            expectedPackageName = "com.simdea.deeplinktester",
            expectedSha256 = validFingerprint.replace(":", "").lowercase()
        )

        assertEquals("https://example.com/.well-known/assetlinks.json", result.url)
        assertEquals(CheckStatus.PASS, result.status)
        assertEquals(1, result.targets.size)
        assertTrue(result.targets[0].validFingerprints)
        assertTrue(result.checks.all { it.status == CheckStatus.PASS })
    }

    @Test
    fun `fails when assetlinks returns HTTP redirect`() = runTest {
        val result = validatorWith(
            HttpResponseSnapshot(
                url = "",
                statusCode = 301,
                headers = mapOf("Location" to listOf("https://www.example.com/.well-known/assetlinks.json"))
            )
        ).validate("example.com")

        assertEquals(CheckStatus.FAIL, result.status)
        assertEquals(301, result.httpStatus)
        val reachable = result.checks.first { it.id == "assetlinks_reachable" }
        assertEquals(CheckStatus.FAIL, reachable.status)
        assertTrue(reachable.details.contains("without redirects"))
    }

    @Test
    fun `fails on malformed SHA-256 fingerprint and missing relation`() = runTest {
        val body = """
            [
              {
                "relation": ["delegate_permission/common.get_login_creds"],
                "target": {
                  "namespace": "android_app",
                  "package_name": "com.example.app",
                  "sha256_cert_fingerprints": ["BAD:FINGERPRINT"]
                }
              }
            ]
        """.trimIndent()

        val result = validatorWith(
            HttpResponseSnapshot(
                url = "",
                statusCode = 200,
                headers = mapOf("Content-Type" to listOf("text/plain")),
                body = body
            )
        ).validate("example.com")

        assertEquals(CheckStatus.FAIL, result.status)
        assertEquals(CheckStatus.WARN, result.checks.first { it.id == "assetlinks_content_type" }.status)
        assertEquals(CheckStatus.FAIL, result.checks.first { it.id == "assetlinks_relation" }.status)
        assertEquals(CheckStatus.FAIL, result.checks.first { it.id == "assetlinks_targets" }.status)
        assertFalse(result.targets[0].validFingerprints)
    }

    @Test
    fun `fails when body is non-JSON HTML error page`() = runTest {
        val result = validatorWith(
            HttpResponseSnapshot(
                url = "",
                statusCode = 200,
                headers = mapOf("Content-Type" to listOf("text/html")),
                body = "<html><body>Not JSON</body></html>"
            )
        ).validate("example.com")

        assertEquals(CheckStatus.FAIL, result.status)
        assertEquals(CheckStatus.FAIL, result.checks.first { it.id == "assetlinks_content_type" }.status)
        assertEquals(CheckStatus.FAIL, result.checks.first { it.id == "assetlinks_json" }.status)
    }
}
