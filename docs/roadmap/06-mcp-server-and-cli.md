# Step 6 (`v3.1` Growth): Open-Source MCP Server & CLI Companion

**Goal:** Capture viral developer adoption in the AI-agent ecosystem by shipping an open-source **Model Context Protocol (MCP) Server & CLI** (`npx deeplink-tester-mcp`) that lets Antigravity, Cursor, Claude Code, and CI pipelines launch, validate, and verify deep links on real Android devices — while driving Pro/Team upgrades via **Hosted Wireless Cloud Relay**.

**Prerequisites:** [Step 1 — Intent Lab](01-intent-lab-and-adb.md), [Step 2 — Collections 2.0 Schema](02-environments-and-collections-v2.md), [Step 3 — App Links & Redirect Tracer](03-applinks-aasa-and-redirect-tracer.md), [Step 5 — Auth & Cloud](05-monetization-billing-and-cloud-sync.md)  
**Next Step:** [Step 7 — KMP / iOS App, Batch QA Runner & Team Workspaces](07-kmp-ios-qa-and-teams.md)

---

## 1. Why This Is a Viral Growth Engine

AI coding agents run inside the developer's IDE or terminal. Instead of asking the user to manually type a URL on their phone after editing `AndroidManifest.xml` or `NavHost`, the agent can call `deeplink-tester-mcp` directly:
1. Extract deep link routes straight from the repo's `AndroidManifest.xml` / Compose Navigation files into a `deeplink-collection.json`.
2. Validate `assetlinks.json` and redirect chains from the CLI.
3. Dispatch the deep link to the developer's connected phone (via USB `adb`, local Wi-Fi LAN pairing, or Pro Cloud Relay) and verify launch status.

Every developer who discovers `deeplink-tester-mcp` on GitHub or npm becomes a funnel lead for the Android/iOS companion app and Pro/Team cloud relay.

---

## 2. Package Architecture (`mcp-cli/`)

Create a new directory `mcp-cli/` in the repository (MIT-licensed, TypeScript + Node.js 20+, published to npm as `deeplink-tester-mcp`):
- Dependencies: `@modelcontextprotocol/sdk`, `zod`, `commander` (CLI mode), `ws` (LAN WebSocket), `fast-xml-parser` (manifest extraction).
- Uses the exact **`deeplink-collection.json` v2** schema defined in Step 2.

### 2.1 MCP Tools & CLI Commands (Free & Open-Source)

| Tool / CLI Command | Purpose |
| :--- | :--- |
| `launch_deeplink` | Fires a URI + `IntentConfig` (or collection item + environment) via local `adb shell am start` or paired LAN DeepLink Tester app. |
| `validate_domain_links` | Fetches and validates `/.well-known/assetlinks.json` and `/.well-known/apple-app-site-association` for any domain. |
| `trace_redirects` | Traces HTTP redirect hops and decodes UTM, Branch, AppsFlyer, and Adjust attribution parameters. |
| `extract_manifest_deeplinks` | Scans a project's `AndroidManifest.xml` (and optional `Info.plist` / `navigation/*.xml`) to generate a starter `deeplink-collection.json` v2 file. |
| `run_collection` | Executes all items in a `deeplink-collection.json` against a chosen environment (`--env staging`) and outputs a pass/fail summary JSON. |

---

## 3. Device Pairing Modes (Free Local vs Pro Cloud Relay)

### Phase 6.1 — Free Local Modes
1. **ADB Mode (Zero app pairing required):** Executes `AdbCommandCodec` output via local `adb` binary against attached USB/emulator devices and reports `am start` exit status & resolved component.
2. **LAN Wi-Fi Pairing (Inside Android App):**
   - Add an opt-in **"Agent / CLI Pairing"** screen in `SettingsScreen.kt` (starts a foreground-scoped local WebSocket/HTTP listener only while active, displaying a 6-digit PIN + QR code with `ws://<local-ip>:<port>`).
   - `deeplink-tester-mcp` connects over local Wi-Fi with the PIN/token and dispatches `LaunchRequest` payloads directly to `IntentLauncher` — ideal for physical QA phones without USB cables.

### Phase 6.2 — Pro / Team Upsell: Hosted Wireless Cloud Relay
Developers on corporate Wi-Fi (AP isolation), remote QA teams, and GitHub Actions CI runners cannot reach a phone over LAN or USB.
1. **Android App:** Signed-in Pro/Team users can toggle **"Cloud Device Relay"** on a registered QA device (uses FCM high-priority wake + Firestore `relays/{deviceId}/commands` queue).
2. **MCP / CLI:** Authenticate with `deeplink-tester login` (Firebase device code / token) and run:
   ```bash
   npx deeplink-tester-mcp --relay-device <device-id>
   ```
   Agents and CI workflows can then trigger links on remote QA phones and pull synced Firestore collections straight into the repo.

---

## 4. Developer Onboarding & Documentation

Add `mcp-cli/README.md` with one-line setup snippets for:
- **Antigravity / Cursor / Claude Desktop (`mcp_config.json`):**
  ```json
  {
    "mcpServers": {
      "deeplink-tester": {
        "command": "npx",
        "args": ["-y", "deeplink-tester-mcp"]
      }
    }
  }
  ```
- **GitHub Actions CI example:** Run `npx deeplink-tester validate https://staging.example.com --package com.example.app` on every deploy PR to catch broken `assetlinks.json` / AASA files before release.

---

## 5. Verification Checklist

- [ ] Unit tests in `mcp-cli/` for `extract_manifest_deeplinks`, `validate_domain_links`, `trace_redirects`, and `deeplink-collection.json` v2 compatibility against `:core` fixtures.
- [ ] End-to-end test: launch `deeplink-tester-mcp` from an MCP client -> call `launch_deeplink` -> verify Android emulator receives the Intent via `adb` and via LAN pairing.
- [ ] Verify Pro Cloud Relay rejects unauthenticated/free-tier relay commands via Firestore rules & Cloud Function token checks.

---

**Navigation:** [Previous: Step 5](05-monetization-billing-and-cloud-sync.md) | [Back to Roadmap](../../ROADMAP.md) | [Next: Step 7 — KMP / iOS App, Batch QA Runner & Team Workspaces](07-kmp-ios-qa-and-teams.md)
