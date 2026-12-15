# Step 5 (`v3.0` Launch): Monetization (Play Billing), Auth & Pro Cloud Sync

**Goal:** Ship reliable, non-intrusive monetization via **Google Play Billing Library**, gate AdMob cleanly for paid users, verify entitlements server-side with Firebase Cloud Functions, and deliver **Firestore Cloud Sync** + **Scheduled Link Health Monitors** for Pro subscribers.

**Prerequisites:** [Step 2 — Environments](02-environments-and-collections-v2.md), [Step 4 — AI Copilot](04-ai-copilot.md)  
**Next Step:** [Step 6 — Open-Source MCP Server & CLI Companion](06-mcp-server-and-cli.md)

---

## 1. Product SKUs & Entitlement Model

Using **Google Play Billing Library (`com.android.billingclient:billing-ktx`)** directly (no third-party billing SDK in `v3.0`):

| SKU ID | Play Type | Suggested Price | Entitlement Granted |
| :--- | :--- | :--- | :--- |
| `supporter_ad_free` | `INAPP` (One-time) | \$7.99 – \$12.99 | `SUPPORTER`: Permanently removes `BannerAd` + Supporter badge. |
| `pro_monthly` | `SUBS` (Monthly) | \$4.99 / mo | `PRO`: Ad-free + Managed Cloud AI + Firestore Sync + Scheduled Monitors (7-day trial offer). |
| `pro_annual` | `SUBS` (Yearly) | \$39.99 / yr (~33% off) | `PRO`: Same as `pro_monthly` (7-day trial offer). |

```kotlin
enum class EntitlementTier { FREE, SUPPORTER, PRO, TEAM }

data class EntitlementState(
    val tier: EntitlementTier,
    val isAdFree: Boolean,
    val hasManagedAi: Boolean,
    val hasCloudSync: Boolean,
    val aiMonthlyQuotaUsed: Int = 0,
    val aiMonthlyQuotaLimit: Int = 0,
    val expiresAtEpochMs: Long? = null
)
```

---

## 2. Step-by-Step Android Billing Implementation

### Phase 5.1 — `BillingManager` & `EntitlementRepository`
1. Add `com.android.billingclient:billing-ktx` to `gradle/libs.versions.toml` and `app/build.gradle.kts`.
2. Create `app/src/main/java/com/simdea/deeplinktester/billing/BillingManager.kt`:
   - Manages `BillingClient` lifecycle with `enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())`.
   - Exponential backoff reconnect on `SERVICE_DISCONNECTED`.
   - Queries both `ProductType.INAPP` and `ProductType.SUBS`.
   - Emits purchase updates via `SharedFlow` and ensures `acknowledgePurchase` is called only after successful verification (or local validation fallback during offline purchase window).
   - Queries active purchases on app launch and `ON_RESUME` to handle renewals, cancellations, and refunds.
3. Create `EntitlementRepository.kt`:
   - Combines Play Billing state + Firebase Auth/Firestore verified `entitlement` document into a single `StateFlow<EntitlementState>`.
   - Caches last verified entitlement in DataStore with a short offline grace window so Pro features keep working offline on airplanes/subways.

### Phase 5.2 — Conditional AdMob Gating (`MainActivity.kt` & `BannerAd.kt`)
1. Update `MainActivity.kt`:
   - Remove unconditional `MobileAds.initialize(this)` on startup (`onCreate` line 104).
   - Observe `entitlementState`: only initialize `MobileAds` and compose `BannerAd()` inside `Scaffold.bottomBar` when `!entitlementState.isAdFree`.
   - Result: Supporter and Pro users pay zero ad-SDK initialization latency and zero ad network traffic.

---

## 3. Firebase Auth, Server Verification & Pro Cloud Sync

### Phase 5.3 — Optional Sign-In (Zero Friction for Free Users)
1. Keep the **Free tier 100% usable with no account**.
2. Add optional sign-in (**Google Sign-In via Credential Manager** + **GitHub OAuth** via Firebase Auth) triggered when a user:
   - Subscribes to Pro and enables Cloud Sync / Scheduled Monitors / Managed AI, or
   - Signs in from `SettingsScreen` to restore Pro features across devices.

### Phase 5.4 — Server-Side Play Receipt Verification (Cloud Functions)
Because DeepLink Tester is open-source, client-only billing checks can be bypassed in forks. Protect your paid cloud costs (`Firebase AI Logic`, `Firestore Sync`, `Monitors`) on the server:
1. Create `backend/functions/` (Node.js / TypeScript Cloud Functions for Firebase):
   - **`verifyPlayPurchase` (Callable HTTPS function):** Receives `{ productId, purchaseToken, productType }`, calls Google Play Developer API (`purchases.products.get` / `purchases.subscriptionsv2.get`), writes verified `users/{uid}/entitlement` document (via Admin SDK) and sets Firebase Auth custom claim `{ tier: "pro", expiresAt: ... }`.
   - **`handlePlayRtdn` (Pub/Sub trigger):** Processes Google Play Real-Time Developer Notifications (renewals, cancellations, grace period, revocations) to keep entitlements in sync even when the app isn't opened.
   - **`consumeAiQuota` (Server / Security check):** Tracks monthly Managed AI calls in `users/{uid}/usage/{yyyyMM}` (e.g., 300 Pro diagnostics/generations per month) to protect unit economics from runaway scripts.

### Phase 5.5 — Firestore Sync Schema & Security Rules
1. Firestore structure under `users/{uid}`:
   - `entitlement` (read-only for client; written only by Cloud Functions)
   - `collections/{collectionId}` (`name`, `updatedAt`, `deletedAt`)
   - `deeplinks/{deeplinkId}` (`title`, `uri`, `intentConfig`, `collectionIds`, `isFavorite`, `updatedAt`, `deletedAt`)
   - `environments/{envId}` (`name`, `variables`, `updatedAt`, `deletedAt`) — note: optionally let users exclude `isSecret` values from cloud sync!
   - `monitors/{monitorId}` (`domain`, `expectedPackage`, `expectedSha256`, `testUrl`, `frequency`, `lastStatus`, `lastCheckedAt`)
2. Room Sync Support (`v5 -> v6`):
   - Add `remoteId: String?`, `updatedAt: Long`, `deletedAt: Long?`, and `syncState: SyncState` columns via `MIGRATION_5_6`.
   - Implement a WorkManager-backed `CloudSyncWorker` using last-write-wins (`updatedAt`) conflict resolution.
3. **Security Rules (`firestore.rules`):**
   - *(Implementation note: delegate authoring/auditing of `firestore.rules` to the `firestore-rules-author` specialist subagent.)*
   - Enforce `request.auth.uid == uid`, deny client writes to `entitlement` and `usage`, and validate field types & document size limits.

### Phase 5.6 — Scheduled Link Health Monitor (Pro)
1. Let Pro users pin critical production domains/links in `DiagnosticsScreen` ("Monitor Daily").
2. Add a Cloud Scheduler + Cloud Function (`runScheduledLinkMonitors`) that checks `/.well-known/assetlinks.json`, `/.well-known/apple-app-site-association`, and HTTP redirect status, storing snapshots and dispatching an **FCM push notification** if a deploy breaks App Links or Universal Links.

---

## 4. Paywall & Account UI

1. Create `ui/upgrade/UpgradeScreen.kt` (reachable from `SettingsScreen`, AdMob "Remove Ads" chip, AI Pro prompt, or Cloud Sync toggle):
   - Clear, honest comparison table: **Free (OSS + Ads)** vs **Supporter (One-time)** vs **Pro (Monthly / Annual)**.
   - Annual savings badge + transparent trial terms + **"Restore Purchases"** button.
   - Zero dark patterns (no fake countdowns, easy dismiss).
2. Add **Subscription Management** row in `SettingsScreen.kt` linking directly to Google Play subscription management (`https://play.google.com/store/account/subscriptions`).

---

## 5. Verification Checklist

- [ ] Play Console internal test track with License Testers:
  - Purchase `supporter_ad_free` -> verify `BannerAd` disappears immediately and stays gone across app restart.
  - Purchase `pro_monthly` / `pro_annual` -> verify `verifyPlayPurchase` writes Firestore entitlement + custom claims, and `FirebaseAiProvider` + `CloudSyncWorker` activate.
  - Simulate subscription cancellation/revocation via Play RTDN -> verify Pro entitlement downgrades cleanly while keeping all local Room data intact.
- [ ] Run `firestore.rules` emulator tests confirming clients cannot self-grant `tier = "pro"` or read another user's collections.
- [ ] Verify Free tier works 100% offline and unauthenticated without crashes.

---

**Navigation:** [Previous: Step 4](04-ai-copilot.md) | [Back to Roadmap](../../ROADMAP.md) | [Next: Step 6 — Open-Source MCP Server & CLI Companion](06-mcp-server-and-cli.md)
