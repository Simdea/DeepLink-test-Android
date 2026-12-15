export type UserAgentPreset = "android" | "ios" | "desktop" | "bot";

export const USER_AGENT_PRESETS: Record<UserAgentPreset, string> = {
  android:
    "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
  ios: "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1",
  desktop:
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
  bot: "Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)",
};

export interface DecodedAttribution {
  url: string;
  utm: Record<string, string>;
  branch: Record<string, string>;
  appsflyer: Record<string, string>;
  adjust: Record<string, string>;
  nestedUrls: DecodedAttribution[];
  doubleEncodedFlags: string[];
}

export interface RedirectHop {
  hopIndex: number;
  url: string;
  statusCode: number | null;
  location: string | null;
  contentType: string | null;
  latencyMs: number;
  hintType:
    | "http_redirect"
    | "html_meta_refresh"
    | "js_redirect"
    | "custom_scheme_handoff"
    | "terminal"
    | "loop_detected"
    | "error";
  httpsDowngrade: boolean;
  queryParams: Record<string, string>;
  addedParams: string[];
  droppedParams: string[];
  attribution: DecodedAttribution;
  error?: string;
}

export interface TraceRedirectsInput {
  url: string;
  userAgent?: UserAgentPreset | string;
  maxHops?: number;
  timeoutMs?: number;
}

export interface TraceRedirectsResult {
  initialUrl: string;
  finalUrl: string;
  userAgent: string;
  totalHops: number;
  totalLatencyMs: number;
  loopDetected: boolean;
  hasHttpsDowngrade: boolean;
  customSchemeHandoff?: string;
  hops: RedirectHop[];
  aggregatedAttribution: DecodedAttribution;
}

const UTM_KEYS = new Set([
  "utm_source",
  "utm_medium",
  "utm_campaign",
  "utm_term",
  "utm_content",
  "utm_id",
]);

const BRANCH_KEYS = new Set([
  "$deeplink_path",
  "$android_url",
  "$ios_url",
  "$fallback_url",
  "~campaign",
  "~channel",
  "~feature",
  "~stage",
  "~tags",
]);

const APPSFLYER_KEYS = new Set([
  "pid",
  "c",
  "af_dp",
  "deep_link_value",
  "af_android_url",
  "af_ios_url",
  "af_web_dp",
  ...Array.from({ length: 10 }, (_, i) => `deep_link_sub${i + 1}`),
]);

const ADJUST_KEYS = new Set([
  "adj_t",
  "adj_campaign",
  "adj_adgroup",
  "adj_creative",
  "adj_deep_link",
  "adj_redirect",
  "adj_fallback",
]);

const NESTED_URL_KEYS = new Set([
  "link",
  "redirect_uri",
  "url",
  "continue",
  "target",
  "next",
  "af_dp",
  "$android_url",
  "$ios_url",
  "$fallback_url",
  "adj_deep_link",
  "adj_redirect",
]);

const DOUBLE_ENCODED_RAW_PATTERN = /%25(?:3A|2F|3F|26|3D|25)/i;
const STILL_ENCODED_URL_PATTERN = /%(?:3A|2F|3F|26|3D|25)/i;

export function extractQueryParams(rawUrl: string): Record<string, string> {
  const params: Record<string, string> = {};
  try {
    const parsed = new URL(rawUrl);
    for (const [k, v] of parsed.searchParams.entries()) {
      params[k] = v;
    }
  } catch {
    const qIdx = rawUrl.indexOf("?");
    if (qIdx !== -1) {
      const search = rawUrl.slice(qIdx + 1).split("#")[0] ?? "";
      const sp = new URLSearchParams(search);
      for (const [k, v] of sp.entries()) {
        params[k] = v;
      }
    }
  }
  return params;
}

export function decodeAttribution(
  rawUrl: string,
  depth = 0,
  maxDepth = 3,
): DecodedAttribution {
  const utm: Record<string, string> = {};
  const branch: Record<string, string> = {};
  const appsflyer: Record<string, string> = {};
  const adjust: Record<string, string> = {};
  const nestedUrls: DecodedAttribution[] = [];
  const doubleEncodedFlags: string[] = [];

  const qIdx = rawUrl.indexOf("?");
  if (qIdx !== -1) {
    const rawQuery = rawUrl.slice(qIdx + 1).split("#")[0] ?? "";
    if (DOUBLE_ENCODED_RAW_PATTERN.test(rawQuery)) {
      doubleEncodedFlags.push("query_string");
    }
    for (const pair of rawQuery.split("&")) {
      const eqIdx = pair.indexOf("=");
      if (eqIdx > 0) {
        const rawKey = decodeURIComponent(pair.slice(0, eqIdx));
        const rawVal = pair.slice(eqIdx + 1);
        if (DOUBLE_ENCODED_RAW_PATTERN.test(rawVal)) {
          doubleEncodedFlags.push(`param:${rawKey}`);
        }
      }
    }
  }

  const params = extractQueryParams(rawUrl);

  for (const [key, value] of Object.entries(params)) {
    if (DOUBLE_ENCODED_RAW_PATTERN.test(value)) {
      doubleEncodedFlags.push(`param:${key}`);
    }

    if (UTM_KEYS.has(key)) {
      utm[key] = value;
    } else if (BRANCH_KEYS.has(key)) {
      branch[key] = value;
    } else if (APPSFLYER_KEYS.has(key)) {
      appsflyer[key] = value;
    } else if (ADJUST_KEYS.has(key)) {
      adjust[key] = value;
    }

    if (depth < maxDepth && NESTED_URL_KEYS.has(key)) {
      let candidate = value;
      // Handle double-encoded nested URLs cleanly
      if (STILL_ENCODED_URL_PATTERN.test(candidate)) {
        try {
          const decodedOnce = decodeURIComponent(candidate);
          if (/^[a-zA-Z][a-zA-Z0-9+.-]*:\/\//.test(decodedOnce)) {
            doubleEncodedFlags.push(`param:${key}`);
            candidate = decodedOnce;
          }
        } catch {
          // keep original if malformed percent encoding
        }
      }
      if (/^[a-zA-Z][a-zA-Z0-9+.-]*:\/\//.test(candidate)) {
        nestedUrls.push(decodeAttribution(candidate, depth + 1, maxDepth));
      }
    }
  }

  return {
    url: rawUrl,
    utm,
    branch,
    appsflyer,
    adjust,
    nestedUrls,
    doubleEncodedFlags: Array.from(new Set(doubleEncodedFlags)),
  };
}

function detectHtmlRedirect(
  html: string,
): { url: string; hintType: "html_meta_refresh" | "js_redirect" } | null {
  const metaMatch = html.match(
    /<meta[^>]+http-equiv\s*=\s*["']?refresh["']?[^>]*content\s*=\s*["'][^"']*url\s*=\s*([^"'>\s]+)["']?/i,
  );
  if (metaMatch?.[1]) {
    return { url: metaMatch[1], hintType: "html_meta_refresh" };
  }

  const metaReverseMatch = html.match(
    /<meta[^>]+content\s*=\s*["'][^"']*url\s*=\s*([^"'>\s]+)["'][^>]*http-equiv\s*=\s*["']?refresh["']?/i,
  );
  if (metaReverseMatch?.[1]) {
    return { url: metaReverseMatch[1], hintType: "html_meta_refresh" };
  }

  const jsMatch = html.match(
    /(?:window\.location(?:\.href)?|location\.replace)\s*(?:=|\()\s*["']([^"']+)["']/i,
  );
  if (jsMatch?.[1]) {
    return { url: jsMatch[1], hintType: "js_redirect" };
  }

  return null;
}

function resolveUserAgent(ua?: UserAgentPreset | string): string {
  if (!ua) return USER_AGENT_PRESETS.android;
  if (ua in USER_AGENT_PRESETS) {
    return USER_AGENT_PRESETS[ua as UserAgentPreset];
  }
  return ua;
}

function isHttpUrl(target: string): boolean {
  return /^https?:\/\//i.test(target);
}

export async function traceRedirects(
  input: TraceRedirectsInput,
  deps: { fetchFn?: typeof fetch } = {},
): Promise<TraceRedirectsResult> {
  const fetchFn = deps.fetchFn ?? fetch;
  const userAgent = resolveUserAgent(input.userAgent);
  const maxHops = Math.min(Math.max(input.maxHops ?? 12, 1), 30);
  const timeoutMs = input.timeoutMs ?? 10_000;

  const hops: RedirectHop[] = [];
  const visited = new Set<string>();
  let currentUrl = input.url;
  let prevParams: Record<string, string> | null = null;
  let loopDetected = false;
  let hasHttpsDowngrade = false;
  let customSchemeHandoff: string | undefined;
  const traceStart = Date.now();

  for (let hopIndex = 0; hopIndex < maxHops; hopIndex++) {
    if (visited.has(currentUrl)) {
      loopDetected = true;
      const params = extractQueryParams(currentUrl);
      hops.push({
        hopIndex,
        url: currentUrl,
        statusCode: null,
        location: null,
        contentType: null,
        latencyMs: 0,
        hintType: "loop_detected",
        httpsDowngrade: false,
        queryParams: params,
        addedParams: [],
        droppedParams: [],
        attribution: decodeAttribution(currentUrl),
        error: `Redirect loop detected at ${currentUrl}`,
      });
      break;
    }
    visited.add(currentUrl);

    const queryParams = extractQueryParams(currentUrl);
    const addedParams = prevParams
      ? Object.keys(queryParams).filter((k) => !(k in prevParams!))
      : [];
    const droppedParams = prevParams
      ? Object.keys(prevParams).filter((k) => !(k in queryParams))
      : [];
    const attribution = decodeAttribution(currentUrl);

    if (!isHttpUrl(currentUrl)) {
      customSchemeHandoff = currentUrl;
      hops.push({
        hopIndex,
        url: currentUrl,
        statusCode: null,
        location: null,
        contentType: null,
        latencyMs: 0,
        hintType: "custom_scheme_handoff",
        httpsDowngrade: false,
        queryParams,
        addedParams,
        droppedParams,
        attribution,
      });
      break;
    }

    const hopStart = Date.now();
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);

    try {
      const res = await fetchFn(currentUrl, {
        method: "GET",
        redirect: "manual",
        signal: controller.signal,
        headers: {
          "User-Agent": userAgent,
          Accept: "text/html,application/xhtml+xml,application/json,*/*;q=0.8",
        },
      });
      const latencyMs = Date.now() - hopStart;
      const contentType = res.headers.get("content-type");
      const rawLocation = res.headers.get("location");

      let nextUrl: string | null = null;
      let hintType: RedirectHop["hintType"] = "terminal";

      if (res.status >= 300 && res.status < 400 && rawLocation) {
        if (!isHttpUrl(rawLocation) && /^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(rawLocation) && !rawLocation.startsWith("/")) {
          nextUrl = rawLocation;
          hintType = "custom_scheme_handoff";
          customSchemeHandoff = rawLocation;
        } else {
          nextUrl = new URL(rawLocation, currentUrl).toString();
          hintType = "http_redirect";
        }
      } else if (res.status === 200 && contentType && /text\/html/i.test(contentType)) {
        const body = await res.text();
        const htmlRedirect = detectHtmlRedirect(body);
        if (htmlRedirect) {
          hintType = htmlRedirect.hintType;
          if (!isHttpUrl(htmlRedirect.url) && /^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(htmlRedirect.url) && !htmlRedirect.url.startsWith("/")) {
            nextUrl = htmlRedirect.url;
            customSchemeHandoff = htmlRedirect.url;
          } else {
            nextUrl = new URL(htmlRedirect.url, currentUrl).toString();
          }
        }
      }

      const httpsDowngrade =
        currentUrl.startsWith("https://") &&
        nextUrl !== null &&
        nextUrl.startsWith("http://");
      if (httpsDowngrade) {
        hasHttpsDowngrade = true;
      }

      hops.push({
        hopIndex,
        url: currentUrl,
        statusCode: res.status,
        location: nextUrl,
        contentType,
        latencyMs,
        hintType,
        httpsDowngrade,
        queryParams,
        addedParams,
        droppedParams,
        attribution,
      });

      if (!nextUrl) {
        break;
      }

      if (hintType === "custom_scheme_handoff") {
        // Record the handoff hop if not yet recorded, or stop cleanly
        const handoffParams = extractQueryParams(nextUrl);
        hops.push({
          hopIndex: hopIndex + 1,
          url: nextUrl,
          statusCode: null,
          location: null,
          contentType: null,
          latencyMs: 0,
          hintType: "custom_scheme_handoff",
          httpsDowngrade: false,
          queryParams: handoffParams,
          addedParams: Object.keys(handoffParams).filter((k) => !(k in queryParams)),
          droppedParams: Object.keys(queryParams).filter((k) => !(k in handoffParams)),
          attribution: decodeAttribution(nextUrl),
        });
        currentUrl = nextUrl;
        break;
      }

      prevParams = queryParams;
      currentUrl = nextUrl;
    } catch (err) {
      hops.push({
        hopIndex,
        url: currentUrl,
        statusCode: null,
        location: null,
        contentType: null,
        latencyMs: Date.now() - hopStart,
        hintType: "error",
        httpsDowngrade: false,
        queryParams,
        addedParams,
        droppedParams,
        attribution,
        error: (err as Error).message,
      });
      break;
    } finally {
      clearTimeout(timer);
    }
  }

  const finalUrl = hops[hops.length - 1]?.url ?? input.url;

  return {
    initialUrl: input.url,
    finalUrl,
    userAgent,
    totalHops: hops.length,
    totalLatencyMs: Date.now() - traceStart,
    loopDetected,
    hasHttpsDowngrade,
    ...(customSchemeHandoff ? { customSchemeHandoff } : {}),
    hops,
    aggregatedAttribution: aggregateAttributions(hops, finalUrl),
  };
}

function aggregateAttributions(
  hops: RedirectHop[],
  finalUrl: string,
): DecodedAttribution {
  const utm: Record<string, string> = {};
  const branch: Record<string, string> = {};
  const appsflyer: Record<string, string> = {};
  const adjust: Record<string, string> = {};
  const nestedUrls: DecodedAttribution[] = [];
  const doubleEncodedFlags = new Set<string>();

  for (const hop of hops) {
    Object.assign(utm, hop.attribution.utm);
    Object.assign(branch, hop.attribution.branch);
    Object.assign(appsflyer, hop.attribution.appsflyer);
    Object.assign(adjust, hop.attribution.adjust);
    nestedUrls.push(...hop.attribution.nestedUrls);
    hop.attribution.doubleEncodedFlags.forEach((f) => doubleEncodedFlags.add(f));
  }

  return {
    url: finalUrl,
    utm,
    branch,
    appsflyer,
    adjust,
    nestedUrls,
    doubleEncodedFlags: Array.from(doubleEncodedFlags),
  };
}
