package com.simdea.deeplinktester.network

import com.simdea.deeplinktester.core.network.HttpInspectorClient
import com.simdea.deeplinktester.core.network.HttpResponseSnapshot
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.headers
import io.ktor.client.request.request
import io.ktor.client.request.url
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import io.ktor.util.toMap
import kotlinx.coroutines.CancellationException
import java.io.Closeable
import java.util.concurrent.TimeUnit

/**
 * Ktor Client (`OkHttp` engine) implementation of [HttpInspectorClient] for Android.
 * Uses separate underlying clients for manual redirect inspection (`followRedirects = false`)
 * and automatic redirect following (`followRedirects = true`).
 */
class KtorHttpInspectorClient(
    private val manualRedirectClient: HttpClient = buildClient(followRedirects = false),
    private val autoRedirectClient: HttpClient = buildClient(followRedirects = true),
    private val ownsClients: Boolean = true
) : HttpInspectorClient, Closeable {

    override suspend fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        followRedirects: Boolean,
        timeoutMs: Long
    ): HttpResponseSnapshot {
        val client = if (followRedirects) autoRedirectClient else manualRedirectClient
        val startNanos = System.nanoTime()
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
            val latencyMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)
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
            val latencyMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)
            HttpResponseSnapshot(
                url = url,
                statusCode = 0,
                latencyMs = latencyMs,
                error = t.message ?: t::class.simpleName ?: "HTTP request failed"
            )
        }
    }

    override fun close() {
        if (ownsClients) {
            manualRedirectClient.close()
            autoRedirectClient.close()
        }
    }

    companion object {
        fun buildClient(followRedirects: Boolean): HttpClient = HttpClient(OkHttp) {
            this.followRedirects = followRedirects
            expectSuccess = false
            install(HttpTimeout) {
                requestTimeoutMillis = 10_000L
                connectTimeoutMillis = 10_000L
                socketTimeoutMillis = 10_000L
            }
            engine {
                config {
                    followRedirects(followRedirects)
                    followSslRedirects(followRedirects)
                }
            }
        }
    }
}
