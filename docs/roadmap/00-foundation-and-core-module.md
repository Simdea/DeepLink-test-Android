# Step 0 (`v2.1` Prep): Foundation, Tech Debt Cleanup & `:core` Module

**Goal:** Eliminate existing build, data, and monetization tech debt in the v2.0 codebase and introduce a pure-Kotlin `:core` module so all v3.0+ features are testable, clean, and ready for future Kotlin Multiplatform (KMP) iOS sharing.

**Prerequisites:** Current `v2.0` codebase (`com.simdea.deeplinktester`).  
**Next Step:** [Step 1 — Intent Lab & ADB Bridge](01-intent-lab-and-adb.md)

---

## 1. Verified Codebase Issues to Fix First

Exploration of the `v2.0` codebase surfaced the following concrete issues:

1. **Release Signing Overwrite Bug (`app/build.gradle.kts`):**
   - `buildTypes.release` assigns `signingConfig = releaseSigning` (lines 55–58) and then unconditionally overwrites it on line 65 with `signingConfig = signingConfigs.getByName("debug")`.
   - **Fix:** Remove line 65 (and optionally fall back to debug signing *only* when `releaseSigning.storeFile == null` for local release builds).
2. **Duplicate AdMob Dependency (`app/build.gradle.kts`):**
   - Both `implementation(libs.play.services.ads)` (line 81) and `implementation("com.google.android.gms:play-services-ads")` (line 94) are declared.
   - **Fix:** Keep only `implementation(libs.play.services.ads)`.
3. **KAPT vs KSP & Missing Room Migrations (`gradle/libs.versions.toml`, `app/build.gradle.kts`, `AppDatabase.kt`):**
   - `libs.versions.toml` defines `kotlin = "2.2.20"` and an unused, mismatched `ksp = "2.0.0-1.0.22"`, while `app/build.gradle.kts` still uses `kotlin-kapt` and `kapt(libs.androidx.room.compiler)`.
   - `AppDatabase.kt` sets `version = 3`, `exportSchema = false`, and `.fallbackToDestructiveMigration()`, which risks wiping user history/collections on future schema changes.
   - **Fix:** Align `ksp` version to match Kotlin `2.2.20`, switch `kapt` to `ksp`, set `exportSchema = true` (schemas already configured to `$projectDir/schemas` in `app/build.gradle.kts`), and remove `fallbackToDestructiveMigration()` in favor of explicit `Migration(x, y)` objects starting at `v3 -> v4`.
4. **AdMob Debug Safety & Gating (`BannerAd.kt`, `app/build.gradle.kts`, `MainActivity.kt`):**
   - `BannerAd.kt` hardcodes `adUnitId = "ca-app-pub-6371453241242670/7179289810"` with comment `// Test ad unit ID` regardless of build type, and is rendered unconditionally in `MainActivity.kt` line 197.
   - **Fix:** Enable `buildFeatures { buildConfig = true }` in `app/build.gradle.kts`, define `ADMOB_BANNER_UNIT_ID` via `buildConfigField` (Google's official test banner ID `ca-app-pub-3940256099942544/6300978111` in `debug`, production ID in `release`), and add an `isAdEnabled: Boolean` parameter to `BannerAd` (wired to `EntitlementRepository` in Step 5).
5. **Broken Export / Import Round-Trip (`MainActivity.kt`):**
   - `exportLauncher` (lines 152–164) serializes `historyViewModel.history.first()` (`List<DeeplinkWithCollections>`) via Gson.
   - `importLauncher` (lines 166–183) deserializes `List<Deeplink>` — causing imported records to fail or lose collection associations.
   - **Fix:** Replace ad-hoc Gson export/import with a versioned `deeplink-collection.json` v2 codec in `:core` (powered by `kotlinx-serialization-json`), while keeping a v1 fallback parser for legacy `List<Deeplink>` / `List<DeeplinkWithCollections>` files.
6. **Scattered Database Instantiation (`HistoryViewModel.kt`, `MainViewModel.kt`):**
   - ViewModel factories call `AppDatabase.getDatabase(application)` directly.
   - **Fix:** Introduce `DeepLinkApplication : Application` with a lightweight `AppContainer` dependency container (or Hilt/Koin if preferred — manual `AppContainer` keeps build times fast and OSS dependencies minimal).

---

## 2. Step-by-Step Implementation Plan

### Phase 0.1 — Gradle & Build Cleanup
1. Update `gradle/libs.versions.toml`:
   - Align `ksp` plugin version with Kotlin `2.2.20` (e.g., `2.2.20-2.0.x` or latest matching KSP2 release).
   - Add `kotlinxSerialization = "1.7.3"` (or latest compatible with Kotlin 2.2) and `kotlin-serialization` plugin entry.
   - Add `kotlinxCoroutines = "1.10.1"` for `:core` testing/async contracts.
2. Update root `build.gradle.kts`:
   - Register `alias(libs.plugins.ksp) apply false` and `alias(libs.plugins.kotlin.serialization) apply false` (remove `kotlin-kapt` once Room migrates).
3. Update `app/build.gradle.kts`:
   - Remove line 65 (`signingConfig = signingConfigs.getByName("debug")`) from `buildTypes.release`.
   - Remove duplicate `implementation("com.google.android.gms:play-services-ads")`.
   - Replace `kotlin-kapt` / `kapt(libs.androidx.room.compiler)` with `ksp(libs.androidx.room.compiler)`.
   - Enable `buildFeatures { compose = true; buildConfig = true }` and configure `ADMOB_BANNER_UNIT_ID` per `buildType`.

### Phase 0.2 — Scaffold Pure-Kotlin `:core` Module
1. Update `settings.gradle.kts` to `include(":app", ":core")`.
2. Create `core/build.gradle.kts` using `kotlin("jvm")` + `kotlin("plugin.serialization")` (with Java 11 toolchain matching `app/build.gradle.kts`).
   - **Strict Rule:** Zero `android.*` or `androidx.*` imports inside `:core` so Step 7 can flip `:core` to `kotlin("multiplatform")` cleanly.
3. Add `implementation(project(":core"))` to `app/build.gradle.kts`.
4. Define initial `:core` packages under `core/src/main/kotlin/com/simdea/deeplinktester/core/`:
   - `model/` — `DeepLinkSpec`, `CollectionSpec`, `DeepLinkBundleV2` (versioned schema `schemaVersion = 2`)
   - `serialization/` — `CollectionBundleCodec` (encode/decode `deeplink-collection.json` v2 + legacy v1 compatibility)
   - `validation/` — `UriValidator` (pure-Kotlin URI syntax parser replacing scattered `java.net.URI` try/catch blocks in `TesterScreen.kt`, `UriEditor.kt`, and `DetailsScreen.kt`)

### Phase 0.3 — Room Schema Export & `AppContainer`
1. Update `app/src/main/java/com/simdea/deeplinktester/data/AppDatabase.kt`:
   - Set `exportSchema = true`.
   - Keep `version = 3` for this prep step so the baseline `3.json` schema snapshot is generated and committed under `app/schemas/`.
   - Remove `.fallbackToDestructiveMigration()`.
2. Create `DeepLinkApplication.kt` and `di/AppContainer.kt`, register `android:name=".DeepLinkApplication"` in `app/src/main/AndroidManifest.xml`, and wire `MainViewModel`, `HistoryViewModel`, and `SettingsViewModel` through `AppContainer`.
3. Update `MainActivity.kt` export/import launchers to use `CollectionBundleCodec` from `:core` and show clear snackbar feedback on export/import success or error.
4. Update `BannerAd.kt` to use `BuildConfig.ADMOB_BANNER_UNIT_ID` and accept `visible: Boolean = true`.

---

## 3. Verification Checklist

- [ ] Run `./gradlew :core:test` — all `UriValidator` and `CollectionBundleCodec` (v2 round-trip + v1 fallback) unit tests pass.
- [ ] Run `./gradlew :app:assembleDebug :app:testDebugUnitTest` — KSP compiles Room cleanly and generates `app/schemas/com.simdea.deeplinktester.data.AppDatabase/3.json`.
- [ ] Run `./gradlew :app:assembleRelease` (with dummy or local signing config) — verify release build no longer falls back to debug signing when release keystore is configured.
- [ ] Manual smoke test: export a collection with deeplinks, clear data or rename entries, import the JSON back, and verify both deeplinks and collection memberships restore accurately.

---

**Navigation:** [Back to Roadmap](../../ROADMAP.md) | **Next:** [Step 1 — Intent Lab & ADB Bridge](01-intent-lab-and-adb.md)
