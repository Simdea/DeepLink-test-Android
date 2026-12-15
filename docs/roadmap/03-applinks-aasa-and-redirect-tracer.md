# Step 3 (`v3.0`): App Links (`assetlinks.json`), Universal Links (AASA) & Redirect/Attribution Tracer

**Goal:** Turn DeepLink Tester into a true diagnostic debugger by tracing HTTP redirect chains, decoding marketing/attribution parameters, and validating Android `assetlinks.json` and iOS `apple-app-site-association` (AASA) files directly in the app.

**Prerequisites:** [Step 0 — Foundation & `:core` Module](00-foundation-and-core-module.md)  
**Next Step:** [Step 4 — AI Copilot](04-ai-copilot.md)

---

## 1. Why This Matters

When an `https://` link opens Chrome instead of the native app — or drops campaign tracking halfway through a redirect — developers and growth teams lose hours guessing whether the bug is:
- An HTTP `302` redirect losing query parameters
- A CDN serving `/.well-known/assetlinks.json` as `text/plain` or behind a `301` redirect (which Android App Links verification rejects!)
- A missing SHA-256 certificate fingerprint (e.g., Play App Signing vs local debug keystore)
- A malformed Branch / AppsFlyer / Adjust / UTM wrapper URL

Every check below runs **without** restricted Android permissions (100% Google Play Policy safe) and lives primarily inside `:core` so it can be reused by the **MCP/CLI** (Step 6) and **iOS app** (Step 7).

---

## 2. Architecture in `:core`

### 2.1 `HttpInspectorClient` Interface (`core/.../network/HttpInspectorClient.kt`)
Define a small, engine-agnostic HTTP contract in `:core`:
```kotlin
interface HttpInspectorClient {
    suspend fun request(
        method: String = "GET",
        url: String,
        headers: Map<String, String> = emptyMap(),
        followRedirects: Boolean = false,
        timeoutMs: Long = 10_000
    ): HttpResponseSnapshot
}
```
- In `:app`, implement this with **Ktor Client (`ktor-client-okhttp`)** (later in Step 7, iOS uses `ktor-client-darwin` and JVM CLI uses `ktor-client-cio`).
- Add `<uses-permission android:name="android.permission.INTERNET" />` explicitly in `app/src/main/AndroidManifest.xml`.

### 2.2 Redirect Chain Tracer (`core/.../diagnostics/RedirectTracer.kt`)
- Performs manual hop-by-hop traversal (`followRedirects = false`, max 12 hops) with selectable `User-Agent` presets:
  - **Android Mobile** (default), **iOS Safari**, **Desktop Chrome**, **Googlebot / Link Preview**
- Captures per hop:
  - Hop index, request URL, HTTP status code (`200`, `301`, `302`, `307`, `308`, `4xx`, `5xx`), `Location` header, `Content-Type`, latency (ms), and TLS/DNS error details.
- Detects:
  - Redirect loops (revisited URL)
  - HTTPS -> HTTP downgrade hops
  - HTML `<meta http-equiv="refresh">` or common JS redirect hints when status is `200` with `text/html`.
  - Custom-scheme handoff (`Location: myapp://...`) where HTTP stops and hands off to the OS.

### 2.3 Attribution & Marketing Link Decoder (`core/.../diagnostics/AttributionDecoder.kt`)
Pure-Kotlin parser extracting structured insights from any URL (and every hop in a redirect chain):
- **Standard UTM:** `utm_source`, `utm_medium`, `utm_campaign`, `utm_term`, `utm_content`, `utm_id`
- **Branch.io:** `$deeplink_path`, `$android_url`, `$ios_url`, `$fallback_url`, `~campaign`, `~channel`, `~feature`
- **AppsFlyer / OneLink:** `pid`, `c`, `af_dp`, `deep_link_value`, `deep_link_sub1..10`, `af_android_url`, `af_ios_url`
- **Adjust:** `adj_t`, `adj_campaign`, `adj_adgroup`, `adj_creative`, `adj_deep_link`, `adj_redirect`
- **Firebase / Generic Wrappers:** recursive URL-decoding of nested `link=`, `redirect_uri=`, `url=`, `continue=` parameters (up to 3 levels deep) + flagging double-encoded query strings.

### 2.4 Android App Links Validator (`core/.../diagnostics/AssetLinksValidator.kt`)
Given a domain (from an `https://` URI):
1. Fetch `https://<host>/.well-known/assetlinks.json` (with `followRedirects = false`).
2. Run deterministic checks (`CheckStatus`: `PASS`, `WARN`, `FAIL`):
   - **HTTPS Reachable:** Status `200` (if `301/302`, flag `FAIL` — Android `IntentFilterVerifier` requires direct `200` without redirects).
   - **Content-Type:** `application/json` (warn/fail if `text/html` or missing).
   - **Valid JSON Schema:** Array of statement objects.
   - **Relation Present:** Contains `"delegate_permission/common.handle_all_urls"`.
   - **Android Targets:** Extracts every `android_app` target (`package_name` + `sha256_cert_fingerprints`), validates SHA-256 hex format (`32` colon-separated byte pairs), and optionally compares against a user-supplied expected package/SHA-256.

### 2.5 iOS Universal Links Validator (`core/.../diagnostics/AasaValidator.kt`)
Given the same domain (vital for cross-platform mobile & marketing teams):
1. Fetch `https://<host>/.well-known/apple-app-site-association` (fallback to `https://<host>/apple-app-site-association` if `404`).
2. Validate HTTP `200`, JSON parsing, and `applinks` object structure:
   - Supports modern iOS `components` syntax (`/?`, `/#`, `exclude`, `caseSensitive`) and legacy `paths` syntax (`*`, `NOT /...`).
   - Evaluates the currently tested URL path + query against each app entry to report **"Matches Universal Link rule"** vs **"Excluded / No matching rule"**.

---

## 3. Android UI Implementation (`DiagnosticsScreen.kt`)

1. Add an **"Inspect"** action button next to *"Launch Deeplink"* in `TesterScreen.kt` and `DetailsScreen.kt` (plus an item menu action in `HistoryScreen.kt`).
2. Create `ui/diagnostics/DiagnosticsScreen.kt` & `DiagnosticsViewModel.kt` with 3 clean tabs:
   - **Redirects:** Visual hop-by-hop timeline (status badge, domain, latency, diff of query params added/dropped between hops, User-Agent selector).
   - **Attribution:** Decoded UTM / Branch / AppsFlyer / Adjust / nested URL breakdown with one-tap "Open inner `af_dp` / `$deeplink_path` in Tester".
   - **App Links & AASA:** Side-by-side status cards (`Android assetlinks.json` and `iOS AASA`) with green/amber/red checklist items, extracted package names + SHA-256 fingerprints, and an expandable raw JSON viewer.
3. Add a **"Explain / Fix with AI"** CTA button on any warning/failure card (wired in Step 4).

---

## 4. Verification Checklist

- [ ] `:core` unit tests with fake `HttpInspectorClient`:
  - Multi-hop redirect chain (`301 -> 302 -> myapp://`) + redirect loop detection + HTML meta-refresh detection
  - `assetlinks.json` pass, redirect fail, malformed SHA-256 fail, non-JSON fail
  - `apple-app-site-association` modern `components` matching, `NOT` exclusion rules, and root fallback
  - Attribution decoder across UTM, Branch, AppsFlyer OneLink, Adjust, and double-encoded nested URLs
- [ ] `:app` integration test against real/local mock server verifying Ktor `OkHttp` engine + `DiagnosticsViewModel` state transitions.

---

**Navigation:** [Previous: Step 2](02-environments-and-collections-v2.md) | [Back to Roadmap](../../ROADMAP.md) | [Next: Step 4 — AI Copilot](04-ai-copilot.md)
