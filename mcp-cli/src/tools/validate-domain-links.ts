export type CheckStatus = "PASS" | "WARN" | "FAIL";

export interface ValidationCheck {
  id: string;
  label: string;
  status: CheckStatus;
  details: string;
}

export interface AssetLinksTarget {
  packageName?: string;
  sha256CertFingerprints: string[];
  validFingerprints: boolean;
  relation: string[];
}

export interface AssetLinksValidationResult {
  url: string;
  httpStatus: number | null;
  contentType: string | null;
  status: CheckStatus;
  checks: ValidationCheck[];
  targets: AssetLinksTarget[];
  rawJson?: unknown;
}

export interface AasaComponentRule {
  path?: string;
  query?: Record<string, string>;
  fragment?: string;
  exclude?: boolean;
  caseSensitive?: boolean;
  comment?: string;
}

export interface AasaAppDetail {
  appIDs: string[];
  paths: string[];
  components: AasaComponentRule[];
  matchesTestedUrl?: boolean;
}

export interface AasaValidationResult {
  url: string;
  usedRootFallback: boolean;
  httpStatus: number | null;
  contentType: string | null;
  status: CheckStatus;
  checks: ValidationCheck[];
  apps: AasaAppDetail[];
  rawJson?: unknown;
}

export interface ValidateDomainLinksInput {
  domainOrUrl: string;
  packageName?: string;
  sha256Fingerprint?: string;
  bundleId?: string;
  testPath?: string;
  timeoutMs?: number;
}

export interface DomainValidationResult {
  domain: string;
  testedPath?: string;
  overallStatus: CheckStatus;
  assetLinks: AssetLinksValidationResult;
  aasa: AasaValidationResult;
}

export type FetchLike = typeof fetch;

const SHA256_FINGERPRINT_REGEX = /^([0-9A-Fa-f]{2}:){31}[0-9A-Fa-f]{2}$/;
const HANDLE_ALL_URLS_RELATION = "delegate_permission/common.handle_all_urls";

export function normalizeDomainInput(domainOrUrl: string): {
  host: string;
  pathWithQuery?: string;
} {
  const trimmed = domainOrUrl.trim();
  if (!trimmed) {
    throw new Error("domainOrUrl cannot be empty.");
  }

  if (/^https?:\/\//i.test(trimmed)) {
    const parsed = new URL(trimmed);
    return {
      host: parsed.host,
      pathWithQuery: `${parsed.pathname || "/"}${parsed.search}${parsed.hash}`,
    };
  }

  const slashIdx = trimmed.indexOf("/");
  if (slashIdx !== -1) {
    return {
      host: trimmed.slice(0, slashIdx),
      pathWithQuery: trimmed.slice(slashIdx) || "/",
    };
  }

  return { host: trimmed };
}

export function normalizeFingerprint(fp: string): string {
  const cleaned = fp.trim().replace(/[:-]/g, "").toUpperCase();
  if (/^[0-9A-F]{64}$/.test(cleaned)) {
    return cleaned.match(/.{2}/g)!.join(":");
  }
  return fp.trim().toUpperCase();
}

function combineStatuses(checks: ValidationCheck[]): CheckStatus {
  if (checks.some((c) => c.status === "FAIL")) return "FAIL";
  if (checks.some((c) => c.status === "WARN")) return "WARN";
  return "PASS";
}

function worstStatus(a: CheckStatus, b: CheckStatus): CheckStatus {
  if (a === "FAIL" || b === "FAIL") return "FAIL";
  if (a === "WARN" || b === "WARN") return "WARN";
  return "PASS";
}

async function fetchManual(
  url: string,
  timeoutMs: number,
  fetchFn: FetchLike,
): Promise<{
  status: number | null;
  contentType: string | null;
  location: string | null;
  body: string;
  error?: string;
}> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const res = await fetchFn(url, {
      method: "GET",
      redirect: "manual",
      signal: controller.signal,
      headers: {
        Accept: "application/json",
        "User-Agent": "deeplink-tester-mcp/1.0",
      },
    });
    const body = await res.text();
    return {
      status: res.status,
      contentType: res.headers.get("content-type"),
      location: res.headers.get("location"),
      body,
    };
  } catch (err) {
    return {
      status: null,
      contentType: null,
      location: null,
      body: "",
      error: (err as Error).message,
    };
  } finally {
    clearTimeout(timer);
  }
}

export async function validateAssetLinks(
  host: string,
  options: {
    packageName?: string;
    sha256Fingerprint?: string;
    timeoutMs?: number;
    fetchFn?: FetchLike;
  } = {},
): Promise<AssetLinksValidationResult> {
  const url = `https://${host}/.well-known/assetlinks.json`;
  const timeoutMs = options.timeoutMs ?? 10_000;
  const fetchFn = options.fetchFn ?? fetch;
  const checks: ValidationCheck[] = [];
  const targets: AssetLinksTarget[] = [];

  const resp = await fetchManual(url, timeoutMs, fetchFn);
  if (resp.error || resp.status === null) {
    checks.push({
      id: "assetlinks_reachable",
      label: "HTTPS Reachable",
      status: "FAIL",
      details: `Network error fetching ${url}: ${resp.error ?? "unknown error"}`,
    });
    return {
      url,
      httpStatus: null,
      contentType: null,
      status: "FAIL",
      checks,
      targets,
    };
  }

  if (resp.status >= 300 && resp.status < 400) {
    checks.push({
      id: "assetlinks_reachable",
      label: "HTTPS Reachable (No Redirects)",
      status: "FAIL",
      details: `Returned HTTP ${resp.status} redirect to ${resp.location ?? "unknown"}. Android App Links verification requires direct HTTP 200 without redirects.`,
    });
    return {
      url,
      httpStatus: resp.status,
      contentType: resp.contentType,
      status: "FAIL",
      checks,
      targets,
    };
  }

  if (resp.status !== 200) {
    checks.push({
      id: "assetlinks_reachable",
      label: "HTTPS Reachable",
      status: "FAIL",
      details: `Expected HTTP 200, received HTTP ${resp.status}.`,
    });
    return {
      url,
      httpStatus: resp.status,
      contentType: resp.contentType,
      status: "FAIL",
      checks,
      targets,
    };
  }

  checks.push({
    id: "assetlinks_reachable",
    label: "HTTPS Reachable",
    status: "PASS",
    details: "Returned HTTP 200 directly without redirects.",
  });

  if (resp.contentType && /application\/json/i.test(resp.contentType)) {
    checks.push({
      id: "assetlinks_content_type",
      label: "Content-Type",
      status: "PASS",
      details: `Content-Type is ${resp.contentType}.`,
    });
  } else {
    const isHtml = resp.contentType ? /text\/html/i.test(resp.contentType) : false;
    checks.push({
      id: "assetlinks_content_type",
      label: "Content-Type",
      status: isHtml ? "FAIL" : "WARN",
      details: `Expected application/json, got '${resp.contentType ?? "missing"}'.`,
    });
  }

  let rawJson: unknown;
  try {
    rawJson = JSON.parse(resp.body);
  } catch (err) {
    checks.push({
      id: "assetlinks_json",
      label: "Valid JSON Schema",
      status: "FAIL",
      details: `Invalid JSON body: ${(err as Error).message}`,
    });
    return {
      url,
      httpStatus: resp.status,
      contentType: resp.contentType,
      status: combineStatuses(checks),
      checks,
      targets,
    };
  }

  if (!Array.isArray(rawJson)) {
    checks.push({
      id: "assetlinks_json",
      label: "Valid JSON Schema",
      status: "FAIL",
      details: "assetlinks.json root must be a JSON array of statement objects.",
    });
    return {
      url,
      httpStatus: resp.status,
      contentType: resp.contentType,
      status: combineStatuses(checks),
      checks,
      targets,
      rawJson,
    };
  }

  checks.push({
    id: "assetlinks_json",
    label: "Valid JSON Schema",
    status: "PASS",
    details: `Parsed ${rawJson.length} statement(s).`,
  });

  let hasHandleAllUrls = false;
  let allFingerprintsValid = true;

  for (const stmt of rawJson) {
    if (!stmt || typeof stmt !== "object") continue;
    const rec = stmt as Record<string, unknown>;
    const relations = Array.isArray(rec.relation)
      ? rec.relation.filter((r): r is string => typeof r === "string")
      : [];
    if (relations.includes(HANDLE_ALL_URLS_RELATION)) {
      hasHandleAllUrls = true;
    }

    const target = rec.target as Record<string, unknown> | undefined;
    if (target && target.namespace === "android_app") {
      const pkg =
        typeof target.package_name === "string" ? target.package_name : undefined;
      const fps = Array.isArray(target.sha256_cert_fingerprints)
        ? target.sha256_cert_fingerprints.filter(
            (f): f is string => typeof f === "string",
          )
        : [];
      const validFps =
        fps.length > 0 && fps.every((fp) => SHA256_FINGERPRINT_REGEX.test(fp));
      if (!validFps) {
        allFingerprintsValid = false;
      }
      targets.push({
        packageName: pkg,
        sha256CertFingerprints: fps,
        validFingerprints: validFps,
        relation: relations,
      });
    }
  }

  checks.push({
    id: "assetlinks_relation",
    label: "App Links Relation",
    status: hasHandleAllUrls ? "PASS" : "FAIL",
    details: hasHandleAllUrls
      ? `Found '${HANDLE_ALL_URLS_RELATION}'.`
      : `Missing '${HANDLE_ALL_URLS_RELATION}' in statement relations.`,
  });

  if (targets.length === 0) {
    checks.push({
      id: "assetlinks_targets",
      label: "Android Targets",
      status: "FAIL",
      details: "No android_app targets found in assetlinks.json.",
    });
  } else {
    checks.push({
      id: "assetlinks_targets",
      label: "Android Targets & SHA-256 Format",
      status: allFingerprintsValid ? "PASS" : "FAIL",
      details: allFingerprintsValid
        ? `Found ${targets.length} android_app target(s) with valid SHA-256 colon-separated hex fingerprints.`
        : "One or more android_app targets have missing or malformed SHA-256 fingerprints (expected 32 colon-separated hex byte pairs).",
    });
  }

  if (options.packageName) {
    const matchingTargets = targets.filter(
      (t) => t.packageName === options.packageName,
    );
    checks.push({
      id: "assetlinks_package_match",
      label: `Package Match (${options.packageName})`,
      status: matchingTargets.length > 0 ? "PASS" : "FAIL",
      details:
        matchingTargets.length > 0
          ? `Found target matching package '${options.packageName}'.`
          : `Package '${options.packageName}' not found. Declared packages: ${targets.map((t) => t.packageName ?? "<none>").join(", ") || "none"}.`,
    });

    if (options.sha256Fingerprint && matchingTargets.length > 0) {
      const normalizedExpected = normalizeFingerprint(options.sha256Fingerprint);
      const fpMatch = matchingTargets.some((t) =>
        t.sha256CertFingerprints.some(
          (fp) => normalizeFingerprint(fp) === normalizedExpected,
        ),
      );
      checks.push({
        id: "assetlinks_sha256_match",
        label: "SHA-256 Fingerprint Match",
        status: fpMatch ? "PASS" : "FAIL",
        details: fpMatch
          ? `Fingerprint ${normalizedExpected} matches '${options.packageName}'.`
          : `Expected fingerprint ${normalizedExpected} not found for '${options.packageName}'.`,
      });
    }
  } else if (options.sha256Fingerprint) {
    const normalizedExpected = normalizeFingerprint(options.sha256Fingerprint);
    const fpMatch = targets.some((t) =>
      t.sha256CertFingerprints.some(
        (fp) => normalizeFingerprint(fp) === normalizedExpected,
      ),
    );
    checks.push({
      id: "assetlinks_sha256_match",
      label: "SHA-256 Fingerprint Match",
      status: fpMatch ? "PASS" : "FAIL",
      details: fpMatch
        ? `Fingerprint ${normalizedExpected} found in assetlinks.json.`
        : `Fingerprint ${normalizedExpected} not found in any android_app target.`,
    });
  }

  return {
    url,
    httpStatus: resp.status,
    contentType: resp.contentType,
    status: combineStatuses(checks),
    checks,
    targets,
    rawJson,
  };
}

function wildcardToRegex(pattern: string, caseSensitive = true): RegExp {
  let regexStr = "^";
  for (let i = 0; i < pattern.length; i++) {
    const ch = pattern[i]!;
    if (ch === "*") {
      regexStr += ".*";
    } else if (ch === "?") {
      regexStr += ".";
    } else {
      regexStr += ch.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
    }
  }
  regexStr += "$";
  return new RegExp(regexStr, caseSensitive ? "" : "i");
}

export function evaluateAasaUrlMatch(
  app: AasaAppDetail,
  testedUrlPath: string,
): boolean {
  const parsed = new URL(
    testedUrlPath.startsWith("/") ? `https://dummy.local${testedUrlPath}` : `https://dummy.local/${testedUrlPath}`,
  );
  const path = parsed.pathname;
  const queryParams = parsed.searchParams;
  const fragment = parsed.hash.replace(/^#/, "");

  if (app.components.length > 0) {
    for (const comp of app.components) {
      const caseSensitive = comp.caseSensitive ?? true;
      let matched = true;

      if (comp.path !== undefined) {
        if (!wildcardToRegex(comp.path, caseSensitive).test(path)) {
          matched = false;
        }
      }

      if (matched && comp.query) {
        for (const [qKey, qValPattern] of Object.entries(comp.query)) {
          const actual = queryParams.get(qKey);
          if (
            actual === null ||
            !wildcardToRegex(qValPattern, caseSensitive).test(actual)
          ) {
            matched = false;
            break;
          }
        }
      }

      if (matched && comp.fragment !== undefined) {
        if (!wildcardToRegex(comp.fragment, caseSensitive).test(fragment)) {
          matched = false;
        }
      }

      if (matched) {
        return !comp.exclude;
      }
    }
    return false;
  }

  for (const rule of app.paths) {
    if (rule.startsWith("NOT ")) {
      const excludedPattern = rule.slice(4).trim();
      if (wildcardToRegex(excludedPattern, true).test(path)) {
        return false;
      }
    } else if (wildcardToRegex(rule, true).test(path)) {
      return true;
    }
  }

  return false;
}

export async function validateAasa(
  host: string,
  options: {
    bundleId?: string;
    testPath?: string;
    timeoutMs?: number;
    fetchFn?: FetchLike;
  } = {},
): Promise<AasaValidationResult> {
  const wellKnownUrl = `https://${host}/.well-known/apple-app-site-association`;
  const rootUrl = `https://${host}/apple-app-site-association`;
  const timeoutMs = options.timeoutMs ?? 10_000;
  const fetchFn = options.fetchFn ?? fetch;
  const checks: ValidationCheck[] = [];
  const apps: AasaAppDetail[] = [];

  let activeUrl = wellKnownUrl;
  let usedRootFallback = false;
  let resp = await fetchManual(wellKnownUrl, timeoutMs, fetchFn);

  if (resp.status === 404) {
    const fallbackResp = await fetchManual(rootUrl, timeoutMs, fetchFn);
    if (fallbackResp.status !== null && fallbackResp.status !== 404) {
      activeUrl = rootUrl;
      usedRootFallback = true;
      resp = fallbackResp;
    }
  }

  if (resp.error || resp.status === null) {
    checks.push({
      id: "aasa_reachable",
      label: "HTTPS Reachable",
      status: "FAIL",
      details: `Network error fetching ${activeUrl}: ${resp.error ?? "unknown error"}`,
    });
    return {
      url: activeUrl,
      usedRootFallback,
      httpStatus: null,
      contentType: null,
      status: "FAIL",
      checks,
      apps,
    };
  }

  if (resp.status !== 200) {
    checks.push({
      id: "aasa_reachable",
      label: "HTTPS Reachable",
      status: "FAIL",
      details: `Expected HTTP 200, received HTTP ${resp.status} at ${activeUrl}.`,
    });
    return {
      url: activeUrl,
      usedRootFallback,
      httpStatus: resp.status,
      contentType: resp.contentType,
      status: "FAIL",
      checks,
      apps,
    };
  }

  checks.push({
    id: "aasa_reachable",
    label: "HTTPS Reachable",
    status: usedRootFallback ? "WARN" : "PASS",
    details: usedRootFallback
      ? `Served at legacy root ${rootUrl} after 404 on /.well-known/. Prefer /.well-known/apple-app-site-association.`
      : `Served HTTP 200 at ${wellKnownUrl}.`,
  });

  if (resp.contentType && /application\/json/i.test(resp.contentType)) {
    checks.push({
      id: "aasa_content_type",
      label: "Content-Type",
      status: "PASS",
      details: `Content-Type is ${resp.contentType}.`,
    });
  } else {
    checks.push({
      id: "aasa_content_type",
      label: "Content-Type",
      status: "WARN",
      details: `Content-Type is '${resp.contentType ?? "missing"}' (application/json recommended).`,
    });
  }

  let rawJson: unknown;
  try {
    rawJson = JSON.parse(resp.body);
  } catch (err) {
    checks.push({
      id: "aasa_json",
      label: "Valid JSON",
      status: "FAIL",
      details: `Invalid JSON body: ${(err as Error).message}`,
    });
    return {
      url: activeUrl,
      usedRootFallback,
      httpStatus: resp.status,
      contentType: resp.contentType,
      status: combineStatuses(checks),
      checks,
      apps,
    };
  }

  const rootObj =
    rawJson && typeof rawJson === "object" && !Array.isArray(rawJson)
      ? (rawJson as Record<string, unknown>)
      : null;
  const applinks =
    rootObj?.applinks &&
    typeof rootObj.applinks === "object" &&
    !Array.isArray(rootObj.applinks)
      ? (rootObj.applinks as Record<string, unknown>)
      : null;

  if (!applinks || !Array.isArray(applinks.details)) {
    checks.push({
      id: "aasa_applinks",
      label: "AASA applinks.details",
      status: "FAIL",
      details: "Missing 'applinks.details' array in AASA JSON.",
    });
    return {
      url: activeUrl,
      usedRootFallback,
      httpStatus: resp.status,
      contentType: resp.contentType,
      status: combineStatuses(checks),
      checks,
      apps,
      rawJson,
    };
  }

  for (const detail of applinks.details) {
    if (!detail || typeof detail !== "object") continue;
    const d = detail as Record<string, unknown>;
    const appIDs: string[] = [];
    if (typeof d.appID === "string") appIDs.push(d.appID);
    if (Array.isArray(d.appIDs)) {
      for (const id of d.appIDs) {
        if (typeof id === "string") appIDs.push(id);
      }
    }

    const paths = Array.isArray(d.paths)
      ? d.paths.filter((p): p is string => typeof p === "string")
      : [];

    const components: AasaComponentRule[] = Array.isArray(d.components)
      ? d.components
          .filter((c): c is Record<string, unknown> => Boolean(c && typeof c === "object"))
          .map((c) => ({
            path: typeof c["/"] === "string" ? c["/"] : undefined,
            query:
              c["?"] && typeof c["?"] === "object" && !Array.isArray(c["?"])
                ? (c["?"] as Record<string, string>)
                : undefined,
            fragment: typeof c["#"] === "string" ? c["#"] : undefined,
            exclude: typeof c.exclude === "boolean" ? c.exclude : undefined,
            caseSensitive:
              typeof c.caseSensitive === "boolean" ? c.caseSensitive : undefined,
            comment: typeof c.comment === "string" ? c.comment : undefined,
          }))
      : [];

    const entry: AasaAppDetail = { appIDs, paths, components };
    if (options.testPath) {
      entry.matchesTestedUrl = evaluateAasaUrlMatch(entry, options.testPath);
    }
    apps.push(entry);
  }

  checks.push({
    id: "aasa_applinks",
    label: "AASA applinks.details",
    status: apps.length > 0 ? "PASS" : "WARN",
    details:
      apps.length > 0
        ? `Parsed ${apps.length} app entry/entries.`
        : "applinks.details array is empty.",
  });

  if (options.bundleId) {
    const bundleMatch = apps.some((a) =>
      a.appIDs.some(
        (id) => id === options.bundleId || id.endsWith(`.${options.bundleId}`),
      ),
    );
    checks.push({
      id: "aasa_bundle_match",
      label: `Bundle ID Match (${options.bundleId})`,
      status: bundleMatch ? "PASS" : "FAIL",
      details: bundleMatch
        ? `Matched '${options.bundleId}' in AASA appIDs.`
        : `Bundle ID '${options.bundleId}' not found in AASA appIDs.`,
    });
  }

  if (options.testPath) {
    const anyMatch = apps.some((a) => a.matchesTestedUrl === true);
    checks.push({
      id: "aasa_path_match",
      label: `URL Rule Match (${options.testPath})`,
      status: anyMatch ? "PASS" : "WARN",
      details: anyMatch
        ? `Path '${options.testPath}' matches Universal Link rule.`
        : `Path '${options.testPath}' is excluded or does not match any Universal Link rule.`,
    });
  }

  return {
    url: activeUrl,
    usedRootFallback,
    httpStatus: resp.status,
    contentType: resp.contentType,
    status: combineStatuses(checks),
    checks,
    apps,
    rawJson,
  };
}

export async function validateDomainLinks(
  input: ValidateDomainLinksInput,
  deps: { fetchFn?: FetchLike } = {},
): Promise<DomainValidationResult> {
  const { host, pathWithQuery } = normalizeDomainInput(input.domainOrUrl);
  const testPath = input.testPath ?? pathWithQuery;

  const [assetLinks, aasa] = await Promise.all([
    validateAssetLinks(host, {
      packageName: input.packageName,
      sha256Fingerprint: input.sha256Fingerprint,
      timeoutMs: input.timeoutMs,
      fetchFn: deps.fetchFn,
    }),
    validateAasa(host, {
      bundleId: input.bundleId,
      testPath,
      timeoutMs: input.timeoutMs,
      fetchFn: deps.fetchFn,
    }),
  ]);

  return {
    domain: host,
    ...(testPath ? { testedPath: testPath } : {}),
    overallStatus: worstStatus(assetLinks.status, aasa.status),
    assetLinks,
    aasa,
  };
}
