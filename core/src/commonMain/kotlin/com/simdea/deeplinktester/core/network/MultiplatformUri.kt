package com.simdea.deeplinktester.core.network

/**
 * Pure-Kotlin RFC 3986 URI parser, relative reference resolver, and UTF-8 percent encoder
 * replacing `java.net.URI` and `java.net.URLEncoder` for Kotlin Multiplatform `commonMain`.
 */
data class MultiplatformUri(
    val scheme: String? = null,
    val rawAuthority: String? = null,
    val host: String? = null,
    val port: Int? = null,
    val rawPath: String = "",
    val rawQuery: String? = null,
    val rawFragment: String? = null
) {
    fun toUriString(): String = buildString {
        if (scheme != null) {
            append(scheme).append(':')
        }
        if (rawAuthority != null) {
            append("//").append(rawAuthority)
        }
        append(rawPath)
        if (rawQuery != null) {
            append('?').append(rawQuery)
        }
        if (rawFragment != null) {
            append('#').append(rawFragment)
        }
    }

    companion object {
        private val SCHEME_PATTERN = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*$""")
        private val SCHEME_PREFIX_PATTERN = Regex("""^([a-zA-Z][a-zA-Z0-9+.-]*):(.*)$""")

        fun parse(raw: String): MultiplatformUri? {
            if (raw.isEmpty()) return null
            for (ch in raw) {
                if (ch <= ' ' || ch == '\u007f') return null
            }

            var rest = raw
            var rawFragment: String? = null
            val hashIdx = rest.indexOf('#')
            if (hashIdx >= 0) {
                rawFragment = rest.substring(hashIdx + 1)
                rest = rest.substring(0, hashIdx)
            }

            var rawQuery: String? = null
            val queryIdx = rest.indexOf('?')
            if (queryIdx >= 0) {
                rawQuery = rest.substring(queryIdx + 1)
                rest = rest.substring(0, queryIdx)
            }

            var scheme: String? = null
            val colonIdx = rest.indexOf(':')
            val slashIdx = rest.indexOf('/')
            if (colonIdx >= 0 && (slashIdx < 0 || colonIdx < slashIdx)) {
                val candidateScheme = rest.substring(0, colonIdx)
                if (!SCHEME_PATTERN.matches(candidateScheme)) return null
                scheme = candidateScheme
                rest = rest.substring(colonIdx + 1)
            }

            var rawAuthority: String? = null
            var host: String? = null
            var port: Int? = null
            if (rest.startsWith("//")) {
                val afterSlashes = rest.substring(2)
                val authEnd = afterSlashes.indexOf('/')
                rawAuthority = if (authEnd >= 0) afterSlashes.substring(0, authEnd) else afterSlashes
                rest = if (authEnd >= 0) afterSlashes.substring(authEnd) else ""

                val hostPort = rawAuthority.substringAfterLast('@')
                if (hostPort.startsWith("[")) {
                    val closeBracket = hostPort.indexOf(']')
                    if (closeBracket < 0) return null
                    host = hostPort.substring(0, closeBracket + 1)
                    val afterBracket = hostPort.substring(closeBracket + 1)
                    if (afterBracket.startsWith(":")) {
                        port = afterBracket.substring(1).toIntOrNull() ?: return null
                    }
                } else {
                    val portColon = hostPort.indexOf(':')
                    if (portColon >= 0) {
                        host = hostPort.substring(0, portColon).ifEmpty { null }
                        val portStr = hostPort.substring(portColon + 1)
                        if (portStr.isNotEmpty()) {
                            port = portStr.toIntOrNull() ?: return null
                        }
                    } else {
                        host = hostPort.ifEmpty { null }
                    }
                }
            }

            return MultiplatformUri(
                scheme = scheme,
                rawAuthority = rawAuthority,
                host = host,
                port = port,
                rawPath = rest,
                rawQuery = rawQuery,
                rawFragment = rawFragment
            )
        }

        /**
         * Resolves [target] against [baseUrl] per RFC 3986 Section 5.2.
         */
        fun resolve(baseUrl: String, target: String): String {
            val trimmedTarget = target.trim()
            if (trimmedTarget.isEmpty()) return baseUrl
            if (SCHEME_PREFIX_PATTERN.matches(trimmedTarget)) return trimmedTarget

            val base = parse(baseUrl.trim()) ?: return trimmedTarget
            val ref = parse(trimmedTarget) ?: return trimmedTarget

            val targetScheme: String?
            val targetAuthority: String?
            val targetPath: String
            val targetQuery: String?

            if (ref.scheme != null) {
                targetScheme = ref.scheme
                targetAuthority = ref.rawAuthority
                targetPath = removeDotSegments(ref.rawPath)
                targetQuery = ref.rawQuery
            } else {
                targetScheme = base.scheme
                if (ref.rawAuthority != null) {
                    targetAuthority = ref.rawAuthority
                    targetPath = removeDotSegments(ref.rawPath)
                    targetQuery = ref.rawQuery
                } else {
                    targetAuthority = base.rawAuthority
                    if (ref.rawPath.isEmpty()) {
                        targetPath = base.rawPath
                        targetQuery = ref.rawQuery ?: base.rawQuery
                    } else {
                        val merged = if (ref.rawPath.startsWith("/")) {
                            ref.rawPath
                        } else {
                            mergePaths(base.rawAuthority != null, base.rawPath, ref.rawPath)
                        }
                        targetPath = removeDotSegments(merged)
                        targetQuery = ref.rawQuery
                    }
                }
            }

            return MultiplatformUri(
                scheme = targetScheme,
                rawAuthority = targetAuthority,
                rawPath = targetPath,
                rawQuery = targetQuery,
                rawFragment = ref.rawFragment
            ).toUriString()
        }

        fun percentEncode(value: String): String {
            val bytes = value.encodeToByteArray()
            val out = StringBuilder(bytes.size)
            for (b in bytes) {
                val code = b.toInt() and 0xFF
                val isUnreserved = (code in 'A'.code..'Z'.code) ||
                    (code in 'a'.code..'z'.code) ||
                    (code in '0'.code..'9'.code) ||
                    code == '-'.code ||
                    code == '_'.code ||
                    code == '.'.code ||
                    code == '*'.code
                if (isUnreserved) {
                    out.append(code.toChar())
                } else if (code == ' '.code) {
                    out.append('+')
                } else {
                    out.append('%')
                    out.append(HEX_DIGITS[code ushr 4])
                    out.append(HEX_DIGITS[code and 0x0F])
                }
            }
            return out.toString()
        }

        private fun mergePaths(hasAuthority: Boolean, basePath: String, refPath: String): String {
            if (hasAuthority && basePath.isEmpty()) {
                return "/$refPath"
            }
            val lastSlash = basePath.lastIndexOf('/')
            return if (lastSlash >= 0) {
                basePath.substring(0, lastSlash + 1) + refPath
            } else {
                refPath
            }
        }

        private fun removeDotSegments(path: String): String {
            if (path.isEmpty()) return path
            var input = path
            val output = mutableListOf<String>()

            while (input.isNotEmpty()) {
                when {
                    input.startsWith("../") -> input = input.removePrefix("../")
                    input.startsWith("./") -> input = input.removePrefix("./")
                    input.startsWith("/./") -> input = "/" + input.removePrefix("/./")
                    input == "/." -> input = "/"
                    input.startsWith("/../") -> {
                        input = "/" + input.removePrefix("/../")
                        if (output.isNotEmpty()) output.removeAt(output.lastIndex - 0)
                    }
                    input == "/.." -> {
                        input = "/"
                        if (output.isNotEmpty()) output.removeAt(output.lastIndex)
                    }
                    input == "." || input == ".." -> input = ""
                    else -> {
                        val startSlash = if (input.startsWith('/')) 1 else 0
                        val nextSlash = input.indexOf('/', startSlash)
                        val segment = if (nextSlash >= 0) {
                            val s = input.substring(0, nextSlash)
                            input = input.substring(nextSlash)
                            s
                        } else {
                            val s = input
                            input = ""
                            s
                        }
                        output.add(segment)
                    }
                }
            }
            return output.joinToString("")
        }

        private const val HEX_DIGITS = "0123456789ABCDEF"
    }
}
