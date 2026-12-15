# Step 4 (`v3.0`): AI Copilot — Diagnostics, Test Suite Generator & Link Auditor

**Goal:** Deliver high-value AI workflows that actually solve developer, QA, and marketing pain — powered by **Firebase AI Logic + App Check** for Pro users, **BYOK** for free OSS users, and optional **on-device Gemini Nano** offload on supported devices.

**Prerequisites:** [Step 1 — Intent Lab](01-intent-lab-and-adb.md), [Step 2 — Environments](02-environments-and-collections-v2.md), [Step 3 — App Links & Redirect Tracer](03-applinks-aasa-and-redirect-tracer.md)  
**Next Step:** [Step 5 — Monetization, Auth & Pro Cloud Sync](05-monetization-billing-and-cloud-sync.md)

---

## 1. Strategic AI Design (Value + Margin)

Generic "chat with an AI" inside a utility app feels bolted-on and loses to ChatGPT/Claude. DeepLink Tester's AI Copilot wins because it has **live device & network context** (`LaunchResult`, `IntentConfig`, `RedirectChain`, `assetlinks.json`, `AASA`, `AttributionBreakdown`) and outputs **structured, actionable artifacts** directly into the app:

1. **"Why Didn't This Work?" Failure Diagnostics** — turns cryptic `ActivityNotFoundException` or browser-fallback behavior into exact `AndroidManifest.xml` / `assetlinks.json` / `AASA` / Nginx-redirect fixes.
2. **AI Test Suite & Edge-Case Generator** — turns an `<intent-filter>` XML snippet, URL pattern, or plain-English spec into a runnable Collection with edge cases.
3. **Marketing & Attribution Link Auditor** — explains complex Branch/AppsFlyer/Adjust/UTM links and catches dropped tracking params or broken fallbacks before a campaign launches.

---

## 2. Multi-Provider AI Architecture (`:core` + `:app`)

### 2.1 `:core` Contracts (`core/.../ai/AiCopilotService.kt`)
Define structured request/response models using `kotlinx.serialization`:
```kotlin
interface AiCopilotService {
    suspend fun diagnoseFailure(context: DiagnosticContext): Result<DiagnosticExplanation>
    suspend fun generateTestSuite(input: TestSuiteGenerationInput): Result<GeneratedTestSuite>
    suspend fun auditAttributionLink(report: AttributionAuditInput): Result<AttributionAuditReport>
}
```
- `DiagnosticExplanation`: `summary`, `probableRootCauses: List<RootCause>`, `recommendedFixes: List<CodeFixSnippet(title, language, code)>`, `verificationSteps: List<String>`
- `GeneratedTestSuite`: `suggestedCollectionName`, `cases: List<GeneratedTestCase(title, uri, intentConfig, rationale, category)>` (`HAPPY_PATH`, `EDGE_CASE`, `SECURITY_FUZZ`, `ATTRIBUTION`)
- `AttributionAuditReport`: `plainEnglishSummary`, `warnings: List<AuditWarning>`, `droppedParamsAcrossHops: List<String>`

### 2.2 Three Clean Provider Implementations in `:app`
1. **`FirebaseAiProvider` (Pro Tier — Zero-Config Cloud AI):**
   - Uses **Firebase AI Logic** (`com.google.firebase:firebase-ai`) with `gemini-2.5-flash` (or latest fast Flash model) and structured JSON `Schema` response constraints.
   - Protected by **Firebase App Check** (`PlayIntegrityAppCheckProviderFactory` in release, `DebugAppCheckProviderFactory` in debug) so OSS clones/forks cannot abuse your Firebase project quota.
   - Enforces Pro entitlement + monthly quota tracking (wired in Step 5).
2. **`GeminiNanoProvider` (Optional Free On-Device Offload):**
   - Uses Android **ML Kit GenAI Prompt API** (`mlkit-genai-prompt`) with runtime availability checks (`FeatureStatus.AVAILABLE` / `DOWNLOADABLE`).
   - Can handle lightweight tasks (e.g., summarizing a redirect trace or explaining UTM parameters) completely offline at **$0 API cost**.
   - Gracefully hidden or falls back to BYOK / Managed Cloud AI on older devices and emulators (`minSdk = 27`).
3. **`ByokAiProvider` (Free OSS Tier):**
   - Allows open-source & free users to paste their own Gemini or OpenAI-compatible API key in `SettingsScreen -> AI Provider`.
   - Stored strictly on-device using Android Keystore-backed `EncryptedSharedPreferences` / DataStore encryption — never included in JSON exports or Firestore sync.

### 2.3 `AiRouter`
Selects the active provider based on user preference and entitlement:
- `Pro` user -> Managed `FirebaseAiProvider` (or `GeminiNanoProvider` when user opts into *"Prefer on-device when offline"*).
- `Free / Supporter` user -> `ByokAiProvider` if a key is configured, or `GeminiNanoProvider` for supported lightweight tasks, otherwise shows a clean prompt offering **"Add your own API key (Free)"** or **"Unlock Managed Cloud AI with Pro"**.

---

## 3. Privacy & Security Guardrails (Mandatory)

1. **Automatic Secret Redaction:** Before constructing any `DiagnosticContext` or `AttributionAuditInput`, pass URIs and Intent extras through `TemplateResolver.redactSecrets(...)` from Step 2 so `isSecret` values (`auth_token`, API keys, session IDs) are replaced with `{{SECRET_REDACTED}}`.
2. **Explicit Cloud Disclosure:** First time a user triggers Cloud AI, display a concise consent/notice dialog explaining that the redacted URI and diagnostic headers are sent to Gemini via Firebase AI Logic (never raw local history or secret environment variables).
3. **Output Validation:** Always parse generated test URIs through `UriValidator` and `AdbCommandCodec` before displaying or saving them to Room.

---

## 4. UI Integration Points

1. **`DiagnosticsScreen` ("Explain / Fix with AI" Button):**
   - Renders an expandable `AiDiagnosisCard` showing root-cause bullets, severity badges, and copyable XML/JSON fix snippets (`AndroidManifest.xml`, `assetlinks.json`, `AASA`).
2. **`CollectionsScreen` ("Generate Suite with AI" FAB / Action):**
   - Opens `AiSuiteGeneratorSheet` with 3 input tabs: **Paste `<intent-filter>` XML**, **URL Pattern**, or **Prompt** (e.g., *"e-commerce checkout + OAuth callback + malformed edge cases"*).
   - Displays a checklist preview where users can uncheck/edit generated links and tap **"Save to Collection"**.
3. **`TesterScreen` / `DetailsScreen` ("Audit Link" Action):**
   - Summarizes nested marketing links in plain English and highlights dropped parameters or broken fallback behavior.

---

## 5. Verification Checklist

- [ ] `:core` unit tests for prompt builders, JSON response deserialization, and mandatory `isSecret` redaction before prompt assembly.
- [ ] `:app` unit tests for `AiRouter` fallback behavior (Pro -> Firebase AI, Free + Key -> BYOK, Free + No Key -> Nano if available else upgrade/BYOK sheet).
- [ ] Instrumented/UI test with a fake `AiCopilotService` verifying `AiSuiteGeneratorSheet` saves selected test cases into Room accurately.
- [ ] Verify Firebase App Check debug token works end-to-end on emulator/device with `FirebaseAiProvider`.

---

**Navigation:** [Previous: Step 3](03-applinks-aasa-and-redirect-tracer.md) | [Back to Roadmap](../../ROADMAP.md) | [Next: Step 5 — Monetization, Auth & Pro Cloud Sync](05-monetization-billing-and-cloud-sync.md)
