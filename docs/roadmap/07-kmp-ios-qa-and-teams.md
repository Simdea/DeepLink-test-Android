# Step 7 (`v3.2` Scale): KMP / iOS Companion App, Batch QA Runner & Team Workspaces

**Goal:** Unlock full cross-platform mobile teams and B2B recurring revenue (`$12–$19/seat/mo`) by promoting `:core` to **Kotlin Multiplatform (KMP)**, shipping the **iOS Companion App**, adding a **Batch QA Release Runner**, and launching **Team Workspaces + Shareable Web QR Test Sheets**.

**Prerequisites:** [Step 3 — App Links & AASA](03-applinks-aasa-and-redirect-tracer.md), [Step 5 — Billing & Cloud Sync](05-monetization-billing-and-cloud-sync.md), [Step 6 — MCP Server & CLI](06-mcp-server-and-cli.md)

---

## 1. Why This Unlocks B2B / Team Budgets

Almost every mobile product team ships **both Android and iOS**, and every growth/marketing campaign link must work across **both** App Links (`assetlinks.json`) and Universal Links (`apple-app-site-association`). By sharing `:core` via KMP and adding Team Workspaces + Web QR Test Sheets:
- QA teams test an entire release checklist on Android + iOS from one shared suite and export a single Pass/Fail report.
- Marketing managers open a web link, scan a QR sheet on their iPhone or Android test device, and verify UTMs before hitting "Send" on a campaign.
- Companies happily pay **\$12–\$19/seat/month** on a corporate card.

---

## 2. Step-by-Step Implementation Plan

### Phase 7.1 — Promote `:core` to Kotlin Multiplatform (KMP)
Because Step 0 kept `:core` free of `android.*` imports, this conversion is straightforward:
1. Update `core/build.gradle.kts` from `kotlin("jvm")` to `kotlin("multiplatform")`:
   - Targets: `androidTarget()`, `jvm()` (desktop/CLI tests), `iosArm64()`, `iosSimulatorArm64()`, `iosX64()`.
   - Dependencies in `commonMain`: `kotlinx-serialization-json`, `kotlinx-coroutines-core`, `kotlinx-datetime`, `ktor-client-core`.
   - `androidMain`: `ktor-client-okhttp`; `iosMain`: `ktor-client-darwin`.
2. Export `:core` as an XCFramework (`assembleCoreXCFramework`) for Xcode consumption.

### Phase 7.2 — iOS Companion App (`iosApp/`)
Build a clean native **SwiftUI** app (or Compose Multiplatform UI) backed by `:core`:
- **Deep Link & Universal Link Launcher:** Launch custom URL schemes & `https://` Universal Links via `UIApplication.shared.open`, plus pasteboard & QR scanner (`AVFoundation` / `VisionKit`).
- **Diagnostics:** Reuses `:core`'s `RedirectTracer`, `AttributionDecoder`, `AasaValidator`, and `AssetLinksValidator` identically to Android.
- **Sync & Billing:**
  - Firebase iOS SDK (Auth + Firestore) syncing the exact same collections & environments as Android.
  - **StoreKit 2** (`supporter_ad_free`, `pro_monthly`, `pro_annual`) verified via a new `verifyApplePurchase` Cloud Function writing to the same `users/{uid}/entitlement` document — giving users **cross-platform Pro entitlements** across Android and iOS!

### Phase 7.3 — Batch QA Test Runner (Android + iOS)
Add a **"Run QA Suite"** mode inside `CollectionDetailsScreen.kt` (and iOS equivalent):
1. Sequential runner stepping through every link in a Collection under the selected Environment (`Staging` / `Production`).
2. For each link:
   - Tap **Launch** -> return to DeepLink Tester -> mark **Pass**, **Fail**, or **Blocked** with optional notes & screenshot attachment (local URI).
3. Persist `QaTestRun` + `QaTestItemResult` in Room (and Firestore for Pro/Team).
4. **One-tap Export Report:** Generate a clean **Markdown** (ready to paste into GitHub PRs / Jira / Linear), **JSON**, or **CSV** QA report including device OS, app version, environment name, pass rate, and failure diagnostics.

### Phase 7.4 — Team Workspaces & Web Companion (`web/`)
1. **Firestore Team Model:**
   - `workspaces/{workspaceId}` (`name`, `plan`, `seatLimit`, `ownerUid`)
   - `workspaces/{workspaceId}/members/{uid}` (`role`: `OWNER`, `EDITOR`, `TESTER`)
   - `workspaces/{workspaceId}/collections/...`, `environments/...`, `testRuns/...`
   - Update `firestore.rules` (via `firestore-rules-author` subagent) to enforce role-based access control cleanly.
2. **Lightweight Web Dashboard (`web/` on Firebase Hosting):**
   - Built with modern lightweight web stack (e.g., Next.js/Vite + Firebase JS SDK) hosted on Firebase Hosting.
   - **Team Collection & Environment Editor:** Manage shared suites in a browser without typing on a phone keyboard.
   - **Shareable QA & Marketing QR Test Sheets:** Generate a single shareable URL (`/sheet/{workspaceId}/{collectionId}`) displaying scannable QR codes for every link in a campaign or release suite + deep-link button *"Open directly in DeepLink Tester"* (drives organic mobile installs from teammates!).
   - **Stripe B2B Billing Integration:** Cloud Functions + Stripe Checkout/Customer Portal for per-seat Team billing (`$12–$19/seat/mo` with annual discount), syncing seat entitlements directly into Firestore alongside Play Billing & StoreKit.

---

## 3. Verification Checklist

- [ ] `:core` KMP build passes `./gradlew :core:testDebugUnitTest :core:jvmTest :core:linkDebugFrameworkIosSimulatorArm64` (on macOS/CI runner).
- [ ] iOS & Android apps sync the same collection + environment bidirectionally via Firestore without schema mismatch.
- [ ] Batch QA Runner completes a multi-link test run and exports valid Markdown + JSON reports.
- [ ] Web QR Test Sheet renders QR codes accurately and deep-links into the Android/iOS DeepLink Tester app.
- [ ] Stripe Team webhook updates `workspaces/{workspaceId}` seat entitlements and Firestore rules enforce member RBAC.

---

**Navigation:** [Previous: Step 6](06-mcp-server-and-cli.md) | [Back to Roadmap](../../ROADMAP.md)
