# DeepLink Tester — AI-Era Product & Monetization Roadmap

**Vision:** Evolve **DeepLink Tester** (`com.simdea.deeplinktester`) from a local URI launcher (v2.0) into the **"Postman + AI Debugger for Deep Links, App Links & Universal Links"** — serving solo Android developers, Mobile Dev/QA teams, Growth/Marketing teams, and AI coding agents.

---

## 1. Why DeepLink Tester Wins in the AI Era

In the AI era, running a single `adb shell am start -a android.intent.action.VIEW -d ...` is trivial for coding agents and developers. A bare URI launcher is now a commodity.

What developers, QA engineers, marketing teams, and AI agents *actually* struggle with is everything around the link:
1. **Why did it fail on a real device?** (`assetlinks.json` SHA-256 mismatches, iOS `apple-app-site-association` path rules, missing intent flags/extras, broken HTTP 301/302 redirect chains, dropped attribution parameters).
2. **Environment & Suite Management:** Repeating manual edits for Dev / Staging / Production hosts, tokens, and IDs across teams.
3. **Marketing & Attribution Opacity:** Unwrapping deeply nested Branch, AppsFlyer OneLink, Adjust, and UTM campaign URLs and verifying QR codes before launch.
4. **AI Agent Verification Gap:** Coding agents like Antigravity, Cursor, and Claude Code need a standardized schema (`deeplink-collection.json` v2) and an MCP/CLI bridge to launch, inspect, and verify deep links on real phones.

---

## 2. Open-Source & Monetization Strategy

DeepLink Tester follows an **open-source + hosted Cloud/AI/Team SaaS** model (similar to **Bruno** and **Bitwarden**):
- **Stay fully open-source (MIT / AGPL):** Preserves developer trust, GitHub stars, community contributions, and organic search discovery.
- **Never paywall basic local UI:** All local URI editing, Intent Lab, Environments, local `assetlinks.json`/AASA checks, and Bring-Your-Own-Key (BYOK) AI remain free and open-source.
- **Monetize convenience, zero-config AI, and hosted infrastructure:** Ad removal, managed zero-config Cloud AI, multi-device Firestore sync, scheduled domain link monitoring, and hosted wireless MCP relay.

### Pricing & Tier Ladder

| Tier | Pricing | Billing Stack | Target Persona | Included Capabilities |
| :--- | :--- | :--- | :--- | :--- |
| **Free (OSS + Ads)** | **\$0** (AdMob banner) | AdMob | Solo devs, evaluators, OSS contributors | Full Intent Lab, Environments (`{{vars}}`), QR scanner, History & Collections, local `assetlinks.json` + AASA validator, Redirect & Attribution tracer, BYOK AI (own API key) + optional on-device Gemini Nano (where supported). |
| **Supporter / Ad-Free** | **\$7.99–\$12.99** one-time IAP | Google Play Billing (`INAPP`) | Subscription-averse solo devs | Permanently removes `BannerAd` + Supporter badge. |
| **Pro (Cloud & AI)** | **\$4.99/mo** or **\$39.99/yr** | Google Play Billing (`SUBS`) + StoreKit 2 (v3.2) | Power devs, QA engineers, mobile leads | Ad-free + **Zero-config Managed Cloud AI** (Firebase AI Logic + App Check), **Cloud Sync** across devices (Firestore), AI Failure Diagnostics, AI Test Suite Generator, Marketing Link Auditor, **Scheduled Link Health Monitors** (alerts when deploys break `assetlinks.json`/AASA). |
| **Team (v3.2+)** | **\$12–\$19 / seat / mo** | Stripe (Web) + Play/StoreKit sync | Mobile Dev, QA & Growth/Marketing teams | Shared Firestore workspaces with RBAC, **Shareable QA & Marketing QR Test Sheets**, Batch QA Release Reports, **Hosted Wireless MCP Relay** for remote QA devices & CI. |

### Unit Economics & Abuse Protection
- **AI Marginal Cost:** Using **Firebase AI Logic** (Gemini Flash) with structured JSON outputs + optional on-device **Gemini Nano** offload keeps per-Pro-user AI cost under ~\$0.15–\$0.30/month (~90%+ gross margin after Play's 15% small-business fee).
- **Fork Protection:** All managed cloud endpoints (Firebase AI Logic, Firestore Pro Sync, Scheduled Monitors, Wireless MCP Relay) require **Firebase App Check** (Play Integrity in release) + server-verified Play Billing purchase tokens via Cloud Functions.

---

## 3. Core Architecture Principles

1. **KMP-Ready `:core` Module First:** Isolate URI/variable substitution, `adb` command parsing/serialization, `deeplink-collection.json` v2 codec, HTTP redirect tracing, `assetlinks.json`/AASA validation, attribution decoding, and AI prompt contracts inside a pure-Kotlin `:core` module with zero Android imports. This unlocks the v3.2 iOS Companion App without rewriting business logic.
2. **Google Play Policy Compliance:** Never request restricted `QUERY_ALL_PACKAGES`. Use targeted `<queries>` (`ACTION_VIEW` + `CATEGORY_BROWSABLE` + `https`/`http`) for local intent resolution hints and HTTP inspection for domain diagnostics.
3. **Firebase-Native Serverless Backend:** Leverage the existing Firebase setup (`com.google.gms.google-services`, Crashlytics, Analytics) and expand with Firebase AI Logic, App Check, Auth, Firestore, Cloud Functions, and Cloud Scheduler — avoiding heavy custom server maintenance.
4. **One Universal Collection Schema (`deeplink-collection.json` v2):** Shared identically across the Android app, the open-source MCP server & CLI (`npx deeplink-tester-mcp`), the iOS app, and the Team web dashboard.

---

## 4. Roadmap Dependency Graph

```mermaid
flowchart LR
    S0["Step 0 (v2.1): Foundation, Tech Debt & :core Module"] --> S1["Step 1 (v3.0): Intent Lab & ADB Bridge"]
    S0 --> S2["Step 2 (v3.0): Environments & Collections 2.0"]
    S0 --> S3["Step 3 (v3.0): App Links, AASA & Redirect Tracer"]
    S1 --> S4["Step 4 (v3.0): AI Copilot (Diagnostics & Suite Gen)"]
    S2 --> S4
    S3 --> S4
    S2 --> S5["Step 5 (v3.0): Play Billing, Auth & Cloud Sync"]
    S4 --> S5
    S1 --> S6["Step 6 (v3.1): Open-Source MCP Server & CLI"]
    S2 --> S6
    S3 --> S6
    S5 --> S6
    S3 --> S7["Step 7 (v3.2): KMP iOS App, QA Runner & Teams"]
    S5 --> S7
    S6 --> S7
```

---

## 5. Step-by-Step Development Plans

Each milestone below links to a dedicated, actionable engineering plan containing exact file paths, data models, architecture decisions, and verification steps.

| Step | Target Release | Focus | Detailed Development Plan |
| :--- | :--- | :--- | :--- |
| **Step 0** | `v2.1` (Prep) | Fix v2.0 tech debt (release signing bug, export/import mismatch, KSP migration, AdMob debug safety) and extract pure-Kotlin `:core` module | [00 — Foundation, Tech Debt & `:core` Module](docs/roadmap/00-foundation-and-core-module.md) |
| **Step 1** | `v3.0` (Wedge A) | Full Intent Lab (action, categories, flags, target package, typed extras) + bidirectional `adb shell am start` codec + Play-safe resolver preview | [01 — Intent Lab & ADB Bridge](docs/roadmap/01-intent-lab-and-adb.md) |
| **Step 2** | `v3.0` (Wedge A) | Dev/Staging/Prod Environments, `{{variable}}` template engine, secret redaction, and `deeplink-collection.json` v2 import/export | [02 — Environments, Variables & Collections 2.0](docs/roadmap/02-environments-and-collections-v2.md) |
| **Step 3** | `v3.0` (Wedge A) | HTTP Redirect Chain Tracer, UTM/Branch/AppsFlyer/Adjust decoder, Android `assetlinks.json` validator & iOS `apple-app-site-association` validator | [03 — App Links, AASA & Redirect Tracer](docs/roadmap/03-applinks-aasa-and-redirect-tracer.md) |
| **Step 4** | `v3.0` (Wedge A) | AI Copilot: "Why did this fail?" diagnostics, AI Test Suite Generator, Marketing Link Auditor (Firebase AI Logic + App Check + BYOK + Gemini Nano offload) | [04 — AI Copilot](docs/roadmap/04-ai-copilot.md) |
| **Step 5** | `v3.0` (Launch) | Google Play Billing (`supporter_ad_free`, `pro_monthly`, `pro_annual`), server-side receipt verification, conditional AdMob gating, Firebase Auth, Firestore Sync & Scheduled Monitors | [05 — Monetization, Auth & Pro Cloud Sync](docs/roadmap/05-monetization-billing-and-cloud-sync.md) |
| **Step 6** | `v3.1` (Growth) | Open-source `npx deeplink-tester-mcp` & CLI for Cursor/Claude/Antigravity, manifest auto-extraction, LAN pairing & Pro Wireless Cloud Relay | [06 — Open-Source MCP Server & CLI Companion](docs/roadmap/06-mcp-server-and-cli.md) |
| **Step 7** | `v3.2` (Scale) | Promote `:core` to Kotlin Multiplatform (KMP), ship iOS Companion App, Batch QA Release Runner & Team Workspaces + Web QR Test Sheets | [07 — KMP / iOS App, Batch QA Runner & Team Workspaces](docs/roadmap/07-kmp-ios-qa-and-teams.md) |

---

## 6. How to Execute This Roadmap

1. **Work sequentially through Step 0 first.** Step 0 fixes active bugs in `app/build.gradle.kts`, `AppDatabase.kt`, `BannerAd.kt`, and `MainActivity.kt` while establishing `:core` so every subsequent step stays clean and KMP-ready.
2. **Steps 1, 2, and 3 can be developed in parallel** once Step 0 is merged, since all three build independently on `:core` and Room migrations should simply be numbered sequentially (`v3 -> v4 -> v5`).
3. **Steps 4 and 5 complete the `v3.0` commercial release.** Ship `v3.0` to a Play Store closed/open test track using license testers before starting `v3.1`.
4. **Steps 6 and 7 expand distribution and B2B ACV** via AI developer tooling (`deeplink-tester-mcp`), cross-platform iOS parity, and Team seats.
