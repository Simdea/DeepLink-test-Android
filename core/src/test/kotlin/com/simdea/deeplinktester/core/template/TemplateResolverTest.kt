package com.simdea.deeplinktester.core.template

import com.simdea.deeplinktester.core.model.EnvironmentVariableSpec
import com.simdea.deeplinktester.core.model.IntentConfigSpec
import com.simdea.deeplinktester.core.model.IntentExtraSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TemplateResolverTest {

    @Test
    fun `resolves multiple variables with trimmed keys and special key characters`() {
        val vars = mapOf(
            "api.host" to EnvironmentVariableValue("staging.example.com"),
            "user_id-1" to EnvironmentVariableValue("42"),
            "flavor" to EnvironmentVariableValue("staging")
        )

        val result = TemplateResolver.resolve(
            template = "https://{{ api.host }}/users/{{user_id-1}}?env={{flavor}}",
            variables = vars
        )

        assertEquals("https://staging.example.com/users/42?env=staging", result.resolved)
        assertEquals(setOf("api.host", "user_id-1", "flavor"), result.usedKeys)
        assertTrue(result.missingKeys.isEmpty())
        assertFalse(result.containsSecrets)
    }

    @Test
    fun `preserves missing placeholders and reports missingKeys`() {
        val vars = mapOf(
            "host" to EnvironmentVariableValue("dev.example.com")
        )

        val result = TemplateResolver.resolve(
            template = "https://{{host}}/orders/{{orderId}}?token={{auth_token}}",
            variables = vars
        )

        assertEquals("https://dev.example.com/orders/{{orderId}}?token={{auth_token}}", result.resolved)
        assertEquals(setOf("host"), result.usedKeys)
        assertEquals(setOf("orderId", "auth_token"), result.missingKeys)
        assertFalse(result.containsSecrets)
    }

    @Test
    fun `resolves built-in timestamp and uuid tokens`() {
        val result = TemplateResolver.resolve(
            template = "myapp://trace?ts={{\$timestamp}}&req={{\$uuid}}",
            variables = emptyMap(),
            nowMillis = { 1_700_000_123_999L },
            uuidProvider = { "11111111-2222-3333-4444-555555555555" }
        )

        assertEquals(
            "myapp://trace?ts=1700000123&req=11111111-2222-3333-4444-555555555555",
            result.resolved
        )
        assertEquals(setOf("\$timestamp", "\$uuid"), result.usedKeys)
        assertTrue(result.missingKeys.isEmpty())
    }

    @Test
    fun `handles secret variables and optional masking during resolution`() {
        val vars = mapOf(
            "host" to EnvironmentVariableValue("api.example.com", isSecret = false),
            "token" to EnvironmentVariableValue("sk_live_999", isSecret = true)
        )

        val unmasked = TemplateResolver.resolve(
            template = "https://{{host}}/auth?token={{token}}",
            variables = vars,
            maskSecrets = false
        )
        assertEquals("https://api.example.com/auth?token=sk_live_999", unmasked.resolved)
        assertTrue(unmasked.containsSecrets)

        val masked = TemplateResolver.resolve(
            template = "https://{{host}}/auth?token={{token}}",
            variables = vars,
            maskSecrets = true
        )
        assertEquals("https://api.example.com/auth?token=***", masked.resolved)
        assertTrue(masked.containsSecrets)
    }

    @Test
    fun `handles regex meta characters in replacement values safely`() {
        val vars = mapOf(
            "payload" to EnvironmentVariableValue("""$1\group$0""")
        )

        val result = TemplateResolver.resolve(
            template = "myapp://echo?data={{payload}}",
            variables = vars
        )

        assertEquals("""myapp://echo?data=$1\group$0""", result.resolved)
    }

    @Test
    fun `leaves invalid placeholder syntax untouched`() {
        val result = TemplateResolver.resolve(
            template = "myapp://open?bad={{two words}}&empty={{}}",
            variables = emptyMap()
        )

        assertEquals("myapp://open?bad={{two words}}&empty={{}}", result.resolved)
        assertTrue(result.usedKeys.isEmpty())
        assertTrue(result.missingKeys.isEmpty())
    }

    @Test
    fun `resolveDeeplink resolves uri, targetPackage, action, category, and intent extras`() {
        val vars = mapOf(
            "host" to EnvironmentVariableValue("staging.shop.com"),
            "flavor" to EnvironmentVariableValue("staging"),
            "api_key" to EnvironmentVariableValue("secret-key-123", isSecret = true),
            "env_action" to EnvironmentVariableValue("android.intent.action.VIEW"),
            "cat" to EnvironmentVariableValue("android.intent.category.BROWSABLE")
        )
        val config = IntentConfigSpec(
            action = "{{env_action}}",
            targetPackage = "com.shop.{{flavor}}",
            category = "{{cat}}",
            flags = listOf("FLAG_ACTIVITY_NEW_TASK"),
            extras = listOf(
                IntentExtraSpec(key = "apiKey", type = "string", value = "{{api_key}}"),
                IntentExtraSpec(key = "missing", type = "string", value = "{{undefined_extra}}")
            )
        )

        val resolved = TemplateResolver.resolveDeeplink(
            uri = "https://{{host}}/cart",
            intentConfig = config,
            variables = vars
        )

        assertEquals("https://staging.shop.com/cart", resolved.uri.resolved)
        assertEquals("com.shop.staging", resolved.intentConfig?.targetPackage)
        assertEquals("android.intent.action.VIEW", resolved.intentConfig?.action)
        assertEquals("android.intent.category.BROWSABLE", resolved.intentConfig?.category)
        assertEquals("secret-key-123", resolved.intentConfig?.extras?.get(0)?.value)
        assertEquals("{{undefined_extra}}", resolved.intentConfig?.extras?.get(1)?.value)
        assertTrue(resolved.containsSecrets)
        assertEquals(setOf("host", "env_action", "flavor", "cat", "api_key"), resolved.usedKeys)
        assertEquals(setOf("undefined_extra"), resolved.missingKeys)
    }

    @Test
    fun `redactSecrets replaces secret values longest-first and ignores non-secrets or blanks`() {
        val vars = mapOf(
            "short_secret" to EnvironmentVariableValue("abc", isSecret = true),
            "long_secret" to EnvironmentVariableValue("abcdef123", isSecret = true),
            "empty_secret" to EnvironmentVariableValue("", isSecret = true),
            "public_host" to EnvironmentVariableValue("staging.example.com", isSecret = false)
        )

        val raw = "curl https://staging.example.com?a=abcdef123&b=abc"
        val redacted = TemplateResolver.redactSecrets(raw, vars)

        assertEquals("curl https://staging.example.com?a=***&b=***", redacted)
    }

    @Test
    fun `toVariableMap merges spec list with overrides preserving secret flag`() {
        val map = TemplateResolver.toVariableMap(
            variables = listOf(
                EnvironmentVariableSpec(key = "host", value = "dev.example.com", isSecret = false),
                EnvironmentVariableSpec(key = "token", value = "old", isSecret = true)
            ),
            overrides = mapOf("token" to "new-secret", "extra" to "42")
        )

        assertEquals("dev.example.com", map["host"]?.value)
        assertFalse(map["host"]!!.isSecret)
        assertEquals("new-secret", map["token"]?.value)
        assertTrue(map["token"]!!.isSecret)
        assertEquals("42", map["extra"]?.value)
        assertFalse(map["extra"]!!.isSecret)
    }

    @Test
    fun `hasTokens and extractKeys identify valid placeholders`() {
        assertTrue(TemplateResolver.hasTokens("https://{{host}}/path?t={{\$timestamp}}"))
        assertFalse(TemplateResolver.hasTokens("https://example.com/path"))
        assertEquals(
            setOf("host", "\$timestamp", "id"),
            TemplateResolver.extractKeys("https://{{ host }}/items/{{id}}?t={{\$timestamp}}&x={{id}}")
        )
    }
}
