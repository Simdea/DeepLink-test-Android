import { EnvironmentVariableSpec } from "../types/workspace";

const TOKEN_REGEX = /\{\{\s*([^{}]+?)\s*\}\}/g;
const VALID_KEY_REGEX = /^(?:\$[a-zA-Z0-9_.-]+|[a-zA-Z0-9_.-]+)$/;

export interface ResolvedTemplateResult {
  original: string;
  resolved: string;
  usedKeys: string[];
  missingKeys: string[];
  containsSecrets: boolean;
}

export function resolveTemplate(
  template: string,
  variables: EnvironmentVariableSpec[],
  options: {
    maskSecrets?: boolean;
    nowMs?: number;
    uuid?: string;
  } = {}
): ResolvedTemplateResult {
  const map = new Map<string, EnvironmentVariableSpec>();
  for (const v of variables) {
    const k = v.key.trim();
    if (k) map.set(k, v);
  }

  const usedKeys = new Set<string>();
  const missingKeys = new Set<string>();
  let containsSecrets = false;

  const nowSeconds = Math.floor((options.nowMs ?? Date.now()) / 1000).toString();
  const generatedUuid =
    options.uuid ??
    (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function"
      ? crypto.randomUUID()
      : "00000000-0000-4000-8000-000000000000");

  const resolved = template.replace(TOKEN_REGEX, (fullMatch, rawKey: string) => {
    const key = rawKey.trim();
    if (!VALID_KEY_REGEX.test(key)) return fullMatch;

    if (key === "$timestamp") {
      usedKeys.add(key);
      return nowSeconds;
    }
    if (key === "$uuid") {
      usedKeys.add(key);
      return generatedUuid;
    }

    const found = map.get(key);
    if (!found) {
      missingKeys.add(key);
      return fullMatch;
    }

    usedKeys.add(key);
    if (found.isSecret) {
      containsSecrets = true;
      if (options.maskSecrets && found.value.length > 0) {
        return "***";
      }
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

export function extractUtmParams(rawUrl: string): Array<{ key: string; value: string }> {
  const qIdx = rawUrl.indexOf("?");
  if (qIdx < 0) return [];
  const query = rawUrl.slice(qIdx + 1).split("#")[0];
  const params = new URLSearchParams(query);
  const utms: Array<{ key: string; value: string }> = [];
  params.forEach((value, key) => {
    if (key.startsWith("utm_") || key === "pid" || key === "c" || key === "adj_t") {
      utms.push({ key, value });
    }
  });
  return utms;
}

export function buildDeepLinkTesterUri(targetUri: string): string {
  return `deeplinktester://open?url=${encodeURIComponent(targetUri)}`;
}

export function buildSheetImportUri(workspaceId: string, collectionId: string): string {
  return `deeplinktester://sheet?workspace=${encodeURIComponent(workspaceId)}&collection=${encodeURIComponent(collectionId)}`;
}
