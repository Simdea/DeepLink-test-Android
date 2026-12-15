package com.simdea.deeplinktester.core.adb

import com.simdea.deeplinktester.core.model.ExtraType
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.core.model.IntentExtra
import com.simdea.deeplinktester.core.model.IntentFlag

data class ParsedAdbCommand(
    val uri: String,
    val config: IntentConfig,
    val serial: String? = null
)

/**
 * Pure-Kotlin bidirectional codec between `(uri, IntentConfig)` and `adb shell am start ...` commands.
 */
object AdbCommandCodec {

    private val SAFE_UNQUOTED_REGEX = Regex("""^[a-zA-Z0-9_./:@%+,-]+$""")

    private val EXTRA_FLAG_MAP: Map<String, ExtraType> = mapOf(
        "--es" to ExtraType.STRING,
        "-e" to ExtraType.STRING,
        "--ei" to ExtraType.INT,
        "--el" to ExtraType.LONG,
        "--ez" to ExtraType.BOOLEAN,
        "--ef" to ExtraType.FLOAT,
        "--eu" to ExtraType.URI
    )

    private val KNOWN_INTENT_FLAGS = setOf(
        "-a", "-d", "-t", "-c", "-p", "-n", "-f",
        "--es", "-e", "--ei", "--el", "--ez", "--ef", "--eu",
        "--grant-read-uri-permission", "--grant-write-uri-permission"
    )

    fun shellQuote(value: String): String {
        if (value.isNotEmpty() && SAFE_UNQUOTED_REGEX.matches(value)) {
            return value
        }
        return "'${value.replace("'", "'\\''")}'"
    }

    fun toAdbCommand(
        uri: String,
        config: IntentConfig = IntentConfig(),
        serial: String? = null
    ): String {
        val tokens = mutableListOf("adb")
        val cleanSerial = serial?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanSerial != null) {
            tokens += "-s"
            tokens += shellQuote(cleanSerial)
        }
        tokens += "shell"
        tokens += "am"
        tokens += "start"

        val action = config.action.trim()
        if (action.isNotEmpty()) {
            tokens += "-a"
            tokens += shellQuote(action)
        }

        val cleanUri = uri.trim()
        if (cleanUri.isNotEmpty()) {
            tokens += "-d"
            tokens += shellQuote(cleanUri)
        }

        val mimeType = config.mimeType?.trim()?.takeIf { it.isNotEmpty() }
        if (mimeType != null) {
            tokens += "-t"
            tokens += shellQuote(mimeType)
        }

        for (category in config.categories) {
            val trimmed = category.trim()
            if (trimmed.isNotEmpty()) {
                tokens += "-c"
                tokens += shellQuote(trimmed)
            }
        }

        val targetPackage = config.targetPackage?.trim()?.takeIf { it.isNotEmpty() }
        val targetComponent = config.targetComponent?.trim()?.takeIf { it.isNotEmpty() }
        if (targetComponent != null) {
            tokens += "-n"
            tokens += shellQuote(targetComponent)
        }
        if (targetPackage != null) {
            tokens += "-p"
            tokens += shellQuote(targetPackage)
        }

        val flagMask = IntentFlag.toMask(config.flags)
        if (flagMask != 0) {
            tokens += "-f"
            tokens += "0x${flagMask.toUInt().toString(16)}"
        }

        for (extra in config.extras) {
            if (extra.key.isNotBlank()) {
                tokens += extra.type.adbFlag
                tokens += shellQuote(extra.key)
                tokens += shellQuote(extra.value)
            }
        }

        return tokens.joinToString(" ")
    }

    fun fromAdbCommand(command: String): Result<ParsedAdbCommand> = runCatching {
        val trimmed = command.trim()
        require(trimmed.isNotEmpty()) { "ADB command cannot be empty" }

        val rawTokens = tokenizeShellCommand(trimmed)
        require(rawTokens.isNotEmpty()) { "ADB command cannot be empty" }

        var idx = 0
        var serial: String? = null
        var sawAdbShellPrefix = false
        var sawAmStart = false

        if (rawTokens.getOrNull(idx) == "adb") {
            sawAdbShellPrefix = true
            idx++
        }
        if (rawTokens.getOrNull(idx) == "-s") {
            serial = rawTokens.getOrNull(idx + 1)
                ?: throw IllegalArgumentException("Missing device serial after -s")
            idx += 2
        }
        if (rawTokens.getOrNull(idx) == "shell") {
            sawAdbShellPrefix = true
            idx++
        }

        var tokens = rawTokens.drop(idx)
        // Handle single-quoted/double-quoted `adb shell 'am start ...'`
        if (tokens.size == 1 && (tokens[0].startsWith("am ") || tokens[0].startsWith("am\t"))) {
            tokens = tokenizeShellCommand(tokens[0])
        }

        if (tokens.firstOrNull() == "am") {
            tokens = tokens.drop(1)
            val subcommand = tokens.firstOrNull()
            require(subcommand == "start" || subcommand == "start-activity") {
                "Unsupported am subcommand '${subcommand ?: ""}' (expected 'am start')"
            }
            sawAmStart = true
            tokens = tokens.drop(1)
        } else if (tokens.firstOrNull() == "start" || tokens.firstOrNull() == "start-activity") {
            sawAmStart = true
            tokens = tokens.drop(1)
        }

        if (!sawAmStart && tokens.none { it in KNOWN_INTENT_FLAGS }) {
            throw IllegalArgumentException("Unrecognized ADB command: expected 'am start' or intent flags")
        }
        if (sawAdbShellPrefix && tokens.isEmpty()) {
            throw IllegalArgumentException("Incomplete ADB command: missing am start arguments")
        }

        var uri = ""
        var action = IntentConfig.DEFAULT_ACTION
        val categories = mutableListOf<String>()
        val flags = mutableListOf<IntentFlag>()
        var targetPackage: String? = null
        var targetComponent: String? = null
        var mimeType: String? = null
        val extras = mutableListOf<IntentExtra>()

        var i = 0
        fun nextValue(flag: String): String {
            i++
            return tokens.getOrNull(i)
                ?: throw IllegalArgumentException("Missing argument for $flag")
        }

        while (i < tokens.size) {
            val token = tokens[i]
            when (token) {
                "-a" -> action = nextValue(token)
                "-d" -> uri = nextValue(token)
                "-t" -> mimeType = nextValue(token)
                "-c" -> categories += nextValue(token)
                "-p" -> targetPackage = nextValue(token)
                "-n" -> targetComponent = nextValue(token)
                "-f" -> {
                    val rawMask = nextValue(token)
                    val mask = parseFlagMask(rawMask)
                    for (decoded in IntentFlag.fromMask(mask)) {
                        if (decoded !in flags) {
                            flags += decoded
                        }
                    }
                }
                "--user" -> {
                    nextValue(token) // consume user id
                }
                "--grant-read-uri-permission" -> {
                    if (IntentFlag.FLAG_GRANT_READ_URI_PERMISSION !in flags) {
                        flags += IntentFlag.FLAG_GRANT_READ_URI_PERMISSION
                    }
                }
                "--grant-write-uri-permission" -> {
                    if (IntentFlag.FLAG_GRANT_WRITE_URI_PERMISSION !in flags) {
                        flags += IntentFlag.FLAG_GRANT_WRITE_URI_PERMISSION
                    }
                }
                else -> {
                    val extraType = EXTRA_FLAG_MAP[token]
                    if (extraType != null) {
                        val key = nextValue(token)
                        val value = nextValue(token)
                        extras += IntentExtra(key = key, type = extraType, value = value)
                    } else if (!token.startsWith("-") && uri.isEmpty()) {
                        uri = token
                    } else if (token.startsWith("-")) {
                        throw IllegalArgumentException("Unsupported or malformed flag: $token")
                    }
                }
            }
            i++
        }

        require(uri.isNotEmpty() || !targetComponent.isNullOrBlank()) {
            "ADB command must specify a URI (-d) or component (-n)"
        }

        ParsedAdbCommand(
            uri = uri,
            config = IntentConfig(
                action = action,
                categories = categories,
                flags = flags,
                targetPackage = targetPackage,
                targetComponent = targetComponent,
                mimeType = mimeType,
                extras = extras
            ),
            serial = serial
        )
    }

    internal fun tokenizeShellCommand(input: String): List<String> {
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var inSingle = false
        var inDouble = false
        var escaped = false
        var hasToken = false

        for (ch in input) {
            if (escaped) {
                current.append(ch)
                escaped = false
                hasToken = true
                continue
            }

            if (inSingle) {
                if (ch == '\'') {
                    inSingle = false
                } else {
                    current.append(ch)
                }
                hasToken = true
                continue
            }

            if (inDouble) {
                when (ch) {
                    '\\' -> escaped = true
                    '"' -> inDouble = false
                    else -> current.append(ch)
                }
                hasToken = true
                continue
            }

            when {
                ch == '\\' -> {
                    escaped = true
                    hasToken = true
                }
                ch == '\'' -> {
                    inSingle = true
                    hasToken = true
                }
                ch == '"' -> {
                    inDouble = true
                    hasToken = true
                }
                ch.isWhitespace() -> {
                    if (hasToken) {
                        tokens += current.toString()
                        current.setLength(0)
                        hasToken = false
                    }
                }
                else -> {
                    current.append(ch)
                    hasToken = true
                }
            }
        }

        require(!escaped && !inSingle && !inDouble) {
            "Malformed ADB command: unterminated quote or escape"
        }
        if (hasToken) {
            tokens += current.toString()
        }
        return tokens
    }

    private fun parseFlagMask(raw: String): Int {
        val trimmed = raw.trim()
        val parsedLong = if (trimmed.startsWith("0x", ignoreCase = true)) {
            trimmed.substring(2).toLongOrNull(16)
        } else {
            trimmed.toLongOrNull(10)
        }
        require(parsedLong != null) { "Invalid intent flag mask: $raw" }
        return parsedLong.toInt()
    }
}
