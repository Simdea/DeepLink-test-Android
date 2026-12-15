# Step 1 (`v3.0`): Intent Lab & ADB Bridge

**Goal:** Upgrade DeepLink Tester from a single-purpose `Intent(Intent.ACTION_VIEW)` launcher into a full **Android Intent Lab** with typed extras, flags, custom actions/categories, Play-Policy-safe handler inspection, and bidirectional `adb shell am start` support.

**Prerequisites:** [Step 0 — Foundation & `:core` Module](00-foundation-and-core-module.md)  
**Next Step:** [Step 2 — Environments, Variables & Collections 2.0](02-environments-and-collections-v2.md)

---

## 1. Why This Matters in the AI Era

Currently, `MainActivity.kt` repeats the exact same `Intent(Intent.ACTION_VIEW)` block in four places (`TesterScreen`, `HistoryScreen`, `CollectionDetailsScreen`, `DetailsScreen`). Real-world Android apps frequently require:
- Custom actions (e.g., `android.nfc.action.NDEF_DISCOVERED`, custom app actions)
- Specific categories or Intent flags (`FLAG_ACTIVITY_NEW_TASK`, `FLAG_ACTIVITY_CLEAR_TOP`, `FLAG_ACTIVITY_SINGLE_TOP`)
- Explicit target package or component (`com.example.app/.DeepLinkActivity`) to test unverified App Links or specific build flavors (`dev` vs `prod`)
- Typed Intent extras (`--es`, `--ei`, `--el`, `--ez`, `--ef`, `--eu`) such as notification payloads or deep-link origin flags
- Copy-pasting `adb shell am start` commands between terminal, Jira tickets, and AI coding agents

---

## 2. Architecture & Data Model

### 2.1 Pure-Kotlin `:core` Models (`core/.../model/IntentConfig.kt`)
```kotlin
@Serializable
data class IntentConfig(
    val action: String = "android.intent.action.VIEW",
    val categories: List<String> = emptyList(),
    val flags: List<IntentFlag> = listOf(IntentFlag.FLAG_ACTIVITY_NEW_TASK),
    val targetPackage: String? = null,
    val targetComponent: String? = null,
    val mimeType: String? = null,
    val extras: List<IntentExtra> = emptyList()
)

@Serializable
data class IntentExtra(
    val key: String,
    val type: ExtraType,
    val value: String
)

enum class ExtraType { STRING, INT, LONG, BOOLEAN, FLOAT, URI }
```

### 2.2 Pure-Kotlin `AdbCommandCodec` (`core/.../adb/AdbCommandCodec.kt`)
Implement bidirectional conversion with zero Android dependencies:
- **`toAdbCommand(uri: String, config: IntentConfig): String`**
  - Emits: `adb shell am start -a <action> -d "<uri>" [-c <cat>] [-t <mime>] [-p <pkg> | -n <comp>] [-f <hexFlags>] [--es/--ei/--el/--ez/--ef/--eu <key> <val>]`
  - Properly shell-quotes arguments containing spaces, `&`, `?`, `=`, or quotes.
- **`fromAdbCommand(command: String): Result<ParsedAdbCommand>`**
  - Tokenizes shell quotes/escapes and parses `am start` flags (`-a`, `-d`, `-c`, `-t`, `-p`, `-n`, `-f`, `--es`, `--ei`, `--el`, `--ez`, `--ef`, `--eu`, `--grant-read-uri-permission`, etc.) into `(uri, IntentConfig)`.

### 2.3 Room Schema Migration (`v3 -> v4`)
1. Update `app/src/main/java/com/simdea/deeplinktester/data/Deeplink.kt`:
   - Add `val intentConfigJson: String? = null` (or `@Embedded` / Room `@TypeConverter` mapping `IntentConfig?`). Keeping `null` as the default ensures 100% backward compatibility with existing `ACTION_VIEW` rows.
2. Add `MIGRATION_3_4` in `AppDatabase.kt` (`ALTER TABLE deeplink_history ADD COLUMN intentConfigJson TEXT`) and bump database `version = 4`.

---

## 3. Android Implementation Steps

### Phase 1.1 — Centralized `IntentLauncher`
1. Create `app/src/main/java/com/simdea/deeplinktester/platform/IntentLauncher.kt`.
2. Build an Android `Intent` from `(resolvedUri: String, config: IntentConfig)`:
   - Set `action`, `data` / `dataAndType` (when `mimeType != null`), `categories`, `package`, `component` (`ComponentName.unflattenFromString`), `flags`, and typed extras (`putExtra`).
3. Return a sealed `LaunchResult`:
   - `Success(resolvedPackage: String?, resolvedActivity: String?)`
   - `NoMatchingHandler(uri: String)`
   - `SecurityBlocked(message: String)` (e.g., targeting a non-exported activity)
   - `InvalidInput(reason: String)`
4. Replace all four duplicated `Intent(Intent.ACTION_VIEW)` launch blocks in `MainActivity.kt` with `IntentLauncher.launch(...)`.

### Phase 1.2 — Play Policy-Safe Target Handler Preview
1. **Do NOT** add `QUERY_ALL_PACKAGES` (triggers Google Play Policy rejection).
2. Add targeted `<queries>` in `app/src/main/AndroidManifest.xml`:
   ```xml
   <queries>
       <intent>
           <action android:name="android.intent.action.VIEW" />
           <category android:name="android.intent.category.BROWSABLE" />
           <data android:scheme="https" />
       </intent>
       <intent>
           <action android:name="android.intent.action.VIEW" />
           <category android:name="android.intent.category.BROWSABLE" />
           <data android:scheme="http" />
       </intent>
   </queries>
   ```
3. Provide a best-effort `IntentLauncher.previewHandlers(intent)` helper using `PackageManager.queryIntentActivities` so users can see matching browsers/apps when visible, with clear note when targeting custom schemes restricted by Android package visibility.

### Phase 1.3 — Intent Lab UI (`TesterScreen.kt` & `DetailsScreen.kt`)
1. Create reusable Compose card `ui/composables/IntentLabSection.kt` (collapsed by default so `TesterScreen` stays clean and fast for simple URI testing):
   - Action selector (preset chips: `ACTION_VIEW`, `ACTION_SEND`, `Custom`)
   - Target Package / Component text fields
   - Flags multi-select chips (`NEW_TASK`, `CLEAR_TOP`, `SINGLE_TOP`, `NO_HISTORY`)
   - Typed Extras key-type-value editor (matching the style of `UriEditor.kt`)
2. Add top-bar / action-row buttons:
   - **Copy ADB:** copies `AdbCommandCodec.toAdbCommand(...)` to clipboard with snackbar confirmation.
   - **Paste / Import ADB:** opens a quick dialog or reads clipboard, parses via `AdbCommandCodec.fromAdbCommand(...)`, and populates `UriEditor` + `IntentLabSection`.
3. Display rich launch feedback (e.g., `"Launched → com.example.app/.MainActivity"` or `"SecurityException: Target activity is not exported"`).

---

## 4. Verification Checklist

- [ ] `:core` unit tests for `AdbCommandCodec`:
  - Round-trip complex URIs with `&`, `?`, spaces, and quotes
  - All extra types (`--es`, `--ei`, `--el`, `--ez`, `--ef`, `--eu`)
  - Explicit `-n com.pkg/.Activity` and `-p com.pkg`
  - Graceful error handling on malformed `adb` commands
- [ ] Room `MigrationTestHelper` test verifying `v3 -> v4` preserves all existing `deeplink_history` and `collections` rows.
- [ ] Manual device/emulator test: launch an intent with custom extras and target package, copy the generated `adb shell am start` command, run it in a terminal, and confirm identical behavior.

---

**Navigation:** [Previous: Step 0](00-foundation-and-core-module.md) | [Back to Roadmap](../../ROADMAP.md) | [Next: Step 2 — Environments & Collections 2.0](02-environments-and-collections-v2.md)
