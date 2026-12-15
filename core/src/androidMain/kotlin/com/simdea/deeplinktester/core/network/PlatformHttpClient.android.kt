package com.simdea.deeplinktester.core.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout

internal actual fun createPlatformHttpClient(followRedirects: Boolean): HttpClient = HttpClient(OkHttp) {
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
