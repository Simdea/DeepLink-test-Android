import { randomUUID } from "node:crypto";
import type { EnvironmentVariable } from "../schema/collection.js";
import type { IntentConfig } from "../schema/intent.js";

export interface ResolvedTemplate {
  original: string;
  resolved: string;
  usedKeys: string[];
  missingKeys: string[];
  containsSecrets: boolean;
}

export interface ResolvedDeeplink {
  uri: ResolvedTemplate;
  intentConfig: IntentConfig;
  usedKeys: string[];
  missingKeys: string[];
  containsSecrets: boolean;
}

const TEMPLATE_TOKEN_REGEX = /\{\{\s*([a-zA-Z0-9_.$ -]+?)\s*\}\}/g;
const VALID_KEY_REGEX = /^(?:\$[a-zA-Z0-9_.-]+|[a-zA-Z0-9_.-]+)$/;

export type VariableMap = Record<
  string,
  string | { value: string; isSecret?: boolean }
>;

export function toVariableMap(
  variables: EnvironmentVariable[] = [],
  overrides: Record<string, string> = {},
): Map<string, EnvironmentVariable> {
  const map = new Map<string, EnvironmentVariable>();
  for (const v of variables) {
    map.set(v.key, {
      key: v.key,
      value: v.value ?? "",
      isSecret: Boolean(v.isSecret),
    });
  }
  for (const [key, value] of Object.entries(overrides)) {
    const existing = map.get(key);
    map.set(key, {
      key,
      value,
      isSecret: existing?.isSecret ?? false,
    });
  }
  return map;
}

export interface ResolveOptions {
  now?: () => number;
  uuid?: () => string;
}

export function resolveTemplate(
  template: string,
  variables: Map<string, EnvironmentVariable> | VariableMap,
  options: ResolveOptions = {},
): ResolvedTemplate {
  const varMap =
    variables instanceof Map
      ? variables
      : normalizeVariableRecord(variables);

  const usedKeys = new Set<string>();
  const missingKeys = new Set<string>();
  let containsSecrets = false;

  const resolved = template.replace(TEMPLATE_TOKEN_REGEX, (fullMatch, rawKey: string) => {
    const key = rawKey.trim();
    if (!VALID_KEY_REGEX.test(key)) {
      return fullMatch;
    }

    if (key === "$timestamp") {
      usedKeys.add(key);
      const ts = options.now ? options.now() : Date.now();
      return String(Math.floor(ts / 1000));
    }

    if (key === "$uuid") {
      usedKeys.add(key);
      return options.uuid ? options.uuid() : randomUUID();
    }

    const found = varMap.get(key);
    if (found === undefined) {
      missingKeys.add(key);
      return fullMatch;
    }

    usedKeys.add(key);
    if (found.isSecret) {
      containsSecrets = true;
    }
    return found.value;
  });

  return {
    original: template,
    resolved,
    usedKeys: Array.from(usedKeys),
    missingKeys: Array.from(missingKeys),
    containsSecrets,
  };
}

export function resolveDeeplink(
  uri: string,
  config: IntentConfig,
  variables: Map<string, EnvironmentVariable> | VariableMap,
  options: ResolveOptions = {},
): ResolvedDeeplink {
  const varMap =
    variables instanceof Map
      ? variables
      : normalizeVariableRecord(variables);

  const usedKeys = new Set<string>();
  const missingKeys = new Set<string>();
  let containsSecrets = false;

  const track = (res: ResolvedTemplate): string => {
    res.usedKeys.forEach((k) => usedKeys.add(k));
    res.missingKeys.forEach((k) => missingKeys.add(k));
    if (res.containsSecrets) containsSecrets = true;
    return res.resolved;
  };

  const uriRes = resolveTemplate(uri, varMap, options);
  track(uriRes);

  const resolvedConfig: IntentConfig = {
    action: track(resolveTemplate(config.action, varMap, options)),
    categories: config.categories.map((cat) =>
      track(resolveTemplate(cat, varMap, options)),
    ),
    flags: [...config.flags],
    targetPackage:
      config.targetPackage != null
        ? track(resolveTemplate(config.targetPackage, varMap, options))
        : null,
    targetComponent:
      config.targetComponent != null
        ? track(resolveTemplate(config.targetComponent, varMap, options))
        : null,
    mimeType:
      config.mimeType != null
        ? track(resolveTemplate(config.mimeType, varMap, options))
        : null,
    extras: config.extras.map((extra) => ({
      ...extra,
      value: track(resolveTemplate(extra.value, varMap, options)),
    })),
  };

  return {
    uri: uriRes,
    intentConfig: resolvedConfig,
    usedKeys: Array.from(usedKeys),
    missingKeys: Array.from(missingKeys),
    containsSecrets,
  };
}

export function redactSecrets(
  text: string,
  variables: Map<string, EnvironmentVariable> | VariableMap,
): string {
  const varMap =
    variables instanceof Map
      ? variables
      : normalizeVariableRecord(variables);

  let output = text;
  const secrets = Array.from(varMap.values())
    .filter((v) => v.isSecret && v.value.length > 0)
    .sort((a, b) => b.value.length - a.value.length);

  for (const secret of secrets) {
    output = output.split(secret.value).join("***");
  }
  return output;
}

function normalizeVariableRecord(
  record: VariableMap,
): Map<string, EnvironmentVariable> {
  const map = new Map<string, EnvironmentVariable>();
  for (const [key, entry] of Object.entries(record)) {
    if (typeof entry === "string") {
      map.set(key, { key, value: entry, isSecret: false });
    } else {
      map.set(key, {
        key,
        value: entry.value,
        isSecret: Boolean(entry.isSecret),
      });
    }
  }
  return map;
}
