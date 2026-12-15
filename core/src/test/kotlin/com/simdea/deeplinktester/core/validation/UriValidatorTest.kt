package com.simdea.deeplinktester.core.validation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UriValidatorTest {

    @Test
    fun `validates standard https uri with port query and fragment`() {
        val result = UriValidator.validate("https://example.com:8443/products/42?ref=ad&tab=info#reviews")
        assertTrue(result is UriValidationResult.Valid)
        val valid = result as UriValidationResult.Valid
        assertEquals("https", valid.scheme)
        assertEquals("example.com", valid.host)
        assertEquals(8443, valid.port)
        assertEquals("/products/42", valid.path)
        assertEquals("ref=ad&tab=info", valid.query)
        assertEquals("reviews", valid.fragment)
    }

    @Test
    fun `validates custom deeplink scheme and host`() {
        val result = UriValidator.validate("myapp+dev://checkout/cart?item=123")
        assertTrue(result is UriValidationResult.Valid)
        val valid = result as UriValidationResult.Valid
        assertEquals("myapp+dev", valid.scheme)
        assertEquals("checkout", valid.host)
        assertEquals("/cart", valid.path)
        assertEquals("item=123", valid.query)
    }

    @Test
    fun `validates opaque scheme without double slash`() {
        val result = UriValidator.validate("mailto:support@simdea.com")
        assertTrue(result is UriValidationResult.Valid)
        val valid = result as UriValidationResult.Valid
        assertEquals("mailto", valid.scheme)
        assertNull(valid.host)
        assertEquals("support@simdea.com", valid.path)
    }

    @Test
    fun `validates ipv6 host and port`() {
        val result = UriValidator.validate("http://[::1]:8080/health")
        assertTrue(result is UriValidationResult.Valid)
        val valid = result as UriValidationResult.Valid
        assertEquals("[::1]", valid.host)
        assertEquals(8080, valid.port)
    }

    @Test
    fun `rejects blank, missing scheme, bad scheme, whitespace, and bad port`() {
        assertFalse(UriValidator.isValid(""))
        assertFalse(UriValidator.isValid("   "))
        assertFalse(UriValidator.isValid("example.com/path"))
        assertFalse(UriValidator.isValid("://example.com"))
        assertFalse(UriValidator.isValid("123app://open"))
        assertFalse(UriValidator.isValid("https://"))
        assertFalse(UriValidator.isValid("https:///path"))
        assertFalse(UriValidator.isValid("https://example.com/has space"))
        assertFalse(UriValidator.isValid("https://example.com:70000/bad"))
        assertFalse(UriValidator.isValid("https://example.com:abc/bad"))
    }

    @Test
    fun `handles template braces based on allowTemplates flag`() {
        val templateUri = "https://{{host}}/cart?token={{auth_token}}"
        assertFalse(UriValidator.isValid(templateUri, allowTemplates = false))
        assertTrue(UriValidator.isValid(templateUri, allowTemplates = true))
        assertFalse(UriValidator.isValid("https://{{unclosed/cart", allowTemplates = true))
    }

    @Test
    fun `extractHostOrFallback returns host or fallback`() {
        assertEquals("shop.example.com", UriValidator.extractHostOrFallback("https://shop.example.com/deals"))
        assertEquals("Untitled", UriValidator.extractHostOrFallback("mailto:user@example.com"))
        assertEquals("Untitled", UriValidator.extractHostOrFallback("invalid uri"))
    }
}
