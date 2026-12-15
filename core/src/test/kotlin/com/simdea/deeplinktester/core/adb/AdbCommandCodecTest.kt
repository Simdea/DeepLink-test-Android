package com.simdea.deeplinktester.core.adb

import com.simdea.deeplinktester.core.model.ExtraType
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.core.model.IntentExtra
import com.simdea.deeplinktester.core.model.IntentFlag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbCommandCodecTest {

    @Test
    fun `round-trip preserves complex URI with query params spaces and quotes`() {
        val uri = "https://shop.example.com/search?q=blue shoes&tag='vip'&quote=\"hello\"&next=a&b=2"
        val config = IntentConfig(
            action = "android.intent.action.VIEW",
            categories = listOf("android.intent.category.BROWSABLE", "android.intent.category.DEFAULT"),
            flags = listOf(IntentFlag.FLAG_ACTIVITY_NEW_TASK, IntentFlag.FLAG_ACTIVITY_CLEAR_TOP)
        )

        val cmd = AdbCommandCodec.toAdbCommand(uri, config)
        val parsed = AdbCommandCodec.fromAdbCommand(cmd).getOrThrow()

        assertEquals(uri, parsed.uri)
        assertEquals(config, parsed.config)
    }

    @Test
    fun `round-trip preserves all extra types`() {
        val uri = "myapp://checkout/summary?step=2"
        val extras = listOf(
            IntentExtra("source", ExtraType.STRING, "push notification"),
            IntentExtra("empty_str", ExtraType.STRING, ""),
            IntentExtra("count", ExtraType.INT, "42"),
            IntentExtra("timestamp", ExtraType.LONG, "1700000000123"),
            IntentExtra("is_vip", ExtraType.BOOLEAN, "true"),
            IntentExtra("discount", ExtraType.FLOAT, "0.25"),
            IntentExtra("fallback_uri", ExtraType.URI, "https://example.com/fallback?x=1&y=2")
        )
        val config = IntentConfig(
            action = "android.intent.action.VIEW",
            flags = listOf(IntentFlag.FLAG_ACTIVITY_NEW_TASK, IntentFlag.FLAG_ACTIVITY_SINGLE_TOP),
            extras = extras
        )

        val cmd = AdbCommandCodec.toAdbCommand(uri, config)
        assertTrue(cmd.contains("--es"))
        assertTrue(cmd.contains("--ei"))
        assertTrue(cmd.contains("--el"))
        assertTrue(cmd.contains("--ez"))
        assertTrue(cmd.contains("--ef"))
        assertTrue(cmd.contains("--eu"))

        val parsed = AdbCommandCodec.fromAdbCommand(cmd).getOrThrow()
        assertEquals(uri, parsed.uri)
        assertEquals(config, parsed.config)
    }

    @Test
    fun `round-trip preserves explicit component package and mime type`() {
        val uri = "myapp://share/item"
        val config = IntentConfig(
            action = "android.intent.action.SEND",
            categories = listOf("android.intent.category.DEFAULT"),
            flags = listOf(IntentFlag.FLAG_ACTIVITY_NEW_TASK, IntentFlag.FLAG_ACTIVITY_NO_HISTORY),
            targetPackage = "com.example.dev",
            targetComponent = "com.example.dev/.DeepLinkActivity",
            mimeType = "text/plain",
            extras = listOf(IntentExtra("android.intent.extra.TEXT", ExtraType.STRING, "Hello & welcome"))
        )

        val cmd = AdbCommandCodec.toAdbCommand(uri, config)
        assertTrue(cmd.contains("-n com.example.dev/.DeepLinkActivity"))
        assertTrue(cmd.contains("-p com.example.dev"))
        assertTrue(cmd.contains("-t text/plain"))

        val parsed = AdbCommandCodec.fromAdbCommand(cmd).getOrThrow()
        assertEquals(uri, parsed.uri)
        assertEquals(config, parsed.config)
    }

    @Test
    fun `fromAdbCommand parses double-quoted arguments grant flags user flag and serial`() {
        val cmd = """
            adb -s emulator-5554 shell am start --user 0 -a "android.intent.action.VIEW" -d "https://example.com/a?x=1&y=2" -p com.pkg --grant-read-uri-permission -e origin email
        """.trimIndent()

        val parsed = AdbCommandCodec.fromAdbCommand(cmd).getOrThrow()
        assertEquals("emulator-5554", parsed.serial)
        assertEquals("https://example.com/a?x=1&y=2", parsed.uri)
        assertEquals("android.intent.action.VIEW", parsed.config.action)
        assertEquals("com.pkg", parsed.config.targetPackage)
        assertEquals(listOf(IntentFlag.FLAG_GRANT_READ_URI_PERMISSION), parsed.config.flags)
        assertEquals(listOf(IntentExtra("origin", ExtraType.STRING, "email")), parsed.config.extras)
    }

    @Test
    fun `fromAdbCommand parses single-string quoted adb shell payload and bare am start`() {
        val singlePayload = "adb shell 'am start -a android.intent.action.VIEW -d https://example.com/home'"
        val parsed1 = AdbCommandCodec.fromAdbCommand(singlePayload).getOrThrow()
        assertEquals("https://example.com/home", parsed1.uri)
        assertNull(parsed1.serial)

        val bareAm = "am start -n com.example/.MainActivity"
        val parsed2 = AdbCommandCodec.fromAdbCommand(bareAm).getOrThrow()
        assertEquals("", parsed2.uri)
        assertEquals("com.example/.MainActivity", parsed2.config.targetComponent)
    }

    @Test
    fun `fromAdbCommand returns failure gracefully on malformed inputs`() {
        val malformedCommands = listOf(
            "",
            "   ",
            "hello world",
            "adb shell",
            "adb shell am stop com.example",
            "adb shell am start -d 'https://unterminated",
            "adb shell am start -d https://example.com\\",
            "adb shell am start -d",
            "adb shell am start -d https://example.com --ei count",
            "adb shell am start -d https://example.com -f not_a_number",
            "adb shell am start -a android.intent.action.VIEW",
            "adb shell am start --unknown-flag foo -d https://example.com"
        )

        for (bad in malformedCommands) {
            val result = AdbCommandCodec.fromAdbCommand(bad)
            assertFalse("Expected failure for: $bad", result.isSuccess)
            assertTrue("Expected failure for: $bad", result.isFailure)
        }
    }
}
