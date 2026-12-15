# `deeplink-tester-mcp`

Open-source **Model Context Protocol (MCP) server & CLI companion** for launching, validating, tracing, and testing Android & iOS deep links directly from AI coding agents (Antigravity, Cursor, Claude Desktop / Claude Code) and CI pipelines.

Built for the **DeepLink Tester** ecosystem using the universal **`deeplink-collection.json` v2** schema.

---

## Features & Tools

| MCP Tool / CLI Command | Purpose |
| :--- | :--- |
| `launch_deeplink` (`launch`) | Fires a URI + `IntentConfig` (action, categories, flags, package/component, typed extras) via local `adb shell am start`, paired LAN WebSocket (`ws://<ip>:<port>`), or `dry-run`. |
| `validate_domain_links` (`validate`) | Fetches and validates `/.well-known/assetlinks.json` (Android App Links) and `/.well-known/apple-app-site-association` (iOS Universal Links). |
| `trace_redirects` (`trace`) | Manually traces HTTP redirect hops (`301/302/307/308`, HTML meta refresh, JS redirects, custom-scheme handoffs), flags loops & HTTPS downgrades, and decodes UTM, Branch, AppsFlyer, Adjust, and nested URL parameters. |
| `extract_manifest_deeplinks` (`extract`) | Scans `AndroidManifest.xml`, `res/navigation/*.xml`, and optional `Info.plist` to generate a starter `deeplink-collection.json` v2 bundle. |
| `run_collection` (`run`) | Executes every item in a `deeplink-collection.json` v2 (or legacy v1) file against a target environment (`--env Staging`) with `{{var}}` substitution and automatic secret redaction. |

---

## Requirements

- **Node.js 22+** (`>=22.0.0`)
- **Android Platform Tools (`adb`)** in `PATH` when using local USB/emulator `adb` mode (not required for `lan`, `validate`, `trace`, `extract`, or `dry-run`).

---

## Quick Start: MCP Server Setup

When invoked with no arguments (`npx -y deeplink-tester-mcp`), the binary starts the **MCP stdio server** automatically.

### Antigravity / Cursor / Claude Desktop (`mcp_config.json`)

Add `deeplink-tester` to your MCP configuration (`~/.gemini/antigravity/mcp_config.json`, `.cursor/mcp.json`, or `claude_desktop_config.json`):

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

### Local Development Build

```bash
cd mcp-cli
npm install
npm run build
npm test
```

To point an MCP client at your local checkout:

```json
{
  "mcpServers": {
    "deeplink-tester": {
      "command": "node",
      "args": ["/absolute/path/to/mcp-cli/dist/index.js"]
    }
  }
}
```

---

## CLI Usage

Both `deeplink-tester` and `deeplink-tester-mcp <subcommand>` expose the full CLI:

### 1. Launch a Deep Link (`launch`)

```bash
# Launch via local adb with explicit package and typed extras
npx deeplink-tester launch "https://staging.example.com/cart?promo=vip" \
  --package com.example.staging \
  --extra promo_code=STRING:VIP20 \
  --extra item_id=INT:42

# Launch via paired LAN DeepLink Tester Android app (wireless, no USB)
npx deeplink-tester launch "myapp://checkout/42" \
  --mode lan \
  --lan-url ws://192.168.1.42:8765 \
  --pin 123456

# Preview generated adb command without touching a device
npx deeplink-tester launch "myapp://open?a=1&b=2" --mode dry-run
```

### 2. Validate App Links & AASA (`validate`)

```bash
npx deeplink-tester validate https://staging.example.com/product/42 \
  --package com.example.staging \
  --sha256 AA:BB:CC:...:99 \
  --bundle-id com.example.ios
```

Exits with code `1` if `overallStatus === "FAIL"`, making it CI-ready out of the box.

### 3. Trace Redirects & Attribution (`trace`)

```bash
npx deeplink-tester trace "https://go.example.com/summer-sale?utm_source=email" \
  --ua android \
  --max-hops 12
```

Supported `--ua` presets: `android`, `ios`, `desktop`, `bot`, or any custom User-Agent string.

### 4. Extract Deep Links from Project (`extract`)

```bash
npx deeplink-tester extract ./my-android-repo \
  --out deeplink-collection.json
```

Generates a `deeplink-collection.json` v2 file with `schemaVersion: 2`, detected `environments`, and `collections` grouped by Activity, Navigation Graph, and iOS URL Schemes.

### 5. Run a Collection (`run`)

```bash
npx deeplink-tester run ./deeplink-collection.json \
  --env Staging \
  --var auth_token=$STAGING_TOKEN \
  --mode adb \
  --json
```

Variables marked `"isSecret": true` are automatically redacted as `***` in all JSON and console outputs.

---

## GitHub Actions CI Example

Validate `assetlinks.json` / `apple-app-site-association` and dry-run your collection schema on every pull request:

```yaml
name: Deep Link Verification

on:
  pull_request:
  push:
    branches: [main, develop]

jobs:
  verify-deeplinks:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4

      - uses: actions/setup-node@v4
        with:
          node-version: "22"

      - name: Validate Staging App Links & AASA
        run: |
          npx -y deeplink-tester-mcp validate https://staging.example.com \
            --package com.example.staging \
            --bundle-id com.example.ios

      - name: Verify Collection Environment Substitution
        run: |
          npx -y deeplink-tester-mcp run ./deeplink-collection.json \
            --env Staging \
            --var auth_token=ci-placeholder-token \
            --mode dry-run
```

---

## License

MIT
