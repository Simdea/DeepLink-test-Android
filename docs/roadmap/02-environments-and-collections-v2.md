# Step 2 (`v3.0`): Environments, Variables & Collections 2.0

**Goal:** Add Postman-style Environments (`Dev`, `Staging`, `Production`) with `{{variable}}` substitution across URIs and Intent extras, secret redaction for safe sharing, and a universal `deeplink-collection.json` v2 import/export format.

**Prerequisites:** [Step 0 — Foundation & `:core` Module](00-foundation-and-core-module.md) (and sequential Room migration after [Step 1](01-intent-lab-and-adb.md))  
**Next Step:** [Step 3 — App Links, AASA & Redirect Tracer](03-applinks-aasa-and-redirect-tracer.md)

---

## 1. Why This Matters

Developers and QA engineers constantly test the same deep-link routes across multiple build environments (`dev.myapp.com` vs `staging.myapp.com` vs `myapp.com`), different user IDs, or auth tokens. Without Environments, teams duplicate every link 3× in Collections and manually scrub tokens before exporting JSON.

Additionally, establishing **`deeplink-collection.json` v2** now ensures seamless compatibility with the **MCP Server/CLI** (Step 6) and **iOS / Team Workspaces** (Step 7).

---

## 2. Architecture & Data Model

### 2.1 Pure-Kotlin `:core` `TemplateResolver` (`core/.../template/TemplateResolver.kt`)
- Syntax: `{{variable_name}}` (trimmed keys matching `[a-zA-Z0-9_.-]+`).
- Inputs: template string + `Map<String, EnvironmentVariableValue>` + optional built-in dynamic tokens (e.g., `{{$timestamp}}`, `{{$uuid}}`).
- Outputs:
  ```kotlin
  data class ResolvedTemplate(
      val original: String,
      val resolved: String,
      val usedKeys: Set<String>,
      val missingKeys: Set<String>,
      val containsSecrets: Boolean
  )
  ```
- Also provide `resolveDeeplink(uri, intentConfig, variables)` so `{{var}}` works inside base URLs, query parameter values, `targetPackage` (e.g., `com.myapp.{{flavor}}`), and Intent extra values.
- Provide `redactSecrets(text, variables)` to replace secret variable values with `***` before sending payloads to logs, share sheets, or Cloud AI (Step 4).

### 2.2 Universal `deeplink-collection.json` v2 Schema (`core/.../serialization/CollectionBundleV2.kt`)
```json
{
  "schemaVersion": 2,
  "exportedAt": "2026-12-15T16:00:00Z",
  "environments": [
    {
      "name": "Staging",
      "variables": [
        { "key": "host", "value": "staging.example.com", "isSecret": false },
        { "key": "pkg", "value": "com.example.staging", "isSecret": false },
        { "key": "auth_token", "value": "", "isSecret": true }
      ]
    }
  ],
  "collections": [
    {
      "name": "Checkout",
      "items": [
        {
          "title": "Open Cart",
          "uri": "https://{{host}}/cart?token={{auth_token}}",
          "isFavorite": true,
          "intentConfig": { "targetPackage": "{{pkg}}" }
        }
      ]
    }
  ]
}
```
- **Security Default:** Secret variable values (`isSecret = true`) are exported as `""` unless the user explicitly unchecks *"Strip secret values on export"*.

### 2.3 Room Schema Migration (`v4 -> v5`)
1. New entities in `app/src/main/java/com/simdea/deeplinktester/data/`:
   - `EnvironmentEntity(id: Int, name: String, createdAt: Long)`
   - `EnvironmentVariableEntity(id: Int, environmentId: Int, key: String, value: String, isSecret: Boolean)` with `ForeignKey(onDelete = CASCADE)`.
2. Store `activeEnvironmentId: Int?` in `UserPreferencesRepository` (DataStore).
3. Add `MIGRATION_4_5` in `AppDatabase.kt` and bump `version = 5`.

---

## 3. UI & UX Implementation Steps

### Phase 2.1 — Active Environment Switcher
1. Create a compact `EnvironmentSelectorChip` composable displayed in the `TopAppBar` of `TesterScreen.kt`, `CollectionsScreen.kt`, and `CollectionDetailsScreen.kt`.
2. Selecting an environment updates `UserPreferencesRepository` immediately and reactively re-renders resolved previews across the app.

### Phase 2.2 — `EnvironmentsScreen` & Variable Editor
1. Add `Screen.Environments` (reachable from `EnvironmentSelectorChip` -> *"Manage Environments"* and `SettingsScreen.kt`).
2. Support creating, renaming, duplicating (e.g., clone `Dev` -> `Staging`), and deleting environments.
3. Key-value variable editor with:
   - Mask/unmask toggle for `isSecret` values (`PasswordVisualTransformation`).
   - Quick-insert variable picker inside `UriEditor.kt` (typing `{{` or tapping a `{}` chip inserts `{{varName}}`).

### Phase 2.3 — Live Resolution Preview in `UriEditor` & `DetailsScreen`
1. Keep the raw template (`https://{{host}}/product/{{id}}`) editable in `UriEditor.kt`.
2. When `{{...}}` tokens are detected, show a compact **"Resolved Preview"** pill below the URI field:
   - Green/neutral preview when all variables resolve (masking `isSecret` values in UI unless eye icon is toggled).
   - Amber warning chip (`Missing variables: host, token`) with a one-tap *"Define in Staging"* action if any key is undefined.
3. On launch (`TesterScreen`, `HistoryScreen`, `CollectionDetailsScreen`, `DetailsScreen`), resolve templates right before passing to `IntentLauncher`, and record both the template (or collection item) and resolved launch details cleanly.

### Phase 2.4 — Export / Import Dialog Upgrade
1. Replace the instant file-picker export in `SettingsScreen.kt` / `MainActivity.kt` with a quick bottom sheet / dialog:
   - Choose scope: All Collections & Environments, or selected Collections.
   - Toggle: *"Strip secret variable values"* (ON by default).
2. On import: preview summary (`2 collections, 14 links, 2 environments`) and merge without duplicating identical collection/environment names.

---

## 4. Verification Checklist

- [ ] `:core` unit tests for `TemplateResolver`:
  - Multiple variables, missing variables, built-in `{{$uuid}}` / `{{$timestamp}}` tokens, Intent extra resolution, and secret redaction.
- [ ] `:core` unit tests for `CollectionBundleCodec`:
  - Secret values stripped when `includeSecrets = false`
  - Clean round-trip serialization + v1 backward-compatibility import.
- [ ] Room `MigrationTestHelper` test for `v4 -> v5`.
- [ ] UI test: switching active environment from `Dev` to `Staging` updates the resolved URI preview and launches the `Staging` host/package.

---

**Navigation:** [Previous: Step 1](01-intent-lab-and-adb.md) | [Back to Roadmap](../../ROADMAP.md) | [Next: Step 3 — App Links, AASA & Redirect Tracer](03-applinks-aasa-and-redirect-tracer.md)
