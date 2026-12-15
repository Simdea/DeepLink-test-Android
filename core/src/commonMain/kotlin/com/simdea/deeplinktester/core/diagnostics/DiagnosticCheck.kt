package com.simdea.deeplinktester.core.diagnostics

import com.simdea.deeplinktester.core.network.MultiplatformUri
import kotlinx.serialization.Serializable

@Serializable
enum class CheckStatus {
    PASS,
    WARN,
    FAIL
}

@Serializable
data class ValidationCheck(
    val id: String,
    val label: String,
    val status: CheckStatus,
    val details: String
)

internal fun combineCheckStatuses(checks: List<ValidationCheck>): CheckStatus = when {
    checks.any { it.status == CheckStatus.FAIL } -> CheckStatus.FAIL
    checks.any { it.status == CheckStatus.WARN } -> CheckStatus.WARN
    else -> CheckStatus.PASS
}

data class ParsedDomainInput(
    val host: String,
    val pathWithQuery: String? = null
)

object DomainInputParser {
    fun parse(domainOrUrl: String): ParsedDomainInput? {
        val trimmed = domainOrUrl.trim()
        if (trimmed.isEmpty()) return null

        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            val uri = MultiplatformUri.parse(trimmed) ?: return null
            val host = uri.rawAuthority?.takeIf { it.isNotBlank() } ?: return null
            val path = uri.rawPath.takeIf { it.isNotEmpty() } ?: "/"
            val query = uri.rawQuery?.let { "?$it" } ?: ""
            val fragment = uri.rawFragment?.let { "#$it" } ?: ""
            return ParsedDomainInput(host = host, pathWithQuery = "$path$query$fragment")
        }

        if ("://" in trimmed) return null

        val slashIdx = trimmed.indexOf('/')
        return if (slashIdx >= 0) {
            val host = trimmed.substring(0, slashIdx).trim()
            if (host.isEmpty()) return null
            val pathWithQuery = trimmed.substring(slashIdx).ifEmpty { "/" }
            ParsedDomainInput(host = host, pathWithQuery = pathWithQuery)
        } else {
            ParsedDomainInput(host = trimmed, pathWithQuery = null)
        }
    }
}
