package com.simdea.deeplinktester.core.diagnostics

import com.simdea.deeplinktester.core.network.HttpInspectorClient
import com.simdea.deeplinktester.core.network.HttpResponseSnapshot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedirectTracerTest {

    private class FakeHttpInspectorClient(
        private val handler: (method: String, url: String, headers: Map<String, String>, followRedirects: Boolean) -> HttpResponseSnapshot
    ) : HttpInspectorClient {
        val recordedHeaders = mutableListOf<Map<String, String>>()

        override suspend fun request(
            method: String,
            url: String,
            headers: Map<String, String>,
            followRedirects: Boolean,
            timeoutMs: Long
        ): HttpResponseSnapshot {
            recordedHeaders.add(headers)
            return handler(method, url, headers, followRedirects)
        }
    }

    @Test
    fun `traces multi-hop HTTP redirect chain to custom scheme handoff and tracks param diffs`() = runTest {
        val client = FakeHttpInspectorClient { _, url, _, followRedirects ->
            assertFalse("Tracer must disable automatic redirects", followRedirects)
            when {
                url.startsWith("https://short.link/deal") -> HttpResponseSnapshot(
                    url = url,
                    statusCode = 301,
                    headers = mapOf(
                        "Location" to listOf("https://tracker.example.com/click?utm_source=email&pid=partner_a"),
                        "Content-Type" to listOf("text/html")
                    ),
                    latencyMs = 25
                )
                url.startsWith("https://tracker.example.com/click") -> HttpResponseSnapshot(
                    url = url,
                    statusCode = 302,
                    headers = mapOf(
                        "Location" to listOf("myapp://product/42?pid=partner_a&af_dp=myapp%3A%2F%2Finner")
                    ),
                    latencyMs = 40
                )
                else -> error("Unexpected URL: $url")
            }
        }

        val tracer = RedirectTracer(client)
        val result = tracer.trace("https://short.link/deal?utm_source=email&fbclid=123", UserAgentPreset.ANDROID_MOBILE)

        assertEquals(3, result.totalHops)
        assertEquals(65L, result.totalLatencyMs)
        assertFalse(result.loopDetected)
        assertFalse(result.hasHttpsDowngrade)
        assertEquals("myapp://product/42?pid=partner_a&af_dp=myapp%3A%2F%2Finner", result.customSchemeHandoff)
        assertEquals("myapp://product/42?pid=partner_a&af_dp=myapp%3A%2F%2Finner", result.finalUrl)

        val hop0 = result.hops[0]
        assertEquals(301, hop0.statusCode)
        assertEquals(HopHintType.HTTP_REDIRECT, hop0.hintType)

        val hop1 = result.hops[1]
        assertEquals(302, hop1.statusCode)
        assertEquals(HopHintType.CUSTOM_SCHEME_HANDOFF, hop1.hintType)
        assertEquals(listOf("pid"), hop1.addedParams)
        assertEquals(listOf("fbclid"), hop1.droppedParams)

        val hop2 = result.hops[2]
        assertEquals(HopHintType.CUSTOM_SCHEME_HANDOFF, hop2.hintType)
        assertEquals(listOf("af_dp"), hop2.addedParams)
        assertEquals(listOf("utm_source"), hop2.droppedParams)

        assertEquals("email", result.aggregatedAttribution.utm["utm_source"])
        assertEquals("partner_a", result.aggregatedAttribution.appsflyer["pid"])
        assertEquals(UserAgentPreset.ANDROID_MOBILE.userAgent, client.recordedHeaders.first()["User-Agent"])
    }

    @Test
    fun `detects redirect loop and stops cleanly`() = runTest {
        val client = FakeHttpInspectorClient { _, url, _, _ ->
            when (url) {
                "https://loop.example.com/a" -> HttpResponseSnapshot(
                    url = url,
                    statusCode = 302,
                    headers = mapOf("Location" to listOf("https://loop.example.com/b"))
                )
                "https://loop.example.com/b" -> HttpResponseSnapshot(
                    url = url,
                    statusCode = 302,
                    headers = mapOf("Location" to listOf("https://loop.example.com/a"))
                )
                else -> error("Unexpected URL: $url")
            }
        }

        val result = RedirectTracer(client).trace("https://loop.example.com/a")

        assertTrue(result.loopDetected)
        assertEquals(3, result.totalHops)
        assertEquals(HopHintType.LOOP_DETECTED, result.hops.last().hintType)
        assertTrue(result.hops.last().error?.contains("Redirect loop") == true)
    }

    @Test
    fun `detects HTTPS to HTTP downgrade and resolves relative Location`() = runTest {
        val client = FakeHttpInspectorClient { _, url, _, _ ->
            when (url) {
                "https://secure.example.com/start" -> HttpResponseSnapshot(
                    url = url,
                    statusCode = 302,
                    headers = mapOf("Location" to listOf("http://legacy.example.com/landing"))
                )
                "http://legacy.example.com/landing" -> HttpResponseSnapshot(
                    url = url,
                    statusCode = 302,
                    headers = mapOf("Location" to listOf("/done?ok=1"))
                )
                "http://legacy.example.com/done?ok=1" -> HttpResponseSnapshot(
                    url = url,
                    statusCode = 200,
                    headers = mapOf("Content-Type" to listOf("application/json")),
                    body = "{}"
                )
                else -> error("Unexpected URL: $url")
            }
        }

        val result = RedirectTracer(client).trace("https://secure.example.com/start")

        assertTrue(result.hasHttpsDowngrade)
        assertTrue(result.hops[0].httpsDowngrade)
        assertFalse(result.hops[1].httpsDowngrade)
        assertEquals("http://legacy.example.com/done?ok=1", result.finalUrl)
        assertEquals(HopHintType.TERMINAL, result.hops.last().hintType)
    }

    @Test
    fun `detects HTML meta refresh and JS redirects on 200 text html`() = runTest {
        val client = FakeHttpInspectorClient { _, url, _, _ ->
            when (url) {
                "https://example.com/meta" -> HttpResponseSnapshot(
                    url = url,
                    statusCode = 200,
                    headers = mapOf("Content-Type" to listOf("text/html; charset=utf-8")),
                    body = """<html><head><meta http-equiv="refresh" content="0;url=https://example.com/js"></head></html>"""
                )
                "https://example.com/js" -> HttpResponseSnapshot(
                    url = url,
                    statusCode = 200,
                    headers = mapOf("Content-Type" to listOf("text/html")),
                    body = """<script>window.location.href = "https://example.com/final";</script>"""
                )
                "https://example.com/final" -> HttpResponseSnapshot(
                    url = url,
                    statusCode = 200,
                    headers = mapOf("Content-Type" to listOf("text/html")),
                    body = "<html><body>Welcome</body></html>"
                )
                else -> error("Unexpected URL: $url")
            }
        }

        val result = RedirectTracer(client).trace("https://example.com/meta", UserAgentPreset.IOS_SAFARI)

        assertEquals(3, result.totalHops)
        assertEquals(HopHintType.HTML_META_REFRESH, result.hops[0].hintType)
        assertEquals(HopHintType.JS_REDIRECT, result.hops[1].hintType)
        assertEquals(HopHintType.TERMINAL, result.hops[2].hintType)
        assertEquals("https://example.com/final", result.finalUrl)
        assertEquals(UserAgentPreset.IOS_SAFARI.userAgent, client.recordedHeaders.first()["User-Agent"])
    }

    @Test
    fun `handles direct custom scheme input and network error gracefully`() = runTest {
        val client = FakeHttpInspectorClient { _, url, _, _ ->
            HttpResponseSnapshot(url = url, statusCode = 0, error = "DNS failed")
        }

        val customResult = RedirectTracer(client).trace("myapp://open?utm_source=qr")
        assertEquals(1, customResult.totalHops)
        assertEquals(HopHintType.CUSTOM_SCHEME_HANDOFF, customResult.hops[0].hintType)
        assertEquals("myapp://open?utm_source=qr", customResult.customSchemeHandoff)

        val errResult = RedirectTracer(client).trace("https://missing.invalid/link")
        assertEquals(1, errResult.totalHops)
        assertEquals(HopHintType.ERROR, errResult.hops[0].hintType)
        assertEquals("DNS failed", errResult.hops[0].error)
    }
}
