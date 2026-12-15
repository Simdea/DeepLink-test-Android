package com.simdea.deeplinktester.core.network

import kotlinx.serialization.Serializable

/**
 * Immutable snapshot of an HTTP response returned by [HttpInspectorClient].
 */
@Serializable
data class HttpResponseSnapshot(
    val url: String,
    val statusCode: Int,
    val headers: Map<String, List<String>> = emptyMap(),
    val body: String = "",
    val latencyMs: Long = 0L,
    val error: String? = null
) {
    fun firstHeaderIgnoreCase(name: String): String? =
        headers.entries
            .firstOrNull { it.key.equals(name, ignoreCase = true) }
            ?.value
            ?.firstOrNull()

    val contentType: String?
        get() = firstHeaderIgnoreCase("Content-Type")

    val location: String?
        get() = firstHeaderIgnoreCase("Location")

    val isNetworkError: Boolean
        get() = statusCode <= 0 || error != null
}

/**
 * Engine-agnostic HTTP client contract used by `:core` diagnostic tracers and validators.
 * Platform modules provide concrete implementations (e.g. Ktor OkHttp on Android).
 */
interface HttpInspectorClient {
    suspend fun request(
        method: String = "GET",
        url: String,
        headers: Map<String, String> = emptyMap(),
        followRedirects: Boolean = false,
        timeoutMs: Long = 10_000L
    ): HttpResponseSnapshot
}
