package com.simdea.deeplinktester.core.diagnostics

import com.simdea.deeplinktester.core.network.HttpInspectorClient
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class AssetLinksTarget(
    val packageName: String? = null,
    val sha256CertFingerprints: List<String> = emptyList(),
    val validFingerprints: Boolean = false,
    val relations: List<String> = emptyList()
)

@Serializable
data class AssetLinksValidationResult(
    val url: String,
    val httpStatus: Int? = null,
    val contentType: String? = null,
    val status: CheckStatus,
    val checks: List<ValidationCheck>,
    val targets: List<AssetLinksTarget> = emptyList(),
    val rawJson: String? = null
)

/**
 * Validates Android App Links `/.well-known/assetlinks.json` for a domain or URL.
 */
class AssetLinksValidator(
    private val httpClient: HttpInspectorClient,
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    suspend fun validate(
        domainOrUrl: String,
        expectedPackageName: String? = null,
        expectedSha256: String? = null,
        timeoutMs: Long = 10_000L
    ): AssetLinksValidationResult {
        val parsedDomain = DomainInputParser.parse(domainOrUrl)
        if (parsedDomain == null) {
            return AssetLinksValidationResult(
                url = domainOrUrl,
                status = CheckStatus.FAIL,
                checks = listOf(
                    ValidationCheck(
                        id = "assetlinks_domain",
                        label = "Valid Domain",
                        status = CheckStatus.FAIL,
                        details = "Invalid domain or HTTPS URL: '$domainOrUrl'."
                    )
                )
            )
        }

        val url = "https://${parsedDomain.host}/.well-known/assetlinks.json"
        val checks = mutableListOf<ValidationCheck>()
        val targets = mutableListOf<AssetLinksTarget>()

        val response = try {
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
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            checks.add(
                ValidationCheck(
                    id = "assetlinks_reachable",
                    label = "HTTPS Reachable",
                    status = CheckStatus.FAIL,
                    details = "Network error fetching $url: ${t.message ?: t::class.simpleName}"
                )
            )
            return AssetLinksValidationResult(
                url = url,
                status = CheckStatus.FAIL,
                checks = checks
            )
        }

        if (response.isNetworkError) {
            checks.add(
                ValidationCheck(
                    id = "assetlinks_reachable",
                    label = "HTTPS Reachable",
                    status = CheckStatus.FAIL,
                    details = "Network error fetching $url: ${response.error ?: "unknown error"}"
                )
            )
            return AssetLinksValidationResult(
                url = url,
                status = CheckStatus.FAIL,
                checks = checks
            )
        }

        if (response.statusCode in 300..399) {
            checks.add(
                ValidationCheck(
                    id = "assetlinks_reachable",
                    label = "HTTPS Reachable (No Redirects)",
                    status = CheckStatus.FAIL,
                    details = "Returned HTTP ${response.statusCode} redirect to ${response.location ?: "unknown"}. Android App Links verification requires direct HTTP 200 without redirects."
                )
            )
            return AssetLinksValidationResult(
                url = url,
                httpStatus = response.statusCode,
                contentType = response.contentType,
                status = CheckStatus.FAIL,
                checks = checks
            )
        }

        if (response.statusCode != 200) {
            checks.add(
                ValidationCheck(
                    id = "assetlinks_reachable",
                    label = "HTTPS Reachable",
                    status = CheckStatus.FAIL,
                    details = "Expected HTTP 200, received HTTP ${response.statusCode}."
                )
            )
            return AssetLinksValidationResult(
                url = url,
                httpStatus = response.statusCode,
                contentType = response.contentType,
                status = CheckStatus.FAIL,
                checks = checks
            )
        }

        checks.add(
            ValidationCheck(
                id = "assetlinks_reachable",
                label = "HTTPS Reachable",
                status = CheckStatus.PASS,
                details = "Returned HTTP 200 directly without redirects."
            )
        )

        val contentType = response.contentType
        if (contentType != null && contentType.contains("application/json", ignoreCase = true)) {
            checks.add(
                ValidationCheck(
                    id = "assetlinks_content_type",
                    label = "Content-Type",
                    status = CheckStatus.PASS,
                    details = "Content-Type is $contentType."
                )
            )
        } else {
            val isHtml = contentType?.contains("text/html", ignoreCase = true) == true
            checks.add(
                ValidationCheck(
                    id = "assetlinks_content_type",
                    label = "Content-Type",
                    status = if (isHtml) CheckStatus.FAIL else CheckStatus.WARN,
                    details = "Expected application/json, got '${contentType ?: "missing"}'."
                )
            )
        }

        val rootElement = try {
            json.parseToJsonElement(response.body)
        } catch (t: Throwable) {
            checks.add(
                ValidationCheck(
                    id = "assetlinks_json",
                    label = "Valid JSON Schema",
                    status = CheckStatus.FAIL,
                    details = "Invalid JSON body: ${t.message ?: "parse error"}"
                )
            )
            return AssetLinksValidationResult(
                url = url,
                httpStatus = response.statusCode,
                contentType = contentType,
                status = combineCheckStatuses(checks),
                checks = checks,
                rawJson = response.body
            )
        }

        if (rootElement !is JsonArray) {
            checks.add(
                ValidationCheck(
                    id = "assetlinks_json",
                    label = "Valid JSON Schema",
                    status = CheckStatus.FAIL,
                    details = "assetlinks.json root must be a JSON array of statement objects."
                )
            )
            return AssetLinksValidationResult(
                url = url,
                httpStatus = response.statusCode,
                contentType = contentType,
                status = combineCheckStatuses(checks),
                checks = checks,
                rawJson = response.body
            )
        }

        checks.add(
            ValidationCheck(
                id = "assetlinks_json",
                label = "Valid JSON Schema",
                status = CheckStatus.PASS,
                details = "Parsed ${rootElement.size} statement(s)."
            )
        )

        var hasHandleAllUrls = false
        var allFingerprintsValid = true

        for (stmt in rootElement) {
            val obj = stmt as? JsonObject ?: continue
            val relations = (obj["relation"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull }
                .orEmpty()
            if (HANDLE_ALL_URLS_RELATION in relations) {
                hasHandleAllUrls = true
            }

            val target = obj["target"] as? JsonObject ?: continue
            val namespace = target["namespace"]?.jsonPrimitive?.takeIf { it.isString }?.contentOrNull
            if (namespace == "android_app") {
                val pkg = target["package_name"]?.jsonPrimitive?.takeIf { it.isString }?.contentOrNull
                val fps = (target["sha256_cert_fingerprints"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull }
                    .orEmpty()
                val validFps = fps.isNotEmpty() && fps.all { SHA256_FINGERPRINT_REGEX.matches(it) }
                if (!validFps) {
                    allFingerprintsValid = false
                }
                targets.add(
                    AssetLinksTarget(
                        packageName = pkg,
                        sha256CertFingerprints = fps,
                        validFingerprints = validFps,
                        relations = relations
                    )
                )
            }
        }

        checks.add(
            ValidationCheck(
                id = "assetlinks_relation",
                label = "App Links Relation",
                status = if (hasHandleAllUrls) CheckStatus.PASS else CheckStatus.FAIL,
                details = if (hasHandleAllUrls) {
                    "Found '$HANDLE_ALL_URLS_RELATION'."
                } else {
                    "Missing '$HANDLE_ALL_URLS_RELATION' in statement relations."
                }
            )
        )

        if (targets.isEmpty()) {
            checks.add(
                ValidationCheck(
                    id = "assetlinks_targets",
                    label = "Android Targets",
                    status = CheckStatus.FAIL,
                    details = "No android_app targets found in assetlinks.json."
                )
            )
        } else {
            checks.add(
                ValidationCheck(
                    id = "assetlinks_targets",
                    label = "Android Targets & SHA-256 Format",
                    status = if (allFingerprintsValid) CheckStatus.PASS else CheckStatus.FAIL,
                    details = if (allFingerprintsValid) {
                        "Found ${targets.size} android_app target(s) with valid SHA-256 colon-separated hex fingerprints."
                    } else {
                        "One or more android_app targets have missing or malformed SHA-256 fingerprints (expected 32 colon-separated hex byte pairs)."
                    }
                )
            )
        }

        val cleanPkg = expectedPackageName?.trim()?.takeIf { it.isNotEmpty() }
        val cleanSha = expectedSha256?.trim()?.takeIf { it.isNotEmpty() }

        if (cleanPkg != null) {
            val matchingTargets = targets.filter { it.packageName == cleanPkg }
            checks.add(
                ValidationCheck(
                    id = "assetlinks_package_match",
                    label = "Package Match ($cleanPkg)",
                    status = if (matchingTargets.isNotEmpty()) CheckStatus.PASS else CheckStatus.FAIL,
                    details = if (matchingTargets.isNotEmpty()) {
                        "Found target matching package '$cleanPkg'."
                    } else {
                        val declared = targets.map { it.packageName ?: "<none>" }.joinToString(", ").ifEmpty { "none" }
                        "Package '$cleanPkg' not found. Declared packages: $declared."
                    }
                )
            )

            if (cleanSha != null && matchingTargets.isNotEmpty()) {
                val normalizedExpected = normalizeFingerprint(cleanSha)
                val fpMatch = matchingTargets.any { target ->
                    target.sha256CertFingerprints.any { normalizeFingerprint(it) == normalizedExpected }
                }
                checks.add(
                    ValidationCheck(
                        id = "assetlinks_sha256_match",
                        label = "SHA-256 Fingerprint Match",
                        status = if (fpMatch) CheckStatus.PASS else CheckStatus.FAIL,
                        details = if (fpMatch) {
                            "Fingerprint $normalizedExpected matches '$cleanPkg'."
                        } else {
                            "Expected fingerprint $normalizedExpected not found for '$cleanPkg'."
                        }
                    )
                )
            }
        } else if (cleanSha != null) {
            val normalizedExpected = normalizeFingerprint(cleanSha)
            val fpMatch = targets.any { target ->
                target.sha256CertFingerprints.any { normalizeFingerprint(it) == normalizedExpected }
            }
            checks.add(
                ValidationCheck(
                    id = "assetlinks_sha256_match",
                    label = "SHA-256 Fingerprint Match",
                    status = if (fpMatch) CheckStatus.PASS else CheckStatus.FAIL,
                    details = if (fpMatch) {
                        "Fingerprint $normalizedExpected found in assetlinks.json."
                    } else {
                        "Fingerprint $normalizedExpected not found in any android_app target."
                    }
                )
            )
        }

        return AssetLinksValidationResult(
            url = url,
            httpStatus = response.statusCode,
            contentType = contentType,
            status = combineCheckStatuses(checks),
            checks = checks,
            targets = targets,
            rawJson = response.body
        )
    }

    companion object {
        const val HANDLE_ALL_URLS_RELATION = "delegate_permission/common.handle_all_urls"
        private val SHA256_FINGERPRINT_REGEX = Regex("""^([0-9A-Fa-f]{2}:){31}[0-9A-Fa-f]{2}$""")
        private val HEX_64_REGEX = Regex("""^[0-9A-F]{64}$""")

        fun normalizeFingerprint(raw: String): String {
            val cleaned = raw.trim().replace(":", "").replace("-", "").uppercase()
            return if (HEX_64_REGEX.matches(cleaned)) {
                cleaned.chunked(2).joinToString(":")
            } else {
                raw.trim().uppercase()
            }
        }
    }
}
