package com.simdea.deeplinktester.monitors

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkMonitorRepositoryTest {

    @Test
    fun `normalizeDomain extracts lowercase host from URL or bare domain`() {
        assertEquals("example.com", LinkMonitorRepository.normalizeDomain("https://Example.COM/path?a=1"))
        assertEquals("app.sub.domain.io", LinkMonitorRepository.normalizeDomain("  http://app.sub.domain.io/cart "))
        assertEquals("deeplink.dev", LinkMonitorRepository.normalizeDomain("deeplink.dev"))
        assertEquals("", LinkMonitorRepository.normalizeDomain("   "))
    }
}
