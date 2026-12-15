package com.simdea.deeplinktester.pairing

import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.platform.LaunchResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class LanDispatchLogEntry(
    val id: Long,
    val timestampMillis: Long,
    val remoteAddress: String,
    val type: String,
    val uri: String,
    val status: String,
    val success: Boolean,
    val detail: String? = null
)

data class LanPairingState(
    val isRunning: Boolean = false,
    val hostIp: String = "127.0.0.1",
    val port: Int = 0,
    val pin: String = "",
    val lastError: String? = null,
    val dispatchLog: List<LanDispatchLogEntry> = emptyList()
) {
    val wsUrl: String
        get() = if (isRunning && port > 0) "ws://$hostIp:$port" else ""

    val qrPayload: String
        get() = if (isRunning && port > 0 && pin.isNotBlank()) "ws://$hostIp:$port?pin=$pin" else ""
}

@Serializable
data class LanPairingRequest(
    val type: String = "launch_deeplink",
    val pin: String? = null,
    val uri: String? = null,
    val intentConfig: IntentConfig? = null
)

@Serializable
data class LanPairingResponse(
    val success: Boolean,
    val status: String,
    val resolvedPackage: String? = null,
    val resolvedComponent: String? = null,
    val error: String? = null
)

/**
 * Foreground-scoped local WebSocket server (RFC 6455 over standard JDK [ServerSocket])
 * that lets `deeplink-tester-mcp` / CLI dispatch deep links over Wi-Fi LAN using a
 * 6-digit PIN and QR pairing payload `ws://<local-ip>:<port>?pin=<pin>`.
 */
class LanPairingServer(
    private val onLaunchRequest: (uri: String, config: IntentConfig) -> LaunchResult,
    private val preferredPort: Int = DEFAULT_PORT,
    private val localIpProvider: () -> String = ::resolveLocalIpv4Address,
    private val pinGenerator: () -> String = ::generateSixDigitPin,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = false
    }

    private val running = AtomicBoolean(false)
    private val logIdGen = AtomicLong(1L)
    private val clientSockets = CopyOnWriteArrayList<Socket>()
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "lan-pairing-worker").apply { isDaemon = true }
    }

    @Volatile
    private var serverSocket: ServerSocket? = null

    private val _state = MutableStateFlow(LanPairingState())
    val state: StateFlow<LanPairingState> = _state.asStateFlow()

    @Synchronized
    fun start(): LanPairingState {
        if (running.get() && serverSocket != null) {
            return _state.value
        }

        val boundSocket = runCatching {
            ServerSocket(preferredPort)
        }.getOrElse {
            if (preferredPort != 0) {
                ServerSocket(0)
            } else {
                throw it
            }
        }

        val pin = pinGenerator()
        val hostIp = localIpProvider()
        serverSocket = boundSocket
        running.set(true)

        val newState = LanPairingState(
            isRunning = true,
            hostIp = hostIp,
            port = boundSocket.localPort,
            pin = pin,
            lastError = null,
            dispatchLog = _state.value.dispatchLog
        )
        _state.value = newState

        executor.execute { acceptLoop(boundSocket) }
        return newState
    }

    @Synchronized
    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        for (socket in clientSockets) {
            runCatching { socket.close() }
        }
        clientSockets.clear()
        _state.update {
            it.copy(
                isRunning = false,
                port = 0,
                pin = ""
            )
        }
    }

    fun regeneratePin(): String {
        val newPin = pinGenerator()
        _state.update { it.copy(pin = newPin) }
        return newPin
    }

    fun clearLog() {
        _state.update { it.copy(dispatchLog = emptyList()) }
    }

    private fun acceptLoop(server: ServerSocket) {
        while (running.get() && !server.isClosed) {
            try {
                val client = server.accept()
                clientSockets.add(client)
                executor.execute { handleClient(client) }
            } catch (_: SocketException) {
                break
            } catch (e: Exception) {
                if (running.get()) {
                    _state.update { it.copy(lastError = e.message ?: "Accept error") }
                }
            }
        }
    }

    private fun handleClient(socket: Socket) {
        val remoteAddr = socket.inetAddress?.hostAddress ?: "unknown"
        try {
            socket.soTimeout = 30_000
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()

            val handshake = readHttpUpgradeRequest(input) ?: return
            val wsKey = handshake.headers["sec-websocket-key"]
            if (wsKey.isNullOrBlank()) {
                output.write("HTTP/1.1 400 Bad Request\r\nConnection: close\r\n\r\n".toByteArray())
                output.flush()
                return
            }

            val acceptKey = computeWebSocketAccept(wsKey)
            val responseHeaders = buildString {
                append("HTTP/1.1 101 Switching Protocols\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Accept: ").append(acceptKey).append("\r\n")
                append("\r\n")
            }
            output.write(responseHeaders.toByteArray(Charsets.US_ASCII))
            output.flush()

            // Wait indefinitely for incoming WebSocket frames while connected
            socket.soTimeout = 0
            readWebSocketFrames(input, output, handshake.queryPin, remoteAddr)
        } catch (_: EOFException) {
            // Client disconnected
        } catch (_: SocketException) {
            // Closed
        } catch (e: Exception) {
            if (running.get()) {
                _state.update { it.copy(lastError = e.message ?: "Client error") }
            }
        } finally {
            clientSockets.remove(socket)
            runCatching { socket.close() }
        }
    }

    private fun readWebSocketFrames(
        input: InputStream,
        output: OutputStream,
        queryPin: String?,
        remoteAddr: String
    ) {
        val messageBuffer = ByteArrayOutputStream()
        var currentOpcode = -1

        while (running.get()) {
            val b0 = input.read()
            if (b0 == -1) break
            val b1 = input.read()
            if (b1 == -1) break

            val fin = (b0 and 0x80) != 0
            val opcode = b0 and 0x0F
            val masked = (b1 and 0x80) != 0
            var payloadLength = (b1 and 0x7F).toLong()

            if (payloadLength == 126L) {
                val len1 = input.read()
                val len2 = input.read()
                if (len1 == -1 || len2 == -1) break
                payloadLength = ((len1 shl 8) or len2).toLong()
            } else if (payloadLength == 127L) {
                var len = 0L
                for (i in 0 until 8) {
                    val b = input.read()
                    if (b == -1) return
                    len = (len shl 8) or b.toLong()
                }
                payloadLength = len
            }

            if (payloadLength < 0 || payloadLength > MAX_FRAME_BYTES) {
                writeFrame(output, OPCODE_CLOSE, ByteArray(0))
                break
            }

            val maskKey = if (masked) {
                ByteArray(4).also { readFully(input, it) }
            } else {
                null
            }

            val payload = ByteArray(payloadLength.toInt())
            readFully(input, payload)
            if (maskKey != null) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
                }
            }

            when (opcode) {
                OPCODE_CLOSE -> {
                    writeFrame(output, OPCODE_CLOSE, ByteArray(0))
                    break
                }
                OPCODE_PING -> {
                    writeFrame(output, OPCODE_PONG, payload)
                }
                OPCODE_PONG -> {
                    // No-op
                }
                OPCODE_TEXT, OPCODE_CONTINUATION -> {
                    if (opcode != OPCODE_CONTINUATION) {
                        messageBuffer.reset()
                        currentOpcode = opcode
                    }
                    messageBuffer.write(payload)
                    if (fin && currentOpcode == OPCODE_TEXT) {
                        val text = messageBuffer.toString(Charsets.UTF_8.name())
                        messageBuffer.reset()
                        currentOpcode = -1
                        val reply = processTextMessage(text, queryPin, remoteAddr)
                        writeFrame(output, OPCODE_TEXT, reply.toByteArray(Charsets.UTF_8))
                    }
                }
                else -> {
                    writeFrame(output, OPCODE_CLOSE, ByteArray(0))
                    break
                }
            }
        }
    }

    internal fun processTextMessage(
        rawMessage: String,
        queryPin: String? = null,
        remoteAddr: String = "local"
    ): String {
        val request = runCatching {
            json.decodeFromString(LanPairingRequest.serializer(), rawMessage)
        }.getOrElse { err ->
            val response = LanPairingResponse(
                success = false,
                status = "lan_error",
                error = "Invalid JSON payload: ${err.message ?: "parse error"}"
            )
            appendLog(
                remoteAddress = remoteAddr,
                type = "invalid",
                uri = "",
                status = response.status,
                success = false,
                detail = response.error
            )
            return json.encodeToString(response)
        }

        val expectedPin = _state.value.pin
        val suppliedPin = request.pin?.trim()?.takeIf { it.isNotEmpty() }
            ?: queryPin?.trim()?.takeIf { it.isNotEmpty() }

        if (expectedPin.isBlank() || !constantTimeEquals(expectedPin, suppliedPin.orEmpty())) {
            val response = LanPairingResponse(
                success = false,
                status = "security_blocked",
                error = "Invalid or missing pairing PIN"
            )
            appendLog(
                remoteAddress = remoteAddr,
                type = request.type,
                uri = request.uri.orEmpty(),
                status = response.status,
                success = false,
                detail = response.error
            )
            return json.encodeToString(response)
        }

        if (request.type == "ping") {
            val response = LanPairingResponse(success = true, status = "launched")
            appendLog(
                remoteAddress = remoteAddr,
                type = "ping",
                uri = "",
                status = "ok",
                success = true
            )
            return json.encodeToString(response)
        }

        if (request.type != "launch_deeplink") {
            val response = LanPairingResponse(
                success = false,
                status = "lan_error",
                error = "Unsupported message type: ${request.type}"
            )
            appendLog(
                remoteAddress = remoteAddr,
                type = request.type,
                uri = request.uri.orEmpty(),
                status = response.status,
                success = false,
                detail = response.error
            )
            return json.encodeToString(response)
        }

        val config = request.intentConfig ?: IntentConfig()
        val uri = request.uri.orEmpty()
        if (uri.isBlank() && config.targetComponent.isNullOrBlank()) {
            val response = LanPairingResponse(
                success = false,
                status = "device_error",
                error = "Missing uri or targetComponent"
            )
            appendLog(
                remoteAddress = remoteAddr,
                type = request.type,
                uri = uri,
                status = response.status,
                success = false,
                detail = response.error
            )
            return json.encodeToString(response)
        }

        val launchResult = onLaunchRequest(uri, config)
        val response = when (launchResult) {
            is LaunchResult.Success -> LanPairingResponse(
                success = true,
                status = "launched",
                resolvedPackage = launchResult.resolvedPackage,
                resolvedComponent = launchResult.resolvedActivity
            )
            is LaunchResult.NoMatchingHandler -> LanPairingResponse(
                success = false,
                status = "no_matching_handler",
                error = "No matching handler for ${launchResult.uri}"
            )
            is LaunchResult.SecurityBlocked -> LanPairingResponse(
                success = false,
                status = "security_blocked",
                error = launchResult.message
            )
            is LaunchResult.InvalidInput -> LanPairingResponse(
                success = false,
                status = "device_error",
                error = launchResult.reason
            )
        }

        appendLog(
            remoteAddress = remoteAddr,
            type = request.type,
            uri = uri,
            status = response.status,
            success = response.success,
            detail = response.resolvedComponent ?: response.resolvedPackage ?: response.error
        )
        return json.encodeToString(response)
    }

    private fun appendLog(
        remoteAddress: String,
        type: String,
        uri: String,
        status: String,
        success: Boolean,
        detail: String? = null
    ) {
        val entry = LanDispatchLogEntry(
            id = logIdGen.getAndIncrement(),
            timestampMillis = clock(),
            remoteAddress = remoteAddress,
            type = type,
            uri = uri,
            status = status,
            success = success,
            detail = detail
        )
        _state.update { current ->
            current.copy(dispatchLog = (listOf(entry) + current.dispatchLog).take(MAX_LOG_ENTRIES))
        }
    }

    private data class HttpUpgradeRequest(
        val path: String,
        val queryPin: String?,
        val headers: Map<String, String>
    )

    private fun readHttpUpgradeRequest(input: InputStream): HttpUpgradeRequest? {
        val requestLine = readAsciiLine(input) ?: return null
        val parts = requestLine.split(" ")
        val target = parts.getOrNull(1) ?: "/"
        val queryIndex = target.indexOf('?')
        val path = if (queryIndex >= 0) target.substring(0, queryIndex) else target
        val query = if (queryIndex >= 0) target.substring(queryIndex + 1) else ""
        val queryPin = extractQueryParam(query, "pin")

        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readAsciiLine(input) ?: break
            if (line.isEmpty()) break
            val colonIdx = line.indexOf(':')
            if (colonIdx > 0) {
                val key = line.substring(0, colonIdx).trim().lowercase()
                val value = line.substring(colonIdx + 1).trim()
                headers[key] = value
            }
        }
        return HttpUpgradeRequest(path = path, queryPin = queryPin, headers = headers)
    }

    private fun readAsciiLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val ch = input.read()
            if (ch == -1) return if (sb.isEmpty()) null else sb.toString()
            if (ch == '\n'.code) break
            if (ch != '\r'.code) {
                sb.append(ch.toChar())
            }
            if (sb.length > 8192) break
        }
        return sb.toString()
    }

    private fun readFully(input: InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read == -1) throw EOFException("Unexpected end of stream")
            offset += read
        }
    }

    private fun writeFrame(output: OutputStream, opcode: Int, payload: ByteArray) {
        synchronized(output) {
            output.write(0x80 or (opcode and 0x0F))
            when {
                payload.size <= 125 -> {
                    output.write(payload.size)
                }
                payload.size <= 65_535 -> {
                    output.write(126)
                    output.write((payload.size ushr 8) and 0xFF)
                    output.write(payload.size and 0xFF)
                }
                else -> {
                    output.write(127)
                    val len = payload.size.toLong()
                    for (shift in 56 downTo 0 step 8) {
                        output.write(((len ushr shift) and 0xFF).toInt())
                    }
                }
            }
            if (payload.isNotEmpty()) {
                output.write(payload)
            }
            output.flush()
        }
    }

    companion object {
        const val DEFAULT_PORT = 8765
        private const val MAX_FRAME_BYTES = 1_048_576L
        private const val MAX_LOG_ENTRIES = 50
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

        private const val OPCODE_CONTINUATION = 0x0
        private const val OPCODE_TEXT = 0x1
        private const val OPCODE_CLOSE = 0x8
        private const val OPCODE_PING = 0x9
        private const val OPCODE_PONG = 0xA

        private val secureRandom = SecureRandom()

        fun computeWebSocketAccept(secWebSocketKey: String): String {
            val sha1 = MessageDigest.getInstance("SHA-1")
            val digest = sha1.digest((secWebSocketKey.trim() + WS_GUID).toByteArray(Charsets.US_ASCII))
            return Base64.getEncoder().encodeToString(digest)
        }

        fun generateSixDigitPin(): String =
            secureRandom.nextInt(1_000_000).toString().padStart(6, '0')

        fun extractQueryParam(query: String, key: String): String? {
            if (query.isBlank()) return null
            for (pair in query.split('&')) {
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val k = URLDecoder.decode(pair.substring(0, eq), "UTF-8")
                if (k == key) {
                    return URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
                }
            }
            return null
        }

        fun resolveLocalIpv4Address(): String {
            return runCatching {
                val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
                val candidates = mutableListOf<Inet4Address>()
                for (ni in interfaces) {
                    if (!ni.isUp || ni.isLoopback) continue
                    for (addr in Collections.list(ni.inetAddresses)) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            candidates += addr
                        }
                    }
                }
                candidates.firstOrNull { it.isSiteLocalAddress }?.hostAddress
                    ?: candidates.firstOrNull()?.hostAddress
                    ?: "127.0.0.1"
            }.getOrDefault("127.0.0.1")
        }

        private fun constantTimeEquals(a: String, b: String): Boolean {
            if (a.length != b.length) return false
            var diff = 0
            for (i in a.indices) {
                diff = diff or (a[i].code xor b[i].code)
            }
            return diff == 0
        }
    }
}
