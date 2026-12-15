package com.simdea.deeplinktester.core.validation

/**
 * Pure-Kotlin RFC 3986 URI syntax validator with optional `{{variable}}` template allowance.
 */
sealed class UriValidationResult {
    data class Valid(
        val scheme: String,
        val authority: String?,
        val host: String?,
        val port: Int?,
        val path: String,
        val query: String?,
        val fragment: String?
    ) : UriValidationResult()

    data class Invalid(val reason: String) : UriValidationResult()

    val isValid: Boolean
        get() = this is Valid
}

object UriValidator {
    private val forbiddenChars = charArrayOf('<', '>', '"', '|', '\\', '^', '`')
    private val templateRegex = Regex("""\{\{[^{}]+\}\}""")

    fun isValid(rawUri: String, allowTemplates: Boolean = false): Boolean =
        validate(rawUri, allowTemplates).isValid

    fun extractHostOrFallback(rawUri: String, fallback: String = "Untitled"): String {
        val result = validate(rawUri, allowTemplates = true)
        return (result as? UriValidationResult.Valid)
            ?.host
            ?.takeIf { it.isNotBlank() }
            ?: fallback
    }

    fun validate(rawUri: String, allowTemplates: Boolean = false): UriValidationResult {
        if (rawUri.isBlank()) {
            return UriValidationResult.Invalid("URI cannot be blank")
        }

        for (ch in rawUri) {
            if (ch.isWhitespace() || ch.code < 0x20 || ch.code == 0x7F) {
                return UriValidationResult.Invalid("URI must not contain whitespace or control characters")
            }
            if (ch in forbiddenChars) {
                return UriValidationResult.Invalid("URI contains illegal character '$ch'")
            }
        }

        val sanitizedForBraceCheck = if (allowTemplates) {
            rawUri.replace(templateRegex, "template_token")
        } else {
            rawUri
        }
        if ('{' in sanitizedForBraceCheck || '}' in sanitizedForBraceCheck) {
            return UriValidationResult.Invalid("URI contains invalid brace character")
        }

        val colonIndex = rawUri.indexOf(':')
        if (colonIndex <= 0) {
            return UriValidationResult.Invalid("URI must include a valid scheme")
        }

        val scheme = rawUri.substring(0, colonIndex)
        if (!isValidScheme(scheme)) {
            return UriValidationResult.Invalid("Invalid URI scheme '$scheme'")
        }

        val schemeSpecific = rawUri.substring(colonIndex + 1)
        if (schemeSpecific.isEmpty()) {
            return UriValidationResult.Invalid("URI is missing a scheme-specific part")
        }

        val hashIndex = schemeSpecific.indexOf('#')
        val fragment = if (hashIndex >= 0) schemeSpecific.substring(hashIndex + 1) else null
        val beforeFragment = if (hashIndex >= 0) schemeSpecific.substring(0, hashIndex) else schemeSpecific

        val queryIndex = beforeFragment.indexOf('?')
        val query = if (queryIndex >= 0) beforeFragment.substring(queryIndex + 1) else null
        val beforeQuery = if (queryIndex >= 0) beforeFragment.substring(0, queryIndex) else beforeFragment

        if (beforeQuery.startsWith("//")) {
            val afterSlashes = beforeQuery.substring(2)
            val slashIndex = afterSlashes.indexOf('/')
            val authority = if (slashIndex >= 0) afterSlashes.substring(0, slashIndex) else afterSlashes
            val path = if (slashIndex >= 0) afterSlashes.substring(slashIndex) else ""

            if (authority.isEmpty() && path.isEmpty() && query == null && fragment == null) {
                return UriValidationResult.Invalid("URI is missing host or path after '://'")
            }

            var host: String? = null
            var port: Int? = null

            if (authority.isNotEmpty()) {
                val parsed = parseAuthority(authority, allowTemplates)
                    ?: return UriValidationResult.Invalid("Invalid authority '$authority'")
                host = parsed.first
                port = parsed.second
            }

            if (scheme.lowercase() in HTTP_SCHEMES && host.isNullOrBlank()) {
                return UriValidationResult.Invalid("${scheme.lowercase()} URI requires a non-empty host")
            }

            return UriValidationResult.Valid(
                scheme = scheme,
                authority = authority.ifEmpty { null },
                host = host?.ifEmpty { null },
                port = port,
                path = path,
                query = query,
                fragment = fragment
            )
        } else {
            if (beforeQuery.isEmpty() && query == null && fragment == null) {
                return UriValidationResult.Invalid("URI is missing content after scheme")
            }

            return UriValidationResult.Valid(
                scheme = scheme,
                authority = null,
                host = null,
                port = null,
                path = beforeQuery,
                query = query,
                fragment = fragment
            )
        }
    }

    private fun isValidScheme(scheme: String): Boolean {
        val first = scheme.firstOrNull() ?: return false
        if (!first.isAsciiLetter()) return false
        for (i in 1 until scheme.length) {
            val ch = scheme[i]
            if (!ch.isAsciiLetter() && !ch.isAsciiDigit() && ch != '+' && ch != '-' && ch != '.') {
                return false
            }
        }
        return true
    }

    private fun parseAuthority(authority: String, allowTemplates: Boolean): Pair<String, Int?>? {
        val atIndex = authority.lastIndexOf('@')
        if (atIndex == 0) return null
        val hostPort = if (atIndex > 0) authority.substring(atIndex + 1) else authority
        if (hostPort.isEmpty()) return null

        if (hostPort.startsWith("[")) {
            val closeBracket = hostPort.indexOf(']')
            if (closeBracket <= 1) return null
            val host = hostPort.substring(0, closeBracket + 1)
            val remainder = hostPort.substring(closeBracket + 1)
            if (remainder.isEmpty()) return host to null
            if (!remainder.startsWith(":")) return null
            val port = parsePort(remainder.substring(1), allowTemplates) ?: return null
            return host to port.takeIf { it >= 0 }
        }

        val portColon = hostPort.lastIndexOf(':')
        if (portColon >= 0) {
            val host = hostPort.substring(0, portColon)
            if (host.isEmpty()) return null
            val portStr = hostPort.substring(portColon + 1)
            val port = parsePort(portStr, allowTemplates) ?: return null
            return host to port.takeIf { it >= 0 }
        }

        return hostPort to null
    }

    private fun parsePort(portStr: String, allowTemplates: Boolean): Int? {
        if (portStr.isEmpty()) return null
        if (allowTemplates && templateRegex.matches(portStr)) return -1
        val port = portStr.toIntOrNull() ?: return null
        return if (port in 0..65535) port else null
    }

    private fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'
    private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'

    private val HTTP_SCHEMES = setOf("http", "https")
}
