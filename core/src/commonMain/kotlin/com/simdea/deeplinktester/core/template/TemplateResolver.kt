package com.simdea.deeplinktester.core.template

import com.simdea.deeplinktester.core.model.EnvironmentVariableSpec
import com.simdea.deeplinktester.core.model.IntentConfigSpec
import kotlinx.datetime.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Value and sensitivity metadata for a template variable.
 */
data class EnvironmentVariableValue(
    val value: String,
    val isSecret: Boolean = false
)

/**
 * Result of resolving `{{variable}}` placeholders in a single template string.
 */
data class ResolvedTemplate(
    val original: String,
    val resolved: String,
    val usedKeys: Set<String>,
    val missingKeys: Set<String>,
    val containsSecrets: Boolean
)

/**
 * Result of resolving `{{variable}}` placeholders across a deep link URI and optional [IntentConfigSpec].
 */
data class ResolvedDeeplink(
    val uri: ResolvedTemplate,
    val intentConfig: IntentConfigSpec?,
    val usedKeys: Set<String>,
    val missingKeys: Set<String>,
    val containsSecrets: Boolean
)

/**
 * Pure-Kotlin template engine supporting `{{variable_name}}` substitution,
 * built-in dynamic tokens (`{{$timestamp}}`, `{{$uuid}}`), and secret redaction.
 */
object TemplateResolver {

    const val TOKEN_TIMESTAMP = "\$timestamp"
    const val TOKEN_UUID = "\$uuid"
    const val REDACTED_PLACEHOLDER = "***"

    private val TOKEN_REGEX = Regex("""\{\{\s*([^{}]+?)\s*\}\}""")
    private val VALID_KEY_REGEX = Regex("""^(?:\$[a-zA-Z0-9_.-]+|[a-zA-Z0-9_.-]+)$""")

    fun toVariableMap(
        variables: List<EnvironmentVariableSpec>,
        overrides: Map<String, String> = emptyMap()
    ): Map<String, EnvironmentVariableValue> {
        val map = linkedMapOf<String, EnvironmentVariableValue>()
        for (variable in variables) {
            val trimmedKey = variable.key.trim()
            if (trimmedKey.isNotEmpty()) {
                map[trimmedKey] = EnvironmentVariableValue(
                    value = variable.value,
                    isSecret = variable.isSecret
                )
            }
        }
        for ((key, value) in overrides) {
            val trimmedKey = key.trim()
            if (trimmedKey.isNotEmpty()) {
                val existing = map[trimmedKey]
                map[trimmedKey] = EnvironmentVariableValue(
                    value = value,
                    isSecret = existing?.isSecret ?: false
                )
            }
        }
        return map
    }

    fun hasTokens(template: String): Boolean {
        return TOKEN_REGEX.findAll(template).any { match ->
            VALID_KEY_REGEX.matches(match.groupValues[1].trim())
        }
    }

    fun extractKeys(template: String): Set<String> {
        val keys = linkedSetOf<String>()
        for (match in TOKEN_REGEX.findAll(template)) {
            val key = match.groupValues[1].trim()
            if (VALID_KEY_REGEX.matches(key)) {
                keys.add(key)
            }
        }
        return keys
    }

    fun resolve(
        template: String,
        variables: Map<String, EnvironmentVariableValue>,
        maskSecrets: Boolean = false,
        nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
        uuidProvider: () -> String = { generateRandomUuid() }
    ): ResolvedTemplate {
        val usedKeys = linkedSetOf<String>()
        val missingKeys = linkedSetOf<String>()
        var containsSecrets = false

        val resolved = TOKEN_REGEX.replace(template) { match ->
            val key = match.groupValues[1].trim()
            if (!VALID_KEY_REGEX.matches(key)) {
                return@replace match.value
            }

            when (key) {
                TOKEN_TIMESTAMP -> {
                    usedKeys.add(key)
                    (nowMillis() / 1000L).toString()
                }
                TOKEN_UUID -> {
                    usedKeys.add(key)
                    uuidProvider()
                }
                else -> {
                    val found = variables[key]
                    if (found == null) {
                        missingKeys.add(key)
                        match.value
                    } else {
                        usedKeys.add(key)
                        if (found.isSecret) {
                            containsSecrets = true
                            if (maskSecrets && found.value.isNotEmpty()) {
                                REDACTED_PLACEHOLDER
                            } else {
                                found.value
                            }
                        } else {
                            found.value
                        }
                    }
                }
            }
        }

        return ResolvedTemplate(
            original = template,
            resolved = resolved,
            usedKeys = usedKeys,
            missingKeys = missingKeys,
            containsSecrets = containsSecrets
        )
    }

    fun resolveStrings(
        template: String,
        variables: Map<String, String>,
        nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
        uuidProvider: () -> String = { generateRandomUuid() }
    ): ResolvedTemplate {
        val mapped = variables.mapValues { (_, value) -> EnvironmentVariableValue(value = value) }
        return resolve(
            template = template,
            variables = mapped,
            maskSecrets = false,
            nowMillis = nowMillis,
            uuidProvider = uuidProvider
        )
    }

    fun resolveDeeplink(
        uri: String,
        intentConfig: IntentConfigSpec?,
        variables: Map<String, EnvironmentVariableValue>,
        maskSecrets: Boolean = false,
        nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
        uuidProvider: () -> String = { generateRandomUuid() }
    ): ResolvedDeeplink {
        val usedKeys = linkedSetOf<String>()
        val missingKeys = linkedSetOf<String>()
        var containsSecrets = false

        fun track(result: ResolvedTemplate): String {
            usedKeys.addAll(result.usedKeys)
            missingKeys.addAll(result.missingKeys)
            if (result.containsSecrets) {
                containsSecrets = true
            }
            return result.resolved
        }

        val resolvedUri = resolve(
            template = uri,
            variables = variables,
            maskSecrets = maskSecrets,
            nowMillis = nowMillis,
            uuidProvider = uuidProvider
        )
        track(resolvedUri)

        val resolvedConfig = intentConfig?.let { cfg ->
            IntentConfigSpec(
                action = cfg.action?.let {
                    track(resolve(it, variables, maskSecrets, nowMillis, uuidProvider))
                },
                targetPackage = cfg.targetPackage?.let {
                    track(resolve(it, variables, maskSecrets, nowMillis, uuidProvider))
                },
                category = cfg.category?.let {
                    track(resolve(it, variables, maskSecrets, nowMillis, uuidProvider))
                },
                flags = cfg.flags,
                extras = cfg.extras.map { extra ->
                    extra.copy(
                        value = track(resolve(extra.value, variables, maskSecrets, nowMillis, uuidProvider))
                    )
                }
            )
        }

        return ResolvedDeeplink(
            uri = resolvedUri,
            intentConfig = resolvedConfig,
            usedKeys = usedKeys,
            missingKeys = missingKeys,
            containsSecrets = containsSecrets
        )
    }

    fun redactSecrets(
        text: String,
        variables: Map<String, EnvironmentVariableValue>
    ): String {
        if (text.isEmpty() || variables.isEmpty()) return text

        val secrets = variables.values
            .asSequence()
            .filter { it.isSecret && it.value.isNotEmpty() }
            .map { it.value }
            .distinct()
            .sortedByDescending { it.length }
            .toList()

        var output = text
        for (secret in secrets) {
            output = output.replace(secret, REDACTED_PLACEHOLDER)
        }
        return output
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun generateRandomUuid(): String = Uuid.random().toString()
}
