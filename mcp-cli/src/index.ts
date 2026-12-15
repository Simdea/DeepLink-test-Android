#!/usr/bin/env node
import { realpathSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { runCli } from "./cli.js";
import { startMcpServer } from "./mcp.js";

export * from "./core/adb-codec.js";
export * from "./core/template-resolver.js";
export * from "./mcp.js";
export * from "./schema/collection.js";
export * from "./schema/intent.js";
export * from "./tools/extract-manifest-deeplinks.js";
export * from "./tools/launch-deeplink.js";
export * from "./tools/run-collection.js";
export * from "./tools/trace-redirects.js";
export * from "./tools/validate-domain-links.js";

function isDirectEntry(metaUrl: string): boolean {
  if (!process.argv[1]) return false;
  try {
    return (
      realpathSync(process.argv[1]) === realpathSync(fileURLToPath(metaUrl))
    );
  } catch {
    return path.resolve(process.argv[1]) === path.resolve(fileURLToPath(metaUrl));
  }
}

if (isDirectEntry(import.meta.url)) {
  const args = process.argv.slice(2);
  if (args.length === 0 || (args.length === 1 && args[0] === "--stdio")) {
    startMcpServer().catch((err) => {
      console.error(
        "Failed to start deeplink-tester-mcp server:",
        err instanceof Error ? err.message : String(err),
      );
      process.exit(1);
    });
  } else {
    runCli().catch((err) => {
      console.error(err instanceof Error ? err.message : String(err));
      process.exit(1);
    });
  }
}
