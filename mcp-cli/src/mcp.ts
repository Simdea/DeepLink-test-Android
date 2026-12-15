import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import { writeFile } from "node:fs/promises";
import path from "node:path";
import { z } from "zod";
import { IntentConfigInputSchema } from "./schema/intent.js";
import {
  extractManifestDeeplinks,
  type ExtractManifestResult,
} from "./tools/extract-manifest-deeplinks.js";
import {
  launchDeeplink,
  type LaunchDeeplinkResult,
} from "./tools/launch-deeplink.js";
import {
  runCollection,
  type RunCollectionResult,
} from "./tools/run-collection.js";
import {
  traceRedirects,
  type TraceRedirectsResult,
} from "./tools/trace-redirects.js";
import {
  validateDomainLinks,
  type DomainValidationResult,
} from "./tools/validate-domain-links.js";

function toJsonToolResult<T extends object>(data: T, isError = false) {
  return {
    content: [
      {
        type: "text" as const,
        text: JSON.stringify(data, null, 2),
      },
    ],
    structuredContent: data as Record<string, unknown>,
    ...(isError ? { isError: true } : {}),
  };
}

function toErrorToolResult(err: unknown) {
  const message = err instanceof Error ? err.message : String(err);
  return {
    content: [
      {
        type: "text" as const,
        text: JSON.stringify({ error: message }, null, 2),
      },
    ],
    isError: true,
  };
}

export function createMcpServer(): McpServer {
  const server = new McpServer({
    name: "deeplink-tester-mcp",
    version: "1.0.0",
  });

  server.registerTool(
    "launch_deeplink",
    {
      title: "Launch Deep Link",
      description:
        "Launches a deep link URI with optional IntentConfig (action, categories, flags, targetPackage, targetComponent, typed extras) via local adb or paired LAN WebSocket device.",
      inputSchema: {
        uri: z.string().min(1).describe("The deep link URI to launch."),
        intentConfig: IntentConfigInputSchema.optional().describe(
          "Optional Android Intent configuration (action, categories, flags, targetPackage, targetComponent, mimeType, extras).",
        ),
        mode: z
          .enum(["adb", "lan", "dry-run"])
          .optional()
          .describe(
            "Launch mode: 'adb' (local USB/emulator), 'lan' (WebSocket to paired device), or 'dry-run' (generate adb command only).",
          ),
        serial: z
          .string()
          .optional()
          .describe("Optional ADB device serial (-s) when multiple devices are connected."),
        lanUrl: z
          .string()
          .optional()
          .describe("WebSocket URL of the paired DeepLink Tester app (e.g. ws://192.168.1.42:8765)."),
        pin: z
          .string()
          .optional()
          .describe("Optional 6-digit pairing PIN/token for LAN WebSocket mode."),
        timeoutMs: z
          .number()
          .int()
          .positive()
          .optional()
          .describe("Timeout in milliseconds (default: 15000)."),
      },
    },
    async (args): Promise<ReturnType<typeof toJsonToolResult<LaunchDeeplinkResult>> | ReturnType<typeof toErrorToolResult>> => {
      try {
        const result = await launchDeeplink(args);
        return toJsonToolResult(result, false);
      } catch (err) {
        return toErrorToolResult(err);
      }
    },
  );

  server.registerTool(
    "validate_domain_links",
    {
      title: "Validate Domain App Links & AASA",
      description:
        "Fetches and validates /.well-known/assetlinks.json (Android App Links) and /.well-known/apple-app-site-association (iOS Universal Links) for a domain or URL.",
      inputSchema: {
        domainOrUrl: z
          .string()
          .min(1)
          .describe("Domain (e.g. staging.example.com) or full HTTPS URL."),
        packageName: z
          .string()
          .optional()
          .describe("Expected Android package_name to verify in assetlinks.json."),
        sha256Fingerprint: z
          .string()
          .optional()
          .describe("Expected SHA-256 certificate fingerprint to verify in assetlinks.json."),
        bundleId: z
          .string()
          .optional()
          .describe("Expected iOS bundle ID (or TeamID.BundleID) to verify in AASA."),
        testPath: z
          .string()
          .optional()
          .describe("URL path/query to test against AASA component and path rules."),
        timeoutMs: z
          .number()
          .int()
          .positive()
          .optional()
          .describe("HTTP request timeout in milliseconds (default: 10000)."),
      },
    },
    async (args): Promise<ReturnType<typeof toJsonToolResult<DomainValidationResult>> | ReturnType<typeof toErrorToolResult>> => {
      try {
        const result = await validateDomainLinks(args);
        return toJsonToolResult(result, false);
      } catch (err) {
        return toErrorToolResult(err);
      }
    },
  );

  server.registerTool(
    "trace_redirects",
    {
      title: "Trace Redirects & Decode Attribution",
      description:
        "Traces HTTP redirect hops manually, detects loops/HTTPS downgrades/HTML meta-refresh/custom-scheme handoffs, and decodes UTM, Branch, AppsFlyer, Adjust, and nested URL parameters.",
      inputSchema: {
        url: z.string().min(1).describe("Starting HTTP/HTTPS URL to trace."),
        userAgent: z
          .string()
          .optional()
          .describe(
            "User-Agent preset ('android', 'ios', 'desktop', 'bot') or custom User-Agent string.",
          ),
        maxHops: z
          .number()
          .int()
          .min(1)
          .max(30)
          .optional()
          .describe("Maximum redirect hops to follow (default: 12)."),
        timeoutMs: z
          .number()
          .int()
          .positive()
          .optional()
          .describe("Per-hop timeout in milliseconds (default: 10000)."),
      },
    },
    async (args): Promise<ReturnType<typeof toJsonToolResult<TraceRedirectsResult>> | ReturnType<typeof toErrorToolResult>> => {
      try {
        const result = await traceRedirects(args);
        return toJsonToolResult(result, false);
      } catch (err) {
        return toErrorToolResult(err);
      }
    },
  );

  server.registerTool(
    "extract_manifest_deeplinks",
    {
      title: "Extract Manifest & Nav Graph Deep Links",
      description:
        "Parses AndroidManifest.xml, res/navigation/*.xml, and optional Info.plist to generate a deeplink-collection.json v2 bundle.",
      inputSchema: {
        projectPath: z
          .string()
          .optional()
          .describe("Project directory to scan for AndroidManifest.xml, navigation/*.xml, and Info.plist."),
        manifestPath: z
          .string()
          .optional()
          .describe("Explicit path to an AndroidManifest.xml file."),
        navGraphPaths: z
          .array(z.string())
          .optional()
          .describe("Explicit paths to Jetpack Navigation XML files."),
        infoPlistPath: z
          .string()
          .optional()
          .describe("Explicit path to an iOS Info.plist file."),
        packageNameOverride: z
          .string()
          .optional()
          .describe("Optional package name override when manifest omits package attribute (AGP namespace in build.gradle)."),
        outputPath: z
          .string()
          .optional()
          .describe("Optional file path to write the generated deeplink-collection.json v2 file."),
      },
    },
    async (args): Promise<ReturnType<typeof toJsonToolResult<ExtractManifestResult & { outputPath?: string }>> | ReturnType<typeof toErrorToolResult>> => {
      try {
        const result = await extractManifestDeeplinks(args);
        let writtenPath: string | undefined;
        if (args.outputPath) {
          writtenPath = path.resolve(args.outputPath);
          await writeFile(
            writtenPath,
            `${JSON.stringify(result.bundle, null, 2)}\n`,
            "utf8",
          );
        }
        return toJsonToolResult(
          {
            ...result,
            ...(writtenPath ? { outputPath: writtenPath } : {}),
          },
          false,
        );
      } catch (err) {
        return toErrorToolResult(err);
      }
    },
  );

  server.registerTool(
    "run_collection",
    {
      title: "Run Deep Link Collection",
      description:
        "Executes items in a deeplink-collection.json v2 bundle against a selected environment ({{var}} substitution + secret redaction) via adb, lan, or dry-run.",
      inputSchema: {
        collectionPath: z
          .string()
          .optional()
          .describe("Path to deeplink-collection.json file."),
        collectionJson: z
          .unknown()
          .optional()
          .describe("Inline deeplink-collection.json object or JSON string."),
        envName: z
          .string()
          .optional()
          .describe("Environment name from the bundle (e.g. 'Staging'). Defaults to first environment if present."),
        collectionName: z
          .string()
          .optional()
          .describe("Optional collection name filter to run a single collection."),
        variables: z
          .record(z.string())
          .optional()
          .describe("Additional {{var}} overrides."),
        mode: z
          .enum(["adb", "lan", "dry-run"])
          .optional()
          .describe("Execution mode (default: 'adb', or 'lan' if lanUrl provided)."),
        serial: z.string().optional().describe("ADB device serial (-s)."),
        lanUrl: z.string().optional().describe("LAN WebSocket URL."),
        pin: z.string().optional().describe("LAN pairing PIN."),
        strictEnv: z
          .boolean()
          .optional()
          .describe("Fail items with unresolved {{var}} placeholders (default: true)."),
        timeoutMs: z.number().int().positive().optional(),
      },
    },
    async (args): Promise<ReturnType<typeof toJsonToolResult<RunCollectionResult>> | ReturnType<typeof toErrorToolResult>> => {
      try {
        const result = await runCollection(args);
        return toJsonToolResult(result, false);
      } catch (err) {
        return toErrorToolResult(err);
      }
    },
  );

  return server;
}

export async function startMcpServer(): Promise<void> {
  const server = createMcpServer();
  const transport = new StdioServerTransport();
  await server.connect(transport);
}
