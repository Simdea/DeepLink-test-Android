package com.simdea.deeplinktester.core.diagnostics

import kotlinx.serialization.Serializable

/**
 * Structured attribution & marketing parameter breakdown decoded from a URL,
 * including recursively unwrapped nested URL parameters and double-encoding warnings.
 */
@Serializable
data class DecodedAttribution(
    val url: String,
    val sourceParam: String? = null,
    val utm: Map<String, String> = emptyMap(),
    val branch: Map<String, String> = emptyMap(),
    val appsflyer: Map<String, String> = emptyMap(),
    val adjust: Map<String, String> = emptyMap(),
    val otherParams: Map<String, String> = emptyMap(),
    val nestedUrls: List<DecodedAttribution> = emptyList(),
    val doubleEncodedFlags: List<String> = emptyList()
) {
    val hasAnyAttribution: Boolean
        get() = utm.isNotEmpty() ||
            branch.isNotEmpty() ||
            appsflyer.isNotEmpty() ||
            adjust.isNotEmpty() ||
            nestedUrls.isNotEmpty() ||
            doubleEncodedFlags.isNotEmpty()

    /**
     * Collects inner deep-link or fallback URI candidates from this URL and any nested URLs
     * so UI surfaces can offer one-tap "Open in Tester" shortcuts.
     */
    fun extractDeepLinkCandidates(): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        val seen = mutableSetOf<String>()

        fun collect(node: DecodedAttribution) {
            val candidateMaps = listOf(node.appsflyer, node.branch, node.adjust, node.otherParams)
            for (map in candidateMaps) {
                for ((key, value) in map) {
                    if (key in CANDIDATE_KEYS && value.isNotBlank() && seen.add("$key=$value")) {
                        result.add(key to value)
                    }
                }
            }
            for (nested in node.nestedUrls) {
                if (nested.url.isNotBlank()) {
                    val label = nested.sourceParam ?: "nested_url"
                    if (seen.add("$label=${nested.url}")) {
                        result.add(label to nested.url)
                    }
                }
                collect(nested)
            }
        }

        collect(this)
        return result
    }

    private companion object {
        val CANDIDATE_KEYS = setOf(
            "af_dp",
            "deep_link_value",
            "af_android_url",
            "af_ios_url",
            "af_web_dp",
            "\$deeplink_path",
            "\$android_url",
            "\$ios_url",
            "\$fallback_url",
            "adj_deep_link",
            "adj_redirect",
            "adj_fallback",
            "link",
            "redirect_uri",
            "url",
            "continue",
            "target",
            "next"
        )
    }
}

/**
 * Pure-Kotlin attribution and nested deep-link decoder supporting UTM, Branch.io,
 * AppsFlyer OneLink, Adjust, and generic wrapper parameters (`link=`, `redirect_uri=`, `url=`, `continue=`).
 */
object AttributionDecoder {

    private val UTM_KEYS = setOf(
        "utm_source",
        "utm_medium",
        "utm_campaign",
        "utm_term",
        "utm_content",
        "utm_id"
    )

    private val BRANCH_KEYS = setOf(
        "\$deeplink_path",
        "\$android_url",
        "\$ios_url",
        "\$fallback_url",
        "~campaign",
        "~channel",
        "~feature",
        "~stage",
        "~tags"
    )

    private val APPSFLYER_KEYS = buildSet {
        add("pid")
        add("c")
        add("af_dp")
        add("deep_link_value")
        add("af_android_url")
        add("af_ios_url")
        add("af_web_dp")
        for (i in 1..10) {
            add("deep_link_sub$i")
        }
    }

    private val ADJUST_KEYS = setOf(
        "adj_t",
        "adj_campaign",
        "adj_adgroup",
        "adj_creative",
        "adj_deep_link",
        "adj_redirect",
        "adj_fallback"
    )

    private val NESTED_URL_KEYS = setOf(
        "link",
        "redirect_uri",
        "url",
        "continue",
        "target",
        "next",
        "af_dp",
        "deep_link_value",
        "\$android_url",
        "\$ios_url",
        "\$fallback_url",
        "adj_deep_link",
        "adj_redirect"
    )

    private val DOUBLE_ENCODED_RAW_PATTERN = Regex("""%25(?:3A|2F|3F|26|3D|25)""", RegexOption.IGNORE_CASE)
    private val STILL_ENCODED_URL_PATTERN = Regex("""%(?:3A|2F|3F|26|3D|25)""", RegexOption.IGNORE_CASE)
    private val URI_WITH_SCHEME_PATTERN = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*://.+""")

    fun decode(
        rawUrl: String,
        maxDepth: Int = 3
    ): DecodedAttribution = decodeInternal(
        rawUrl = rawUrl,
        sourceParam = null,
        depth = 0,
        maxDepth = maxDepth.coerceIn(0, 10)
    )

    private fun decodeInternal(
        rawUrl: String,
        sourceParam: String?,
        depth: Int,
        maxDepth: Int
    ): DecodedAttribution {
        val utm = linkedMapOf<String, String>()
        val branch = linkedMapOf<String, String>()
        val appsflyer = linkedMapOf<String, String>()
        val adjust = linkedMapOf<String, String>()
        val otherParams = linkedMapOf<String, String>()
        val nestedUrls = mutableListOf<DecodedAttribution>()
        val doubleEncodedFlags = linkedSetOf<String>()

        val rawQuery = extractRawQuery(rawUrl)
        if (rawQuery != null) {
            if (DOUBLE_ENCODED_RAW_PATTERN.containsMatchIn(rawQuery)) {
                doubleEncodedFlags.add("query_string")
            }
            for (pair in rawQuery.split('&')) {
                if (pair.isEmpty()) continue
                val eqIdx = pair.indexOf('=')
                if (eqIdx > 0) {
                    val rawKey = percentDecode(pair.substring(0, eqIdx), plusAsSpace = true)
                    val rawVal = pair.substring(eqIdx + 1)
                    if (DOUBLE_ENCODED_RAW_PATTERN.containsMatchIn(rawVal)) {
                        doubleEncodedFlags.add("param:$rawKey")
                    }
                }
            }
        }

        val params = extractQueryParams(rawUrl)
        for ((key, value) in params) {
            if (DOUBLE_ENCODED_RAW_PATTERN.containsMatchIn(value)) {
                doubleEncodedFlags.add("param:$key")
            }

            when (key) {
                in UTM_KEYS -> utm[key] = value
                in BRANCH_KEYS -> branch[key] = value
                in APPSFLYER_KEYS -> appsflyer[key] = value
                in ADJUST_KEYS -> adjust[key] = value
                else -> otherParams[key] = value
            }

            if (depth < maxDepth && key in NESTED_URL_KEYS) {
                var candidate = value
                if (STILL_ENCODED_URL_PATTERN.containsMatchIn(candidate)) {
                    val decodedOnce = percentDecode(candidate, plusAsSpace = false)
                    if (URI_WITH_SCHEME_PATTERN.matches(decodedOnce)) {
                        doubleEncodedFlags.add("param:$key")
                        candidate = decodedOnce
                    }
                }
                if (URI_WITH_SCHEME_PATTERN.matches(candidate)) {
                    nestedUrls.add(
                        decodeInternal(
                            rawUrl = candidate,
                            sourceParam = key,
                            depth = depth + 1,
                            maxDepth = maxDepth
                        )
                    )
                }
            }
        }

        return DecodedAttribution(
            url = rawUrl,
            sourceParam = sourceParam,
            utm = utm,
            branch = branch,
            appsflyer = appsflyer,
            adjust = adjust,
            otherParams = otherParams,
            nestedUrls = nestedUrls,
            doubleEncodedFlags = doubleEncodedFlags.toList()
        )
    }

    fun extractQueryParams(rawUrl: String): Map<String, String> {
        val rawQuery = extractRawQuery(rawUrl) ?: return emptyMap()
        if (rawQuery.isEmpty()) return emptyMap()

        val result = linkedMapOf<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eqIdx = pair.indexOf('=')
            if (eqIdx >= 0) {
                val key = percentDecode(pair.substring(0, eqIdx), plusAsSpace = true)
                val value = percentDecode(pair.substring(eqIdx + 1), plusAsSpace = true)
                if (key.isNotEmpty()) {
                    result[key] = value
                }
            } else {
                val key = percentDecode(pair, plusAsSpace = true)
                if (key.isNotEmpty()) {
                    result[key] = ""
                }
            }
        }
        return result
    }

    internal fun extractRawQuery(rawUrl: String): String? {
        val qIdx = rawUrl.indexOf('?')
        if (qIdx < 0) return null
        val afterQ = rawUrl.substring(qIdx + 1)
        val hashIdx = afterQ.indexOf('#')
        return if (hashIdx >= 0) afterQ.substring(0, hashIdx) else afterQ
    }

    internal fun percentDecode(input: String, plusAsSpace: Boolean = true): String {
        if (input.isEmpty()) return input
        val bytes = ByteArray(input.length)
        var byteLen = 0
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '+' && plusAsSpace) {
                bytes[byteLen++] = ' '.code.toByte()
                i++
            } else if (ch == '%' && i + 2 < input.length) {
                val hi = input[i + 1].digitToIntOrNull(16)
                val lo = input[i + 2].digitToIntOrNull(16)
                if (hi != null && lo != null) {
                    bytes[byteLen++] = ((hi shl 4) or lo).toByte()
                    i += 3
                } else {
                    val utf8 = ch.toString().encodeToByteArray()
                    for (b in utf8) bytes[byteLen++] = b
                    i++
                }
            } else if (ch.code < 0x80) {
                bytes[byteLen++] = ch.code.toByte()
                i++
            } else {
                val codePoint = Character.codePointAt(input, i)
                val charCount = Character.charCount(codePoint)
                val utf8 = input.substring(i, i + charCount).encodeToByteArray()
                // Expand buffer only when multi-byte UTF-8 exceeds remaining capacity.
                if (byteLen + utf8.size > bytes.size) {
                    return fallbackPercentDecode(input, plusAsSpace)
                }
                for (b in utf8) bytes[byteLen++] = b
                i += charCount
            }
        }
        return bytes.decodeToString(0, byteLen)
    }

    private fun fallbackPercentDecode(input: String, plusAsSpace: Boolean): String {
        val out = mutableListOf<Byte>()
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '+' && plusAsSpace) {
                out.add(' '.code.toByte())
                i++
            } else if (ch == '%' && i + 2 < input.length) {
                val hi = input[i + 1].digitToIntOrNull(16)
                val lo = input[i + 2].digitToIntOrNull(16)
                if (hi != null && lo != null) {
                    out.add(((hi shl 4) or lo).toByte())
                    i += 3
                } else {
                    out.addAll(ch.toString().encodeToByteArray().toList())
                    i++
                }
            } else {
                val codePoint = Character.codePointAt(input, i)
                val charCount = Character.charCount(codePoint)
                out.addAll(input.substring(i, i + charCount).encodeToByteArray().toList())
                i += charCount
            }
        }
        return out.toByteArray().decodeToString()
    }
}
