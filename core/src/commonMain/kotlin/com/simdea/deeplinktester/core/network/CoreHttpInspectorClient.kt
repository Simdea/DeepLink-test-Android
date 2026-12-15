package com.simdea.deeplinktester.core.network

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.headers
import io.ktor.client.request.request
import io.ktor.client.request.url
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import io.ktor.util.toMap
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.Clock

internal expect fun createPlatformHttpClient(followRedirects: Boolean): HttpClient

/**
 * Multiplatform Ktor [HttpInspectorClient] backed by OkHttp (Android/JVM) and Darwin (iOS).
 */
class CoreHttpInspectorClient(
    private val manualRedirectClient: HttpClient = createPlatformHttpClient(followRedirects = false),
    private val autoRedirectClient: HttpClient = createPlatformHttpClient(followRedirects = true),
    private val ownsClients: Boolean = true
) : HttpInspectorClient {

    override suspend fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        followRedirects: Boolean,
        timeoutMs: Long
    ): HttpResponseSnapshot {
        val client = if (followRedirects) autoRedirectClient else manualRedirectClient
        val startMs = Clock.System.now().toEpochMilliseconds()
        return try {
            val response = client.request {
                this.method = HttpMethod.parse(method.uppercase())
                url(url)
                headers {
                    headers.forEach { (key, value) -> append(key, value) }
                }
                timeout {
                    requestTimeoutMillis = timeoutMs
                    connectTimeoutMillis = timeoutMs
                    socketTimeoutMillis = timeoutMs
                }
            }
            val bodyText = response.bodyAsText()
            val latencyMs = (Clock.System.now().toEpochMilliseconds() - startMs).coerceAtLeast(0L)
            HttpResponseSnapshot(
                url = response.call.request.url.toString(),
                statusCode = response.status.value,
                headers = response.headers.toMap(),
                body = bodyText,
                latencyMs = latencyMs
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val latencyMs = (Clock.System.now().toEpochMilliseconds() - startMs).coerceAtLeast(0L)
            HttpResponseSnapshot(
                url = url,
                statusCode = 0,
                latencyMs = latencyMs,
                error = t.message ?: t::class.simpleName ?: "HTTP request failed"
            )
        }
    }

    fun close() {
        if (ownsClients) {
            manualRedirectClient.close()
            autoRedirectClient.close()
        }
    }
}

internal fun HttpClient.applyDefaultTimeouts() = Unit
