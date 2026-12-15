import { readFile } from "node:fs/promises";
import path from "node:path";
import {
  redactSecrets,
  resolveDeeplink,
  toVariableMap,
} from "../core/template-resolver.js";
import {
  parseCollectionBundle,
  type DeepLinkBundleV2,
} from "../schema/collection.js";
import { normalizeIntentConfig } from "../schema/intent.js";
import {
  launchDeeplink,
  type ExecFileFn,
  type LaunchDeeplinkResult,
} from "./launch-deeplink.js";

export interface RunCollectionInput {
  collectionPath?: string;
  collectionJson?: unknown;
  envName?: string;
  collectionName?: string;
  variables?: Record<string, string>;
  mode?: "adb" | "lan" | "dry-run";
  serial?: string;
  lanUrl?: string;
  pin?: string;
  strictEnv?: boolean;
  timeoutMs?: number;
}

export interface CollectionItemRunResult {
  collection: string;
  title: string;
  originalUri: string;
  resolvedUri: string;
  missingVariables: string[];
  containsSecrets: boolean;
  passed: boolean;
  launchResult?: LaunchDeeplinkResult;
  error?: string;
}

export interface RunCollectionResult {
  schemaVersion: 2;
  environment: string | null;
  mode: "adb" | "lan" | "dry-run";
  total: number;
  passed: number;
  failed: number;
  durationMs: number;
  results: CollectionItemRunResult[];
}

export async function runCollection(
  input: RunCollectionInput,
  deps: { execFn?: ExecFileFn } = {},
): Promise<RunCollectionResult> {
  const startedAt = Date.now();
  let rawJson: unknown = input.collectionJson;

  if (!rawJson) {
    if (!input.collectionPath) {
      throw new Error(
        "Either collectionPath or collectionJson must be provided.",
      );
    }
    const resolvedPath = path.resolve(input.collectionPath);
    const content = await readFile(resolvedPath, "utf8");
    rawJson = JSON.parse(content);
  } else if (typeof rawJson === "string") {
    rawJson = JSON.parse(rawJson);
  }

  const bundle: DeepLinkBundleV2 = parseCollectionBundle(rawJson);

  const selectedEnv = input.envName
    ? bundle.environments.find(
        (e) => e.name.toLowerCase() === input.envName!.toLowerCase(),
      )
    : bundle.environments[0];

  if (input.envName && !selectedEnv) {
    const available = bundle.environments.map((e) => e.name).join(", ") || "none";
    throw new Error(
      `Environment '${input.envName}' not found in collection. Available: ${available}`,
    );
  }

  const varMap = toVariableMap(
    selectedEnv?.variables ?? [],
    input.variables ?? {},
  );

  const targetCollections = input.collectionName
    ? bundle.collections.filter(
        (c) => c.name.toLowerCase() === input.collectionName!.toLowerCase(),
      )
    : bundle.collections;

  if (input.collectionName && targetCollections.length === 0) {
    const available = bundle.collections.map((c) => c.name).join(", ") || "none";
    throw new Error(
      `Collection '${input.collectionName}' not found. Available: ${available}`,
    );
  }

  const mode = input.mode ?? (input.lanUrl ? "lan" : "adb");
  const strictEnv = input.strictEnv ?? true;
  const results: CollectionItemRunResult[] = [];

  for (const collection of targetCollections) {
    for (const item of collection.items) {
      const normalizedConfig = normalizeIntentConfig(item.intentConfig);
      const resolved = resolveDeeplink(item.uri, normalizedConfig, varMap);

      if (strictEnv && resolved.missingKeys.length > 0) {
        results.push({
          collection: collection.name,
          title: item.title ?? item.uri,
          originalUri: item.uri,
          resolvedUri: redactSecrets(resolved.uri.resolved, varMap),
          missingVariables: resolved.missingKeys,
          containsSecrets: resolved.containsSecrets,
          passed: false,
          error: `Missing required environment variable(s): ${resolved.missingKeys.join(", ")}`,
        });
        continue;
      }

      const launchResult = await launchDeeplink(
        {
          uri: resolved.uri.resolved,
          intentConfig: resolved.intentConfig,
          mode,
          serial: input.serial,
          lanUrl: input.lanUrl,
          pin: input.pin,
          timeoutMs: input.timeoutMs,
        },
        deps,
      );

      const sanitizedLaunchResult: LaunchDeeplinkResult = {
        ...launchResult,
        uri: redactSecrets(launchResult.uri, varMap),
        adbCommand: redactSecrets(launchResult.adbCommand, varMap),
        ...(launchResult.stdout
          ? { stdout: redactSecrets(launchResult.stdout, varMap) }
          : {}),
        ...(launchResult.stderr
          ? { stderr: redactSecrets(launchResult.stderr, varMap) }
          : {}),
        ...(launchResult.error
          ? { error: redactSecrets(launchResult.error, varMap) }
          : {}),
      };

      results.push({
        collection: collection.name,
        title: item.title ?? item.uri,
        originalUri: item.uri,
        resolvedUri: redactSecrets(resolved.uri.resolved, varMap),
        missingVariables: resolved.missingKeys,
        containsSecrets: resolved.containsSecrets,
        passed: launchResult.success,
        launchResult: sanitizedLaunchResult,
        ...(launchResult.error
          ? { error: redactSecrets(launchResult.error, varMap) }
          : {}),
      });
    }
  }

  const passed = results.filter((r) => r.passed).length;
  return {
    schemaVersion: 2,
    environment: selectedEnv?.name ?? null,
    mode,
    total: results.length,
    passed,
    failed: results.length - passed,
    durationMs: Date.now() - startedAt,
    results,
  };
}
