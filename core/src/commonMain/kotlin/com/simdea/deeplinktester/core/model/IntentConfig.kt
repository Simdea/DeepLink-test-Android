package com.simdea.deeplinktester.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Typed Intent extra kinds matching `adb shell am start` flags (`--es`, `--ei`, etc.).
 */
@Serializable
enum class ExtraType(val adbFlag: String, val displayLabel: String) {
    STRING("--es", "String"),
    INT("--ei", "Int"),
    LONG("--el", "Long"),
    BOOLEAN("--ez", "Boolean"),
    FLOAT("--ef", "Float"),
    URI("--eu", "URI")
}

/**
 * A single typed extra attached to an Android [IntentConfig].
 */
@Serializable
data class IntentExtra(
    val key: String,
    val type: ExtraType = ExtraType.STRING,
    val value: String = ""
)

/**
 * Common Android Intent flags with their exact framework bitmasks.
 */
@Serializable
enum class IntentFlag(val bitValue: Int, val label: String) {
    FLAG_ACTIVITY_NEW_TASK(0x10000000, "NEW_TASK"),
    FLAG_ACTIVITY_SINGLE_TOP(0x20000000, "SINGLE_TOP"),
    FLAG_ACTIVITY_CLEAR_TOP(0x04000000, "CLEAR_TOP"),
    FLAG_ACTIVITY_NO_HISTORY(0x40000000, "NO_HISTORY"),
    FLAG_ACTIVITY_CLEAR_TASK(0x00008000, "CLEAR_TASK"),
    FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS(0x00800000, "EXCLUDE_FROM_RECENTS"),
    FLAG_ACTIVITY_REORDER_TO_FRONT(0x00020000, "REORDER_TO_FRONT"),
    FLAG_ACTIVITY_BROUGHT_TO_FRONT(0x00400000, "BROUGHT_TO_FRONT"),
    FLAG_GRANT_READ_URI_PERMISSION(0x00000001, "GRANT_READ_URI"),
    FLAG_GRANT_WRITE_URI_PERMISSION(0x00000002, "GRANT_WRITE_URI");

    companion object {
        fun toMask(flags: Collection<IntentFlag>): Int {
            var mask = 0
            for (flag in flags) {
                mask = mask or flag.bitValue
            }
            return mask
        }

        fun fromMask(mask: Int): List<IntentFlag> =
            entries.filter { (mask and it.bitValue) == it.bitValue }

        fun fromNameOrNull(raw: String): IntentFlag? {
            val normalized = raw.trim().uppercase()
            return entries.firstOrNull {
                it.name == normalized || it.label == normalized
            }
        }
    }
}

/**
 * Pure-Kotlin representation of an Android Intent configuration.
 */
@Serializable
data class IntentConfig(
    val action: String = DEFAULT_ACTION,
    val categories: List<String> = emptyList(),
    val flags: List<IntentFlag> = listOf(IntentFlag.FLAG_ACTIVITY_NEW_TASK),
    val targetPackage: String? = null,
    val targetComponent: String? = null,
    val mimeType: String? = null,
    val extras: List<IntentExtra> = emptyList()
) {
    fun isDefault(): Boolean = this == DEFAULT

    fun toJson(): String = codecJson.encodeToString(serializer(), this)

    companion object {
        const val DEFAULT_ACTION = "android.intent.action.VIEW"
        const val ACTION_SEND = "android.intent.action.SEND"

        val DEFAULT = IntentConfig()

        private val codecJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun fromJson(raw: String): IntentConfig =
            codecJson.decodeFromString(serializer(), raw)

        fun fromJsonOrNull(raw: String?): IntentConfig? {
            if (raw.isNullOrBlank()) return null
            return runCatching { fromJson(raw) }.getOrNull()
        }
    }
}
