#!/usr/bin/env node
import { Command } from "commander";
import { realpathSync } from "node:fs";
import { writeFile } from "node:fs/promises";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { startMcpServer } from "./mcp.js";
import type { ExtraType, IntentExtra } from "./schema/intent.js";
import { extractManifestDeeplinks } from "./tools/extract-manifest-deeplinks.js";
import { launchDeeplink, listAdbDevices } from "./tools/launch-deeplink.js";
import { runCollection } from "./tools/run-collection.js";
import { traceRedirects } from "./tools/trace-redirects.js";
import { validateDomainLinks } from "./tools/validate-domain-links.js";

function collectOption(value: string, previous: string[]): string[] {
  return [...previous, value];
}

function parseExtraArg(raw: string): IntentExtra {
  // Formats: key=TYPE:value or key=value (defaults to STRING)
  const eqIdx = raw.indexOf("=");
  if (eqIdx <= 0) {
    throw new Error(
      `Invalid --extra '${raw}'. Expected key=value or key=TYPE:value (e.g. id=INT:42).`,
    );
  }
  const key = raw.slice(0, eqIdx).trim();
  const rest = raw.slice(eqIdx + 1);
  const colonIdx = rest.indexOf(":");
  if (colonIdx > 0) {
    const candidateType = rest.slice(0, colonIdx).toUpperCase();
    if (
      ["STRING", "INT", "LONG", "BOOLEAN", "FLOAT", "URI"].includes(
        candidateType,
      )
    ) {
      return {
        key,
        type: candidateType as ExtraType,
        value: rest.slice(colonIdx + 1),
      };
    }
  }
  return { key, type: "STRING", value: rest };
}

function parseVarMap(entries: string[]): Record<string, string> {
  const vars: Record<string, string> = {};
  for (const entry of entries) {
    const eqIdx = entry.indexOf("=");
    if (eqIdx <= 0) {
      throw new Error(`Invalid --var '${entry}'. Expected key=value.`);
    }
    vars[entry.slice(0, eqIdx).trim()] = entry.slice(eqIdx + 1);
  }
  return vars;
}

export function buildCliProgram(): Command {
  const program = new Command();

  program
    .name("deeplink-tester")
    .description(
      "Open-source MCP server & CLI companion for launching, validating, tracing, and testing Android & iOS deep links.",
    )
    .version("1.0.0");

  program
    .command("mcp")
    .description("Start the Model Context Protocol (MCP) stdio server.")
    .action(async () => {
      await startMcpServer();
    });

  program
    .command("launch <uri>")
    .alias("launch_deeplink")
    .description(
      "Launch a deep link URI via local adb or a paired LAN WebSocket device.",
    )
    .option("-p, --package <pkg>", "Target Android package name")
    .option("-n, --component <comp>", "Target Android component (pkg/.Activity)")
    .option("-a, --action <action>", "Intent action", "android.intent.action.VIEW")
    .option("-c, --category <cat>", "Intent category (repeatable)", collectOption, [])
    .option("-f, --flag <flag>", "Intent flag (repeatable)", collectOption, [])
    .option("-t, --mime-type <mime>", "Intent MIME type")
    .option(
      "-e, --extra <key=value>",
      "Typed extra key=value or key=TYPE:value (repeatable)",
      collectOption,
      [],
    )
    .option("--mode <mode>", "Launch mode: adb | lan | dry-run")
    .option("-s, --serial <serial>", "ADB device serial")
    .option("--lan-url <url>", "LAN WebSocket URL (ws://<ip>:<port>)")
    .option("--pin <pin>", "LAN pairing PIN")
    .option("--timeout <ms>", "Timeout in milliseconds", Number)
    .option("--json", "Output raw JSON", false)
    .action(async (uri: string, opts) => {
      const extras = (opts.extra as string[]).map(parseExtraArg);
      const flags = opts.flag as string[];
      const categories = opts.category as string[];
      const result = await launchDeeplink({
        uri,
        mode: opts.mode,
        serial: opts.serial,
        lanUrl: opts.lanUrl,
        pin: opts.pin,
        timeoutMs: opts.timeout,
        intentConfig: {
          action: opts.action,
          ...(categories.length > 0 ? { categories } : {}),
          ...(flags.length > 0 ? { flags } : {}),
          ...(opts.package ? { targetPackage: opts.package } : {}),
          ...(opts.component ? { targetComponent: opts.component } : {}),
          ...(opts.mimeType ? { mimeType: opts.mimeType } : {}),
          ...(extras.length > 0 ? { extras } : {}),
        },
      });

      if (opts.json) {
        console.log(JSON.stringify(result, null, 2));
      } else {
        const icon = result.success ? "PASS" : "FAIL";
        console.log(`[${icon}] ${result.status} (${result.mode}) -> ${result.uri}`);
        if (result.resolvedComponent) {
          console.log(`  Component: ${result.resolvedComponent}`);
        }
        console.log(`  Command:   ${result.adbCommand}`);
        if (result.error) {
          console.error(`  Error:     ${result.error}`);
        }
      }

      if (!result.success) {
        process.exitCode = 1;
      }
    });

  program
    .command("validate <domainOrUrl>")
    .alias("validate_domain_links")
    .description(
      "Validate /.well-known/assetlinks.json and /.well-known/apple-app-site-association.",
    )
    .option("-p, --package <pkg>", "Expected Android package_name")
    .option("--sha256 <fingerprint>", "Expected SHA-256 certificate fingerprint")
    .option("-b, --bundle-id <id>", "Expected iOS bundle ID")
    .option("--path <path>", "Test URL path/query against AASA rules")
    .option("--timeout <ms>", "Timeout in milliseconds", Number)
    .option("--json", "Output raw JSON", false)
    .action(async (domainOrUrl: string, opts) => {
      const result = await validateDomainLinks({
        domainOrUrl,
        packageName: opts.package,
        sha256Fingerprint: opts.sha256,
        bundleId: opts.bundleId,
        testPath: opts.path,
        timeoutMs: opts.timeout,
      });

      if (opts.json) {
        console.log(JSON.stringify(result, null, 2));
      } else {
        console.log(`Domain: ${result.domain} [${result.overallStatus}]`);
        console.log(`\nAndroid App Links (${result.assetLinks.url}) [${result.assetLinks.status}]:`);
        for (const c of result.assetLinks.checks) {
          console.log(`  [${c.status}] ${c.label}: ${c.details}`);
        }
        console.log(`\niOS Universal Links (${result.aasa.url}) [${result.aasa.status}]:`);
        for (const c of result.aasa.checks) {
          console.log(`  [${c.status}] ${c.label}: ${c.details}`);
        }
      }

      if (result.overallStatus === "FAIL") {
        process.exitCode = 1;
      }
    });

  program
    .command("trace <url>")
    .alias("trace_redirects")
    .description(
      "Trace HTTP redirect hops and decode UTM, Branch, AppsFlyer, Adjust, and nested URL parameters.",
    )
    .option(
      "--ua <presetOrString>",
      "User-Agent preset (android | ios | desktop | bot) or custom string",
      "android",
    )
    .option("--max-hops <n>", "Maximum redirect hops", Number)
    .option("--timeout <ms>", "Per-hop timeout in milliseconds", Number)
    .option("--json", "Output raw JSON", false)
    .action(async (url: string, opts) => {
      const result = await traceRedirects({
        url,
        userAgent: opts.ua,
        maxHops: opts.maxHops,
        timeoutMs: opts.timeout,
      });

      if (opts.json) {
        console.log(JSON.stringify(result, null, 2));
      } else {
        console.log(`Trace: ${result.initialUrl} -> ${result.finalUrl}`);
        console.log(`Hops: ${result.totalHops} (${result.totalLatencyMs}ms)`);
        if (result.loopDetected) console.log("WARNING: Redirect loop detected!");
        if (result.hasHttpsDowngrade) console.log("WARNING: HTTPS -> HTTP downgrade detected!");
        for (const hop of result.hops) {
          console.log(
            `  #${hop.hopIndex} [${hop.statusCode ?? hop.hintType}] ${hop.url} (${hop.latencyMs}ms)`,
          );
          if (hop.addedParams.length > 0) {
            console.log(`     +params: ${hop.addedParams.join(", ")}`);
          }
          if (hop.droppedParams.length > 0) {
            console.log(`     -params: ${hop.droppedParams.join(", ")}`);
          }
        }
        const attr = result.aggregatedAttribution;
        const summary = {
          utm: attr.utm,
          branch: attr.branch,
          appsflyer: attr.appsflyer,
          adjust: attr.adjust,
          doubleEncodedFlags: attr.doubleEncodedFlags,
        };
        console.log("\nAttribution:", JSON.stringify(summary, null, 2));
      }

      if (result.loopDetected) {
        process.exitCode = 1;
      }
    });

  program
    .command("extract [projectPath]")
    .alias("extract_manifest_deeplinks")
    .description(
      "Extract deep links from AndroidManifest.xml, navigation/*.xml, and Info.plist into deeplink-collection.json v2.",
    )
    .option("-m, --manifest <path>", "Explicit path to AndroidManifest.xml")
    .option("--nav <path>", "Explicit path to navigation XML (repeatable)", collectOption, [])
    .option("--plist <path>", "Explicit path to Info.plist")
    .option("-p, --package <pkg>", "Override Android package name")
    .option("-o, --out <file>", "Write deeplink-collection.json to file")
    .option("--json", "Output full JSON (bundle + summary)", false)
    .action(async (projectPath: string | undefined, opts) => {
      const result = await extractManifestDeeplinks({
        projectPath: projectPath ?? (!opts.manifest && !(opts.nav as string[]).length && !opts.plist ? process.cwd() : undefined),
        manifestPath: opts.manifest,
        navGraphPaths: (opts.nav as string[]).length > 0 ? opts.nav : undefined,
        infoPlistPath: opts.plist,
        packageNameOverride: opts.package,
      });

      if (opts.out) {
        const outPath = path.resolve(opts.out);
        await writeFile(
          outPath,
          `${JSON.stringify(result.bundle, null, 2)}\n`,
          "utf8",
        );
        console.log(
          `Wrote ${result.summary.totalLinksExtracted} link(s) across ${result.summary.collectionsCount} collection(s) to ${outPath}`,
        );
        if (opts.json) {
          console.log(JSON.stringify(result, null, 2));
        }
      } else {
        console.log(
          JSON.stringify(opts.json ? result : result.bundle, null, 2),
        );
      }
    });

  program
    .command("run <collectionPath>")
    .alias("run_collection")
    .description(
      "Execute all items in a deeplink-collection.json v2 file against an environment.",
    )
    .option("-e, --env <name>", "Environment name (e.g. Staging)")
    .option("-c, --collection <name>", "Filter to a specific collection name")
    .option("--var <key=value>", "Variable override (repeatable)", collectOption, [])
    .option("--mode <mode>", "Execution mode: adb | lan | dry-run")
    .option("-s, --serial <serial>", "ADB device serial")
    .option("--lan-url <url>", "LAN WebSocket URL")
    .option("--pin <pin>", "LAN pairing PIN")
    .option("--no-strict-env", "Allow unresolved {{var}} placeholders")
    .option("--timeout <ms>", "Timeout in milliseconds", Number)
    .option("--json", "Output raw JSON", false)
    .action(async (collectionPath: string, opts) => {
      const variables = parseVarMap(opts.var as string[]);
      const result = await runCollection({
        collectionPath,
        envName: opts.env,
        collectionName: opts.collection,
        variables,
        mode: opts.mode,
        serial: opts.serial,
        lanUrl: opts.lanUrl,
        pin: opts.pin,
        strictEnv: opts.strictEnv,
        timeoutMs: opts.timeout,
      });

      if (opts.json) {
        console.log(JSON.stringify(result, null, 2));
      } else {
        console.log(
          `Collection Run (${result.mode}, env=${result.environment ?? "none"}): ${result.passed}/${result.total} passed, ${result.failed} failed (${result.durationMs}ms)`,
        );
        for (const r of result.results) {
          console.log(
            `  [${r.passed ? "PASS" : "FAIL"}] [${r.collection}] ${r.title} -> ${r.resolvedUri}`,
          );
          if (r.error) {
            console.error(`    Error: ${r.error}`);
          }
        }
      }

      if (result.failed > 0) {
        process.exitCode = 1;
      }
    });

  program
    .command("devices")
    .description("List connected ADB devices (`adb devices -l`).")
    .option("--json", "Output raw JSON", false)
    .action(async (opts) => {
      const devices = await listAdbDevices();
      if (opts.json) {
        console.log(JSON.stringify(devices, null, 2));
      } else if (devices.length === 0) {
        console.log("No ADB devices connected.");
      } else {
        for (const d of devices) {
          console.log(
            `${d.serial}\t${d.state}${d.model ? `\tmodel:${d.model}` : ""}`,
          );
        }
      }
    });

  return program;
}

export async function runCli(argv: string[] = process.argv): Promise<void> {
  const program = buildCliProgram();
  await program.parseAsync(argv);
}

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
  runCli().catch((err) => {
    console.error(err instanceof Error ? err.message : String(err));
    process.exit(1);
  });
}
