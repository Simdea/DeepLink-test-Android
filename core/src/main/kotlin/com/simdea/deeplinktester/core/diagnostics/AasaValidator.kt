package com.simdea.deeplinktester.core.diagnostics

import com.simdea.deeplinktester.core.network.HttpInspectorClient
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.net.URI

@Serializable
data class AasaComponentRule(
    val path: String? = null,
    val query: Map<String, String>? = null,
    val fragment: String? = null,
    val exclude: Boolean = false,
    val caseSensitive: Boolean = true,
    val comment: String? = null
)

@Serializable
data class AasaAppDetail(
    val appIDs: List<String> = emptyList(),
    val paths: List<String> = emptyList(),
    val components: List<AasaComponentRule> = emptyList(),
    val matchesTestedUrl: Boolean? = null
)

@Serializable
data class AasaValidationResult(
    val url: String,
    val usedRootFallback: Boolean = false,
    val httpStatus: Int? = null,
    val contentType: String? = null,
    val status: CheckStatus,
    val checks: List<ValidationCheck>,
    val apps: List<AasaAppDetail> = emptyList(),
    val testedPath: String? = null,
    val rawJson: String? = null
)

/**
 * Validates iOS Universal Links `apple-app-site-association` (AASA) files:
 * checks `/.well-known/apple-app-site-association` with automatic `/apple-app-site-association` fallback on 404,
 * parses modern `components` (`/?`, `/#`, `exclude`, `caseSensitive`) and legacy `paths` (`*`, `NOT ...`),
 * and evaluates a tested path/query against the declared rules.
 */
class AasaValidator(
    private val httpClient: HttpInspectorClient,
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    suspend fun validate(
        domainOrUrl: String,
        expectedBundleId: String? = null,
        testPath: String? = null,
        timeoutMs: Long = 10_000L
    ): AasaValidationResult {
        val parsedDomain = DomainInputParser.parse(domainOrUrl)
        if (parsedDomain == null) {
            return AasaValidationResult(
                url = domainOrUrl,
                status = CheckStatus.FAIL,
                checks = listOf(
                    ValidationCheck(
                        id = "aasa_domain",
                        label = "Valid Domain",
                        status = CheckStatus.FAIL,
                        details = "Invalid domain or HTTPS URL: '$domainOrUrl'."
                    )
                )
            )
        }

        val wellKnownUrl = "https://${parsedDomain.host}/.well-known/apple-app-site-association"
        val rootUrl = "https://${parsedDomain.host}/apple-app-site-association"
        val effectiveTestPath = testPath?.trim()?.takeIf { it.isNotEmpty() } ?: parsedDomain.pathWithQuery

        val checks = mutableListOf<ValidationCheck>()
        val apps = mutableListOf<AasaAppDetail>()

        var activeUrl = wellKnownUrl
        var usedRootFallback = false

        var response = try {
            fetchAasa(wellKnownUrl, timeoutMs)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            return networkErrorResult(activeUrl, usedRootFallback, effectiveTestPath, t.message ?: t::class.simpleName)
        }

        if (!response.isNetworkError && response.statusCode == 404) {
            val fallbackResponse = try {
                fetchAasa(rootUrl, timeoutMs)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
            if (fallbackResponse != null && !fallbackResponse.isNetworkError && fallbackResponse.statusCode != 404) {
                activeUrl = rootUrl
                usedRootFallback = true
                response = fallbackResponse
            }
        }

        if (response.isNetworkError) {
            return networkErrorResult(activeUrl, usedRootFallback, effectiveTestPath, response.error)
        }

        if (response.statusCode in 300..399) {
            checks.add(
                ValidationCheck(
                    id = "aasa_reachable",
                    label = "HTTPS Reachable (No Redirects)",
                    status = CheckStatus.FAIL,
                    details = "Returned HTTP ${response.statusCode} redirect to ${response.location ?: "unknown"}. Apple CDN / iOS Universal Links require direct HTTP 200 without redirects."
                )
            )
            return AasaValidationResult(
                url = activeUrl,
                usedRootFallback = usedRootFallback,
                httpStatus = response.statusCode,
                contentType = response.contentType,
                status = CheckStatus.FAIL,
                checks = checks,
                testedPath = effectiveTestPath
            )
        }

        if (response.statusCode != 200) {
            checks.add(
                ValidationCheck(
                    id = "aasa_reachable",
                    label = "HTTPS Reachable",
                    status = CheckStatus.FAIL,
                    details = "Expected HTTP 200, received HTTP ${response.statusCode} at $activeUrl."
                )
            )
            return AasaValidationResult(
                url = activeUrl,
                usedRootFallback = usedRootFallback,
                httpStatus = response.statusCode,
                contentType = response.contentType,
                status = CheckStatus.FAIL,
                checks = checks,
                testedPath = effectiveTestPath
            )
        }

        checks.add(
            ValidationCheck(
                id = "aasa_reachable",
                label = "HTTPS Reachable",
                status = if (usedRootFallback) CheckStatus.WARN else CheckStatus.PASS,
                details = if (usedRootFallback) {
                    "Served at legacy root $rootUrl after 404 on /.well-known/. Prefer /.well-known/apple-app-site-association."
                } else {
                    "Served HTTP 200 at $wellKnownUrl."
                }
            )
        )

        val contentType = response.contentType
        when {
            contentType != null && (
                contentType.contains("application/json", ignoreCase = true) ||
                    contentType.contains("application/pkcs7-mime", ignoreCase = true)
                ) -> {
                checks.add(
                    ValidationCheck(
                        id = "aasa_content_type",
                        label = "Content-Type",
                        status = CheckStatus.PASS,
                        details = "Content-Type is $contentType."
                    )
                )
            }
            contentType != null && contentType.contains("text/html", ignoreCase = true) -> {
                checks.add(
                    ValidationCheck(
                        id = "aasa_content_type",
                        label = "Content-Type",
                        status = CheckStatus.FAIL,
                        details = "Content-Type is '$contentType' (expected application/json)."
                    )
                )
            }
            else -> {
                checks.add(
                    ValidationCheck(
                        id = "aasa_content_type",
                        label = "Content-Type",
                        status = CheckStatus.WARN,
                        details = "Content-Type is '${contentType ?: "missing"}' (application/json recommended)."
                    )
                )
            }
        }

        val rootObj = try {
            json.parseToJsonElement(response.body) as? JsonObject
        } catch (t: Throwable) {
            checks.add(
                ValidationCheck(
                    id = "aasa_json",
                    label = "Valid JSON",
                    status = CheckStatus.FAIL,
                    details = "Invalid JSON body: ${t.message ?: "parse error"}"
                )
            )
            return AasaValidationResult(
                url = activeUrl,
                usedRootFallback = usedRootFallback,
                httpStatus = response.statusCode,
                contentType = contentType,
                status = combineCheckStatuses(checks),
                checks = checks,
                testedPath = effectiveTestPath,
                rawJson = response.body
            )
        }

        if (rootObj == null) {
            checks.add(
                ValidationCheck(
                    id = "aasa_json",
                    label = "Valid JSON",
                    status = CheckStatus.FAIL,
                    details = "AASA root must be a JSON object."
                )
            )
            return AasaValidationResult(
                url = activeUrl,
                usedRootFallback = usedRootFallback,
                httpStatus = response.statusCode,
                contentType = contentType,
                status = combineCheckStatuses(checks),
                checks = checks,
                testedPath = effectiveTestPath,
                rawJson = response.body
            )
        }

        val applinks = rootObj["applinks"] as? JsonObject
        val detailsElement = applinks?.get("details")
        if (applinks == null || (detailsElement !is JsonArray && detailsElement !is JsonObject)) {
            checks.add(
                ValidationCheck(
                    id = "aasa_applinks",
                    label = "AASA applinks.details",
                    status = CheckStatus.FAIL,
                    details = "Missing 'applinks.details' array or object in AASA JSON."
                )
            )
            return AasaValidationResult(
                url = activeUrl,
                usedRootFallback = usedRootFallback,
                httpStatus = response.statusCode,
                contentType = contentType,
                status = combineCheckStatuses(checks),
                checks = checks,
                testedPath = effectiveTestPath,
                rawJson = response.body
            )
        }

        when (detailsElement) {
            is JsonArray -> {
                for (item in detailsElement) {
                    val detailObj = item as? JsonObject ?: continue
                    val appIds = buildList {
                        (detailObj["appID"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.let(::add)
                        (detailObj["appIDs"] as? JsonArray)?.forEach { idEl ->
                            (idEl as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.let(::add)
                        }
                    }
                    val paths = (detailObj["paths"] as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull }
                        .orEmpty()
                    val components = (detailObj["components"] as? JsonArray)
                        ?.mapNotNull { parseComponentRule(it as? JsonObject) }
                        .orEmpty()
                    val entry = AasaAppDetail(
                        appIDs = appIds,
                        paths = paths,
                        components = components
                    )
                    apps.add(
                        if (effectiveTestPath != null) {
                            entry.copy(matchesTestedUrl = evaluateUrlMatch(entry, effectiveTestPath))
                        } else {
                            entry
                        }
                    )
                }
            }
            is JsonObject -> {
                // Support legacy iOS 9 dictionary-style `applinks.details: { "<TEAM>.<BUNDLE>": { "paths": [...] } }`
                for ((appId, value) in detailsElement) {
                    val detailObj = value as? JsonObject ?: continue
                    val paths = (detailObj["paths"] as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull }
                        .orEmpty()
                    val components = (detailObj["components"] as? JsonArray)
                        ?.mapNotNull { parseComponentRule(it as? JsonObject) }
                        .orEmpty()
                    val entry = AasaAppDetail(
                        appIDs = listOf(appId),
                        paths = paths,
                        components = components
                    )
                    apps.add(
                        if (effectiveTestPath != null) {
                            entry.copy(matchesTestedUrl = evaluateUrlMatch(entry, effectiveTestPath))
                        } else {
                            entry
                        }
                    )
                }
            }
            else -> Unit
        }

        checks.add(
            ValidationCheck(
                id = "aasa_applinks",
                label = "AASA applinks.details",
                status = if (apps.isNotEmpty()) CheckStatus.PASS else CheckStatus.WARN,
                details = if (apps.isNotEmpty()) {
                    "Parsed ${apps.size} app entry/entries."
                } else {
                    "applinks.details is empty."
                }
            )
        )

        val cleanBundleId = expectedBundleId?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanBundleId != null) {
            val bundleMatch = apps.any { app ->
                app.appIDs.any { id -> id == cleanBundleId || id.endsWith(".$cleanBundleId") }
            }
            checks.add(
                ValidationCheck(
                    id = "aasa_bundle_match",
                    label = "Bundle ID Match ($cleanBundleId)",
                    status = if (bundleMatch) CheckStatus.PASS else CheckStatus.FAIL,
                    details = if (bundleMatch) {
                        "Matched '$cleanBundleId' in AASA appIDs."
                    } else {
                        "Bundle ID '$cleanBundleId' not found in AASA appIDs."
                    }
                )
            )
        }

        if (effectiveTestPath != null) {
            val anyMatch = apps.any { it.matchesTestedUrl == true }
            checks.add(
                ValidationCheck(
                    id = "aasa_path_match",
                    label = "URL Rule Match ($effectiveTestPath)",
                    status = if (anyMatch) CheckStatus.PASS else CheckStatus.WARN,
                    details = if (anyMatch) {
                        "Path '$effectiveTestPath' matches Universal Link rule."
                    } else {
                        "Path '$effectiveTestPath' is excluded or does not match any Universal Link rule."
                    }
                )
            )
        }

        return AasaValidationResult(
            url = activeUrl,
            usedRootFallback = usedRootFallback,
            httpStatus = response.statusCode,
            contentType = contentType,
            status = combineCheckStatuses(checks),
            checks = checks,
            apps = apps,
            testedPath = effectiveTestPath,
            rawJson = response.body
        )
    }

    private suspend fun fetchAasa(url: String, timeoutMs: Long) =
        httpClient.request(
            method = "GET",
            url = url,
            headers = mapOf(
                "Accept" to "application/json",
                "User-Agent" to "DeepLinkTester-Diagnostics/3.0"
            ),
            followRedirects = false,
            timeoutMs = timeoutMs
        )

    private fun networkErrorResult(
        url: String,
        usedRootFallback: Boolean,
        testedPath: String?,
        error: String?
    ): AasaValidationResult = AasaValidationResult(
        url = url,
        usedRootFallback = usedRootFallback,
        status = CheckStatus.FAIL,
        checks = listOf(
            ValidationCheck(
                id = "aasa_reachable",
                label = "HTTPS Reachable",
                status = CheckStatus.FAIL,
                details = "Network error fetching $url: ${error ?: "unknown error"}"
            )
        ),
        testedPath = testedPath
    )

    private fun parseComponentRule(obj: JsonObject?): AasaComponentRule? {
        if (obj == null) return null
        val path = (obj["/"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        val queryObj = obj["?"] as? JsonObject
        val query = queryObj?.entries?.mapNotNull { (k, v) ->
            val str = (v as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            if (str != null) k to str else null
        }?.toMap()
        val fragment = (obj["#"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        val exclude = (obj["exclude"] as? JsonPrimitive)?.booleanOrNull ?: false
        val caseSensitive = (obj["caseSensitive"] as? JsonPrimitive)?.booleanOrNull ?: true
        val comment = (obj["comment"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        return AasaComponentRule(
            path = path,
            query = query,
            fragment = fragment,
            exclude = exclude,
            caseSensitive = caseSensitive,
            comment = comment
        )
    }

    companion object {
        fun evaluateUrlMatch(app: AasaAppDetail, testedUrlPath: String): Boolean {
            val normalizedInput = if (testedUrlPath.startsWith("http://", ignoreCase = true) ||
                testedUrlPath.startsWith("https://", ignoreCase = true)
            ) {
                testedUrlPath
            } else if (testedUrlPath.startsWith("/")) {
                "https://dummy.local$testedUrlPath"
            } else {
                "https://dummy.local/$testedUrlPath"
            }

            val parsedUri = try {
                URI(normalizedInput)
            } catch (_: Exception) {
                return false
            }

            val path = parsedUri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
            val queryParams = AttributionDecoder.extractQueryParams(normalizedInput)
            val fragment = parsedUri.rawFragment ?: ""

            if (app.components.isNotEmpty()) {
                for (comp in app.components) {
                    val caseSensitive = comp.caseSensitive
                    var matched = true

                    if (comp.path != null && !wildcardToRegex(comp.path, caseSensitive).matches(path)) {
                        matched = false
                    }

                    if (matched && comp.query != null) {
                        for ((qKey, qPattern) in comp.query) {
                            val actual = queryParams[qKey]
                            if (actual == null || !wildcardToRegex(qPattern, caseSensitive).matches(actual)) {
                                matched = false
                                break
                            }
                        }
                    }

                    if (matched && comp.fragment != null && !wildcardToRegex(comp.fragment, caseSensitive).matches(fragment)) {
                        matched = false
                    }

                    if (matched) {
                        return !comp.exclude
                    }
                }
                return false
            }

            for (rule in app.paths) {
                if (rule.startsWith("NOT ")) {
                    val excludedPattern = rule.removePrefix("NOT ").trim()
                    if (wildcardToRegex(excludedPattern, caseSensitive = true).matches(path)) {
                        return false
                    }
                } else if (wildcardToRegex(rule, caseSensitive = true).matches(path)) {
                    return true
                }
            }

            return false
        }

        internal fun wildcardToRegex(pattern: String, caseSensitive: Boolean = true): Regex {
            val sb = StringBuilder("^")
            for (ch in pattern) {
                when (ch) {
                    '*' -> sb.append(".*")
                    '?' -> sb.append('.')
                    else -> sb.append(Regex.escape(ch.toString()))
                }
            }
            sb.append('$')
            return if (caseSensitive) {
                Regex(sb.toString())
            } else {
                Regex(sb.toString(), RegexOption.IGNORE_CASE)
            }
        }
    }
}
