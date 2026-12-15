package com.simdea.deeplinktester.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntentConfigTest {

    @Test
    fun `default config reports isDefault true`() {
        val config = IntentConfig()
        assertTrue(config.isDefault())
        assertEquals(IntentConfig.DEFAULT_ACTION, config.action)
        assertEquals(listOf(IntentFlag.FLAG_ACTIVITY_NEW_TASK), config.flags)
    }

    @Test
    fun `json round-trip preserves all fields`() {
        val config = IntentConfig(
            action = IntentConfig.ACTION_SEND,
            categories = listOf("android.intent.category.DEFAULT"),
            flags = listOf(IntentFlag.FLAG_ACTIVITY_NEW_TASK, IntentFlag.FLAG_ACTIVITY_CLEAR_TOP),
            targetPackage = "com.example.app",
            targetComponent = "com.example.app/.ShareActivity",
            mimeType = "text/plain",
            extras = listOf(
                IntentExtra("key1", ExtraType.STRING, "val1"),
                IntentExtra("key2", ExtraType.INT, "7")
            )
        )
        assertFalse(config.isDefault())

        val json = config.toJson()
        val decoded = IntentConfig.fromJson(json)
        assertEquals(config, decoded)
    }

    @Test
    fun `fromJsonOrNull handles null blank and invalid json safely`() {
        assertNull(IntentConfig.fromJsonOrNull(null))
        assertNull(IntentConfig.fromJsonOrNull("   "))
        assertNull(IntentConfig.fromJsonOrNull("{not valid json"))
    }

    @Test
    fun `IntentFlag mask round-trips multiple flags`() {
        val flags = listOf(
            IntentFlag.FLAG_ACTIVITY_NEW_TASK,
            IntentFlag.FLAG_ACTIVITY_CLEAR_TOP,
            IntentFlag.FLAG_ACTIVITY_SINGLE_TOP
        )
        val mask = IntentFlag.toMask(flags)
        assertEquals(0x10000000 or 0x04000000 or 0x20000000, mask)
        assertEquals(flags.toSet(), IntentFlag.fromMask(mask).toSet())
    }
}
