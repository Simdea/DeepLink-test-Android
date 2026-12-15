package com.simdea.deeplinktester.core.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MultiplatformUriTest {

    @Test
    fun `parses scheme authority path query and fragment`() {
        val uri = MultiplatformUri.parse("https://user@shop.example.com:8443/deals/summer?utm_source=web#top")
        assertNotNull(uri)
        assertEquals("https", uri.scheme)
        assertEquals("user@shop.example.com:8443", uri.rawAuthority)
        assertEquals("shop.example.com", uri.host)
        assertEquals(8443, uri.port)
        assertEquals("/deals/summer", uri.rawPath)
        assertEquals("utm_source=web", uri.rawQuery)
        assertEquals("top", uri.rawFragment)
    }

    @Test
    fun `rejects blank and whitespace strings`() {
        assertNull(MultiplatformUri.parse(""))
        assertNull(MultiplatformUri.parse("https://example.com/bad path"))
    }

    @Test
    fun `resolves relative paths dot segments and protocol-relative refs`() {
        val base = "https://example.com/v1/items/42?old=1#sec"
        assertEquals("https://example.com/login", MultiplatformUri.resolve(base, "/login"))
        assertEquals("https://example.com/v1/checkout?step=2", MultiplatformUri.resolve(base, "../checkout?step=2"))
        assertEquals("https://cdn.example.com/app", MultiplatformUri.resolve(base, "//cdn.example.com/app"))
        assertEquals("myapp://open?id=42", MultiplatformUri.resolve(base, "myapp://open?id=42"))
        assertEquals("https://example.com/v1/items/42?new=2", MultiplatformUri.resolve(base, "?new=2"))
    }

    @Test
    fun `percent encodes utf8 strings`() {
        assertEquals("hello+world%2F%3Fa%3D1", MultiplatformUri.percentEncode("hello world/?a=1"))
    }
}
