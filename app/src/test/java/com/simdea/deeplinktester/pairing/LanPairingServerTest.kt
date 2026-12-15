package com.simdea.deeplinktester.pairing

import com.simdea.deeplinktester.core.model.ExtraType
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.core.model.IntentFlag
import com.simdea.deeplinktester.platform.LaunchResult
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.Socket
import java.security.SecureRandom
import java.util.Base64

class LanPairingServerTest {

    private var activeServer: LanPairingServer? = null
    private val json = Json { ignoreUnknownKeys = true }

    @After
    fun tearDown() {
        activeServer?.stop()
    }

    @Test
    fun `start exposes wsUrl and qrPayload with 6-digit pin, stop resets running state`() {
        val server = LanPairingServer(
            onLaunchRequest = { _, _ -> LaunchResult.Success("pkg", "pkg/.Main") },
            preferredPort = 0,
            localIpProvider = { "192.168.1.42" },
            pinGenerator = { "654321" }
        )
        activeServer = server

        val started = server.start()
        assertTrue(started.isRunning)
        assertTrue(started.port > 0)
        assertEquals("654321", started.pin)
        assertEquals("ws://192.168.1.42:${started.port}", started.wsUrl)
        assertEquals("ws://192.168.1.42:${started.port}?pin=654321", started.qrPayload)

        server.stop()
        val stopped = server.state.value
        assertFalse(stopped.isRunning)
        assertEquals(0, stopped.port)
        assertEquals("", stopped.pin)
    }

    @Test
    fun `processTextMessage authenticates pin from payload or query and maps LaunchResult statuses`() {
        var lastUri = ""
        var lastConfig: IntentConfig? = null
        var nextResult: LaunchResult = LaunchResult.Success(
            resolvedPackage = "com.example.shop",
            resolvedActivity = "com.example.shop/.CartActivity"
        )

        val server = LanPairingServer(
            onLaunchRequest = { uri, cfg ->
                lastUri = uri
                lastConfig = cfg
                nextResult
            },
            preferredPort = 0,
            localIpProvider = { "10.0.0.5" },
            pinGenerator = { "123456" }
        )
        activeServer = server
        server.start()

        // 1. Missing PIN -> security_blocked
        val missingPinReply = json.decodeFromString<LanPairingResponse>(
            server.processTextMessage("""{"type":"launch_deeplink","uri":"myapp://cart"}""")
        )
        assertFalse(missingPinReply.success)
        assertEquals("security_blocked", missingPinReply.status)

        // 2. Wrong PIN -> security_blocked
        val wrongPinReply = json.decodeFromString<LanPairingResponse>(
            server.processTextMessage("""{"type":"launch_deeplink","pin":"000000","uri":"myapp://cart"}""")
        )
        assertFalse(wrongPinReply.success)
        assertEquals("security_blocked", wrongPinReply.status)

        // 3. Valid PIN in JSON payload + full IntentConfig matching mcp-cli schema
        val payloadWithConfig = """
            {
              "type": "launch_deeplink",
              "pin": "123456",
              "uri": "https://example.com/item/42",
              "intentConfig": {
                "action": "android.intent.action.VIEW",
                "categories": ["android.intent.category.BROWSABLE"],
                "flags": ["FLAG_ACTIVITY_NEW_TASK", "FLAG_ACTIVITY_CLEAR_TOP"],
                "targetPackage": "com.example.shop",
                "targetComponent": null,
                "mimeType": null,
                "extras": [{"key": "coupon", "type": "STRING", "value": "SAVE20"}]
              }
            }
        """.trimIndent()
        val successReply = json.decodeFromString<LanPairingResponse>(
            server.processTextMessage(payloadWithConfig)
        )
        assertTrue(successReply.success)
        assertEquals("launched", successReply.status)
        assertEquals("com.example.shop", successReply.resolvedPackage)
        assertEquals("com.example.shop/.CartActivity", successReply.resolvedComponent)
        assertEquals("https://example.com/item/42", lastUri)
        assertNotNull(lastConfig)
        assertEquals(
            listOf(IntentFlag.FLAG_ACTIVITY_NEW_TASK, IntentFlag.FLAG_ACTIVITY_CLEAR_TOP),
            lastConfig!!.flags
        )
        assertEquals(ExtraType.STRING, lastConfig!!.extras.single().type)
        assertEquals("SAVE20", lastConfig!!.extras.single().value)

        // 4. Valid PIN via query string when payload omits pin + NoMatchingHandler
        nextResult = LaunchResult.NoMatchingHandler("myapp://unknown")
        val noHandlerReply = json.decodeFromString<LanPairingResponse>(
            server.processTextMessage(
                rawMessage = """{"type":"launch_deeplink","uri":"myapp://unknown"}""",
                queryPin = "123456"
            )
        )
        assertFalse(noHandlerReply.success)
        assertEquals("no_matching_handler", noHandlerReply.status)

        // 5. InvalidInput -> device_error
        nextResult = LaunchResult.InvalidInput("Malformed URI")
        val invalidInputReply = json.decodeFromString<LanPairingResponse>(
            server.processTextMessage(
                rawMessage = """{"type":"launch_deeplink","pin":"123456","uri":"bad"}"""
            )
        )
        assertFalse(invalidInputReply.success)
        assertEquals("device_error", invalidInputReply.status)

        // Dispatch log recorded all 5 attempts newest-first
        val log = server.state.value.dispatchLog
        assertEquals(5, log.size)
        assertEquals("device_error", log[0].status)
        assertEquals("launched", log[2].status)
    }

    @Test
    fun `websocket RFC 6455 handshake and masked text frame exchange works over TCP`() {
        val server = LanPairingServer(
            onLaunchRequest = { uri, _ ->
                LaunchResult.Success(
                    resolvedPackage = "com.demo",
                    resolvedActivity = "com.demo/.DeepActivity"
                )
            },
            preferredPort = 0,
            localIpProvider = { "127.0.0.1" },
            pinGenerator = { "987654" }
        )
        activeServer = server
        val state = server.start()

        Socket("127.0.0.1", state.port).use { socket ->
            socket.soTimeout = 5_000
            val out = socket.getOutputStream()
            val input = BufferedInputStream(socket.getInputStream())

            val wsKeyBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val wsKey = Base64.getEncoder().encodeToString(wsKeyBytes)
            val handshakeReq = buildString {
                append("GET /?pin=987654 HTTP/1.1\r\n")
                append("Host: 127.0.0.1:${state.port}\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Key: $wsKey\r\n")
                append("Sec-WebSocket-Version: 13\r\n")
                append("\r\n")
            }
            out.write(handshakeReq.toByteArray(Charsets.US_ASCII))
            out.flush()

            // Read HTTP 101 response headers
            val headerLines = mutableListOf<String>()
            while (true) {
                val line = readLine(input)
                if (line.isEmpty()) break
                headerLines += line
            }
            assertTrue(headerLines.first().contains("101"))
            val expectedAccept = LanPairingServer.computeWebSocketAccept(wsKey)
            assertTrue(headerLines.any { it.equals("Sec-WebSocket-Accept: $expectedAccept", ignoreCase = true) })

            // Send masked WebSocket text frame
            val msg = """{"type":"launch_deeplink","uri":"myapp://profile"}"""
            writeMaskedTextFrame(out, msg)

            // Read unmasked server text frame
            val replyText = readUnmaskedTextFrame(input)
            val parsed = json.decodeFromString<LanPairingResponse>(replyText)
            assertTrue(parsed.success)
            assertEquals("launched", parsed.status)
            assertEquals("com.demo/.DeepActivity", parsed.resolvedComponent)
        }
    }

    private fun readLine(input: BufferedInputStream): String {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1 || b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }

    private fun writeMaskedTextFrame(out: java.io.OutputStream, text: String) {
        val payload = text.toByteArray(Charsets.UTF_8)
        val mask = byteArrayOf(0x12, 0x34, 0x56, 0x78)
        val buf = ByteArrayOutputStream()
        buf.write(0x81) // FIN + TEXT
        buf.write(0x80 or payload.size) // MASK + len (<126)
        buf.write(mask)
        for (i in payload.indices) {
            buf.write(payload[i].toInt() xor mask[i % 4].toInt())
        }
        out.write(buf.toByteArray())
        out.flush()
    }

    private fun readUnmaskedTextFrame(input: BufferedInputStream): String {
        val b0 = input.read()
        val b1 = input.read()
        assertEquals(0x81, b0)
        var len = b1 and 0x7F
        if (len == 126) {
            len = (input.read() shl 8) or input.read()
        }
        val payload = ByteArray(len)
        var read = 0
        while (read < len) {
            val n = input.read(payload, read, len - read)
            if (n <= 0) break
            read += n
        }
        return payload.toString(Charsets.UTF_8)
    }
}
