package com.simdea.deeplinktester.network

import com.simdea.deeplinktester.core.diagnostics.HopHintType
import com.simdea.deeplinktester.core.diagnostics.RedirectTracer
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import kotlin.concurrent.thread

class KtorHttpInspectorClientTest {

    private lateinit var serverSocket: ServerSocket
    private lateinit var client: KtorHttpInspectorClient
    private lateinit var serverThread: Thread
    private var port: Int = 0

    @Volatile
    private var running = true

    @Before
    fun setUp() {
        serverSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        port = serverSocket.localPort
        serverThread = thread(isDaemon = true) {
            while (running) {
                val socket = try {
                    serverSocket.accept()
                } catch (_: SocketException) {
                    break
                }
                socket.use { s ->
                    val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                    val requestLine = reader.readLine() ?: return@use
                    // Drain headers
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val path = requestLine.split(" ").getOrNull(1) ?: "/"
                    val response = when {
                        path.startsWith("/start") -> buildHttpResponse(
                            status = "302 Found",
                            headers = listOf(
                                "Location: http://127.0.0.1:$port/mid?utm_source=test",
                                "Content-Type: text/plain"
                            ),
                            body = ""
                        )
                        path.startsWith("/mid") -> buildHttpResponse(
                            status = "301 Moved Permanently",
                            headers = listOf("Location: myapp://product/99?pid=demo"),
                            body = ""
                        )
                        path.startsWith("/well-known-ok") -> buildHttpResponse(
                            status = "200 OK",
                            headers = listOf("Content-Type: application/json"),
                            body = """[{"relation":["delegate_permission/common.handle_all_urls"]}]"""
                        )
                        else -> buildHttpResponse(status = "404 Not Found", headers = emptyList(), body = "")
                    }
                    s.getOutputStream().write(response.toByteArray(Charsets.UTF_8))
                    s.getOutputStream().flush()
                }
            }
        }
        client = KtorHttpInspectorClient()
    }

    @After
    fun tearDown() {
        running = false
        client.close()
        serverSocket.close()
        serverThread.join(1000)
    }

    private fun buildHttpResponse(status: String, headers: List<String>, body: String): String {
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val allHeaders = buildList {
            addAll(headers)
            add("Content-Length: ${bodyBytes.size}")
            add("Connection: close")
        }
        return "HTTP/1.1 $status\r\n${allHeaders.joinToString("\r\n")}\r\n\r\n$body"
    }

    @Test
    fun `manual redirect mode captures 302 Location without auto-following`() = runTest {
        val snapshot = client.request(
            url = "http://127.0.0.1:$port/start",
            headers = mapOf("User-Agent" to "DeepLinkTester-Test"),
            followRedirects = false
        )

        assertEquals(302, snapshot.statusCode)
        assertEquals("http://127.0.0.1:$port/mid?utm_source=test", snapshot.location)
        assertFalse(snapshot.isNetworkError)
    }

    @Test
    fun `integrates with RedirectTracer across local HTTP server hops to custom scheme`() = runTest {
        val tracer = RedirectTracer(client)
        val result = tracer.trace("http://127.0.0.1:$port/start")

        assertEquals(3, result.totalHops)
        assertEquals(302, result.hops[0].statusCode)
        assertEquals(HopHintType.HTTP_REDIRECT, result.hops[0].hintType)
        assertEquals(301, result.hops[1].statusCode)
        assertEquals(HopHintType.CUSTOM_SCHEME_HANDOFF, result.hops[1].hintType)
        assertEquals("myapp://product/99?pid=demo", result.customSchemeHandoff)
        assertEquals("test", result.aggregatedAttribution.utm["utm_source"])
        assertEquals("demo", result.aggregatedAttribution.appsflyer["pid"])
        assertTrue(result.totalLatencyMs >= 0L)
    }

    @Test
    fun `reads 200 JSON response body and content type`() = runTest {
        val snapshot = client.request(url = "http://127.0.0.1:$port/well-known-ok")

        assertEquals(200, snapshot.statusCode)
        assertTrue(snapshot.contentType?.contains("application/json") == true)
        assertTrue(snapshot.body.contains("handle_all_urls"))
    }
}
