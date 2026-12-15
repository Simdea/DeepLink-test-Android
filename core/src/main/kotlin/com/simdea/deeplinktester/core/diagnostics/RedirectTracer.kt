package com.simdea.deeplinktester.core.diagnostics

import com.simdea.deeplinktester.core.network.HttpInspectorClient
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import java.net.URI

/**
 * Selectable User-Agent presets for tracing how servers route mobile, desktop, and bot traffic.
 */
@Serializable
enum class UserAgentPreset(val label: String, val userAgent: String) {
    ANDROID_MOBILE(
        label = "Android Mobile",
        userAgent = "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    ),
    IOS_SAFARI(
        label = "iOS Safari",
        userAgent = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"
    ),
    DESKTOP_CHROME(
        label = "Desktop Chrome",
        userAgent = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    ),
    GOOGLEBOT(
        label = "Googlebot / Link Preview",
        userAgent = "Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)"
    )
}

@Serializable
enum class HopHintType {
    HTTP_REDIRECT,
    HTML_META_REFRESH,
    JS_REDIRECT,
    CUSTOM_SCHEME_HANDOFF,
    TERMINAL,
    LOOP_DETECTED,
    MAX_HOPS_REACHED,
    ERROR
}

@Serializable
data class RedirectHop(
    val hopIndex: Int,
    val url: String,
    val statusCode: Int? = null,
    val location: String? = null,
    val contentType: String? = null,
    val latencyMs: Long = 0L,
    val hintType: HopHintType,
    val httpsDowngrade: Boolean = false,
    val queryParams: Map<String, String> = emptyMap(),
    val addedParams: List<String> = emptyList(),
    val droppedParams: List<String> = emptyList(),
    val changedParams: List<String> = emptyList(),
    val attribution: DecodedAttribution,
    val error: String? = null
)

@Serializable
data class RedirectTraceResult(
    val initialUrl: String,
    val finalUrl: String,
    val userAgent: String,
    val totalHops: Int,
    val totalLatencyMs: Long,
    val loopDetected: Boolean,
    val maxHopsReached: Boolean,
    val hasHttpsDowngrade: Boolean,
    val customSchemeHandoff: String? = null,
    val hops: List<RedirectHop>,
    val aggregatedAttribution: DecodedAttribution
)

/**
 * Performs manual hop-by-hop HTTP redirect tracing (`followRedirects = false`) up to [maxHops].
 * Detects redirect loops, HTTPS -> HTTP downgrades, HTML `<meta refresh>` / JS redirects,
 * custom-scheme handoffs (`myapp://...`), and query-parameter diffs across hops.
 */
class RedirectTracer(
    private val httpClient: HttpInspectorClient
) {
    suspend fun trace(
        url: String,
        preset: UserAgentPreset = UserAgentPreset.ANDROID_MOBILE,
        maxHops: Int = DEFAULT_MAX_HOPS,
        timeoutMs: Long = 10_000L
    ): RedirectTraceResult = trace(
        url = url,
        userAgent = preset.userAgent,
        maxHops = maxHops,
        timeoutMs = timeoutMs
    )

    suspend fun trace(
        url: String,
        userAgent: String,
        maxHops: Int = DEFAULT_MAX_HOPS,
        timeoutMs: Long = 10_000L
    ): RedirectTraceResult {
        val trimmedUrl = url.trim()
        val effectiveMaxHops = maxHops.coerceIn(1, 30)
        val hops = mutableListOf<RedirectHop>()
        val visited = mutableSetOf<String>()

        var currentUrl = trimmedUrl
        var prevParams: Map<String, String>? = null
        var loopDetected = false
        var maxHopsReached = false
        var hasHttpsDowngrade = false
        var customSchemeHandoff: String? = null
        var totalLatencyMs = 0L

        if (trimmedUrl.isBlank()) {
            hops.add(
                RedirectHop(
                    hopIndex = 0,
                    url = trimmedUrl,
                    hintType = HopHintType.ERROR,
                    attribution = AttributionDecoder.decode(trimmedUrl),
                    error = "URL cannot be blank"
                )
            )
            return buildResult(trimmedUrl, userAgent, totalLatencyMs, loopDetected, maxHopsReached, hasHttpsDowngrade, customSchemeHandoff, hops)
        }

        for (hopIndex in 0 until effectiveMaxHops) {
            if (!visited.add(currentUrl)) {
                loopDetected = true
                val params = AttributionDecoder.extractQueryParams(currentUrl)
                val (added, dropped, changed) = diffParams(prevParams, params)
                hops.add(
                    RedirectHop(
                        hopIndex = hopIndex,
                        url = currentUrl,
                        hintType = HopHintType.LOOP_DETECTED,
                        queryParams = params,
                        addedParams = added,
                        droppedParams = dropped,
                        changedParams = changed,
                        attribution = AttributionDecoder.decode(currentUrl),
                        error = "Redirect loop detected at $currentUrl"
                    )
                )
                break
            }

            val queryParams = AttributionDecoder.extractQueryParams(currentUrl)
            val (addedParams, droppedParams, changedParams) = diffParams(prevParams, queryParams)
            val attribution = AttributionDecoder.decode(currentUrl)

            if (!isHttpUrl(currentUrl)) {
                if (isCustomSchemeUri(currentUrl)) {
                    customSchemeHandoff = currentUrl
                    hops.add(
                        RedirectHop(
                            hopIndex = hopIndex,
                            url = currentUrl,
                            hintType = HopHintType.CUSTOM_SCHEME_HANDOFF,
                            queryParams = queryParams,
                            addedParams = addedParams,
                            droppedParams = droppedParams,
                            changedParams = changedParams,
                            attribution = attribution
                        )
                    )
                } else {
                    hops.add(
                        RedirectHop(
                            hopIndex = hopIndex,
                            url = currentUrl,
                            hintType = HopHintType.ERROR,
                            queryParams = queryParams,
                            addedParams = addedParams,
                            droppedParams = droppedParams,
                            changedParams = changedParams,
                            attribution = attribution,
                            error = "Unsupported or invalid URL scheme: $currentUrl"
                        )
                    )
                }
                break
            }

            val snapshot = try {
                httpClient.request(
                    method = "GET",
                    url = currentUrl,
                    headers = mapOf(
                        "User-Agent" to userAgent,
                        "Accept" to "text/html,application/xhtml+xml,application/json,*/*;q=0.8"
                    ),
                    followRedirects = false,
                    timeoutMs = timeoutMs
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                hops.add(
                    RedirectHop(
                        hopIndex = hopIndex,
                        url = currentUrl,
                        hintType = HopHintType.ERROR,
                        queryParams = queryParams,
                        addedParams = addedParams,
                        droppedParams = droppedParams,
                        changedParams = changedParams,
                        attribution = attribution,
                        error = t.message ?: t::class.simpleName ?: "Network error"
                    )
                )
                break
            }

            totalLatencyMs += snapshot.latencyMs.coerceAtLeast(0L)

            if (snapshot.isNetworkError) {
                hops.add(
                    RedirectHop(
                        hopIndex = hopIndex,
                        url = currentUrl,
                        statusCode = snapshot.statusCode.takeIf { it > 0 },
                        contentType = snapshot.contentType,
                        latencyMs = snapshot.latencyMs,
                        hintType = HopHintType.ERROR,
                        queryParams = queryParams,
                        addedParams = addedParams,
                        droppedParams = droppedParams,
                        changedParams = changedParams,
                        attribution = attribution,
                        error = snapshot.error ?: "Request failed with status ${snapshot.statusCode}"
                    )
                )
                break
            }

            val status = snapshot.statusCode
            val contentType = snapshot.contentType
            val rawLocation = snapshot.location

            var nextUrl: String? = null
            var hintType = HopHintType.TERMINAL

            if (status in 300..399 && !rawLocation.isNullOrBlank()) {
                val resolved = resolveTargetUrl(currentUrl, rawLocation)
                nextUrl = resolved
                if (isCustomSchemeUri(resolved)) {
                    hintType = HopHintType.CUSTOM_SCHEME_HANDOFF
                    customSchemeHandoff = resolved
                } else {
                    hintType = HopHintType.HTTP_REDIRECT
                }
            } else if (status == 200 && contentType != null && contentType.contains("text/html", ignoreCase = true)) {
                val htmlRedirect = detectHtmlRedirect(snapshot.body)
                if (htmlRedirect != null) {
                    val resolved = resolveTargetUrl(currentUrl, htmlRedirect.targetUrl)
                    nextUrl = resolved
                    if (isCustomSchemeUri(resolved)) {
                        hintType = HopHintType.CUSTOM_SCHEME_HANDOFF
                        customSchemeHandoff = resolved
                    } else {
                        hintType = htmlRedirect.hintType
                    }
                }
            }

            val httpsDowngrade =
                currentUrl.startsWith("https://", ignoreCase = true) &&
                    nextUrl != null &&
                    nextUrl.startsWith("http://", ignoreCase = true)
            if (httpsDowngrade) {
                hasHttpsDowngrade = true
            }

            hops.add(
                RedirectHop(
                    hopIndex = hopIndex,
                    url = currentUrl,
                    statusCode = status,
                    location = nextUrl,
                    contentType = contentType,
                    latencyMs = snapshot.latencyMs,
                    hintType = hintType,
                    httpsDowngrade = httpsDowngrade,
                    queryParams = queryParams,
                    addedParams = addedParams,
                    droppedParams = droppedParams,
                    changedParams = changedParams,
                    attribution = attribution
                )
            )

            if (nextUrl == null) {
                break
            }

            if (hintType == HopHintType.CUSTOM_SCHEME_HANDOFF) {
                val handoffParams = AttributionDecoder.extractQueryParams(nextUrl)
                val (hAdded, hDropped, hChanged) = diffParams(queryParams, handoffParams)
                hops.add(
                    RedirectHop(
                        hopIndex = hopIndex + 1,
                        url = nextUrl,
                        hintType = HopHintType.CUSTOM_SCHEME_HANDOFF,
                        queryParams = handoffParams,
                        addedParams = hAdded,
                        droppedParams = hDropped,
                        changedParams = hChanged,
                        attribution = AttributionDecoder.decode(nextUrl)
                    )
                )
                break
            }

            if (hopIndex == effectiveMaxHops - 1) {
                maxHopsReached = true
                val lastParams = AttributionDecoder.extractQueryParams(nextUrl)
                val (mAdded, mDropped, mChanged) = diffParams(queryParams, lastParams)
                hops.add(
                    RedirectHop(
                        hopIndex = hopIndex + 1,
                        url = nextUrl,
                        hintType = HopHintType.MAX_HOPS_REACHED,
                        queryParams = lastParams,
                        addedParams = mAdded,
                        droppedParams = mDropped,
                        changedParams = mChanged,
                        attribution = AttributionDecoder.decode(nextUrl),
                        error = "Stopped after reaching max $effectiveMaxHops HTTP hops"
                    )
                )
                break
            }

            prevParams = queryParams
            currentUrl = nextUrl
        }

        return buildResult(
            initialUrl = trimmedUrl,
            userAgent = userAgent,
            totalLatencyMs = totalLatencyMs,
            loopDetected = loopDetected,
            maxHopsReached = maxHopsReached,
            hasHttpsDowngrade = hasHttpsDowngrade,
            customSchemeHandoff = customSchemeHandoff,
            hops = hops
        )
    }

    private fun buildResult(
        initialUrl: String,
        userAgent: String,
        totalLatencyMs: Long,
        loopDetected: Boolean,
        maxHopsReached: Boolean,
        hasHttpsDowngrade: Boolean,
        customSchemeHandoff: String?,
        hops: List<RedirectHop>
    ): RedirectTraceResult {
        val finalUrl = hops.lastOrNull()?.url ?: initialUrl
        return RedirectTraceResult(
            initialUrl = initialUrl,
            finalUrl = finalUrl,
            userAgent = userAgent,
            totalHops = hops.size,
            totalLatencyMs = totalLatencyMs,
            loopDetected = loopDetected,
            maxHopsReached = maxHopsReached,
            hasHttpsDowngrade = hasHttpsDowngrade,
            customSchemeHandoff = customSchemeHandoff,
            hops = hops,
            aggregatedAttribution = aggregateAttributions(hops, finalUrl)
        )
    }

    private fun diffParams(
        prevParams: Map<String, String>?,
        currentParams: Map<String, String>
    ): Triple<List<String>, List<String>, List<String>> {
        if (prevParams == null) return Triple(emptyList(), emptyList(), emptyList())
        val added = currentParams.keys.filter { it !in prevParams }
        val dropped = prevParams.keys.filter { it !in currentParams }
        val changed = currentParams.keys.filter { it in prevParams && prevParams[it] != currentParams[it] }
        return Triple(added, dropped, changed)
    }

    private fun aggregateAttributions(
        hops: List<RedirectHop>,
        finalUrl: String
    ): DecodedAttribution {
        val utm = linkedMapOf<String, String>()
        val branch = linkedMapOf<String, String>()
        val appsflyer = linkedMapOf<String, String>()
        val adjust = linkedMapOf<String, String>()
        val otherParams = linkedMapOf<String, String>()
        val nestedUrls = mutableListOf<DecodedAttribution>()
        val doubleEncodedFlags = linkedSetOf<String>()

        for (hop in hops) {
            utm.putAll(hop.attribution.utm)
            branch.putAll(hop.attribution.branch)
            appsflyer.putAll(hop.attribution.appsflyer)
            adjust.putAll(hop.attribution.adjust)
            otherParams.putAll(hop.attribution.otherParams)
            nestedUrls.addAll(hop.attribution.nestedUrls)
            doubleEncodedFlags.addAll(hop.attribution.doubleEncodedFlags)
        }

        return DecodedAttribution(
            url = finalUrl,
            utm = utm,
            branch = branch,
            appsflyer = appsflyer,
            adjust = adjust,
            otherParams = otherParams,
            nestedUrls = nestedUrls,
            doubleEncodedFlags = doubleEncodedFlags.toList()
        )
    }

    internal data class HtmlRedirectHint(
        val targetUrl: String,
        val hintType: HopHintType
    )

    internal fun detectHtmlRedirect(html: String): HtmlRedirectHint? {
        if (html.isBlank()) return null

        META_REFRESH_PATTERN.find(html)?.let { match ->
            val target = match.groupValues.getOrNull(1)?.trim()
            if (!target.isNullOrEmpty()) {
                return HtmlRedirectHint(target, HopHintType.HTML_META_REFRESH)
            }
        }

        META_REFRESH_REVERSE_PATTERN.find(html)?.let { match ->
            val target = match.groupValues.getOrNull(1)?.trim()
            if (!target.isNullOrEmpty()) {
                return HtmlRedirectHint(target, HopHintType.HTML_META_REFRESH)
            }
        }

        JS_REDIRECT_PATTERN.find(html)?.let { match ->
            val target = match.groupValues.getOrNull(1)?.trim()
            if (!target.isNullOrEmpty()) {
                return HtmlRedirectHint(target, HopHintType.JS_REDIRECT)
            }
        }

        return null
    }

    private fun resolveTargetUrl(baseUrl: String, rawTarget: String): String {
        val trimmed = rawTarget.trim()
        if (isCustomSchemeUri(trimmed) || isHttpUrl(trimmed)) {
            return trimmed
        }
        return try {
            URI(baseUrl).resolve(trimmed).toString()
        } catch (_: Exception) {
            trimmed
        }
    }

    private fun isHttpUrl(target: String): Boolean =
        target.startsWith("http://", ignoreCase = true) ||
            target.startsWith("https://", ignoreCase = true)

    private fun isCustomSchemeUri(target: String): Boolean {
        if (isHttpUrl(target) || target.startsWith("/")) return false
        return SCHEME_PREFIX_PATTERN.containsMatchIn(target)
    }

    companion object {
        const val DEFAULT_MAX_HOPS = 12

        private val SCHEME_PREFIX_PATTERN = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*:""")
        private val META_REFRESH_PATTERN = Regex(
            """<meta[^>]+http-equiv\s*=\s*["']?refresh["']?[^>]*content\s*=\s*["'][^"']*url\s*=\s*([^"'>\s]+)["']?""",
            RegexOption.IGNORE_CASE
        )
        private val META_REFRESH_REVERSE_PATTERN = Regex(
            """<meta[^>]+content\s*=\s*["'][^"']*url\s*=\s*([^"'>\s]+)["']?[^>]*http-equiv\s*=\s*["']?refresh["']?""",
            RegexOption.IGNORE_CASE
        )
        private val JS_REDIRECT_PATTERN = Regex(
            """(?:window\.location(?:\.href)?|location\.href|location\.replace|location\.assign)\s*(?:=|\()\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
    }
}
