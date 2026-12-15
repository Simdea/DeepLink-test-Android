import { LinkMonitorDocument } from "./types";

export interface MonitorCheckOutcome {
  status: "HEALTHY" | "DEGRADED" | "BROKEN";
  lastError: string | null;
}

export interface MonitorStore {
  listActiveMonitors(): Promise<LinkMonitorDocument[]>;
  isUserProActive(uid: string, nowEpochMs: number): Promise<boolean>;
  updateMonitorStatus(
    uid: string,
    monitorId: string,
    update: {
      lastStatus: "HEALTHY" | "DEGRADED" | "BROKEN";
      lastCheckedAt: number;
      lastError: string | null;
      updatedAt: number;
    }
  ): Promise<void>;
  getUserFcmTokens(uid: string): Promise<string[]>;
}

export interface PushNotifier {
  sendMonitorAlert(tokens: string[], payload: {
    domain: string;
    status: "DEGRADED" | "BROKEN";
    error: string;
  }): Promise<void>;
}

export async function checkSingleMonitor(
  monitor: LinkMonitorDocument,
  fetchImpl: typeof fetch = fetch
): Promise<MonitorCheckOutcome> {
  const domain = monitor.domain.trim().toLowerCase();
  const issues: string[] = [];

  // 1. Check /.well-known/assetlinks.json
  try {
    const assetLinksRes = await fetchImpl(`https://${domain}/.well-known/assetlinks.json`, {
      method: "GET",
      headers: { Accept: "application/json" },
    });
    if (!assetLinksRes.ok) {
      issues.push(`assetlinks.json returned HTTP ${assetLinksRes.status}`);
    } else {
      const json = (await assetLinksRes.json()) as unknown;
      if (!Array.isArray(json) || json.length === 0) {
        issues.push("assetlinks.json is not a non-empty JSON array");
      } else if (monitor.expectedPackage) {
        const hasPkg = json.some((entry) => {
          const target = (entry as Record<string, unknown>)?.target as
            | Record<string, unknown>
            | undefined;
          return target?.package_name === monitor.expectedPackage;
        });
        if (!hasPkg) {
          issues.push(`assetlinks.json missing package ${monitor.expectedPackage}`);
        }
      }
      if (monitor.expectedSha256 && Array.isArray(json)) {
        const expectedNorm = monitor.expectedSha256.trim().toUpperCase();
        const hasSha = json.some((entry) => {
          const target = (entry as Record<string, unknown>)?.target as
            | Record<string, unknown>
            | undefined;
          const prints = target?.sha256_cert_fingerprints;
          return (
            Array.isArray(prints) &&
            prints.some((fp) => typeof fp === "string" && fp.trim().toUpperCase() === expectedNorm)
          );
        });
        if (!hasSha) {
          issues.push("assetlinks.json missing expected SHA-256 fingerprint");
        }
      }
    }
  } catch (err) {
    issues.push(`assetlinks.json fetch failed: ${err instanceof Error ? err.message : String(err)}`);
  }

  // 2. Check /.well-known/apple-app-site-association
  try {
    const aasaRes = await fetchImpl(`https://${domain}/.well-known/apple-app-site-association`, {
      method: "GET",
      headers: { Accept: "application/json" },
    });
    if (!aasaRes.ok) {
      issues.push(`AASA returned HTTP ${aasaRes.status}`);
    } else {
      const aasaJson = (await aasaRes.json()) as Record<string, unknown>;
      if (!aasaJson || typeof aasaJson !== "object" || !("applinks" in aasaJson)) {
        issues.push("AASA missing 'applinks' key");
      }
    }
  } catch (err) {
    issues.push(`AASA fetch failed: ${err instanceof Error ? err.message : String(err)}`);
  }

  // 3. Check testUrl reachability
  try {
    const targetUrl = monitor.testUrl || `https://${domain}`;
    const linkRes = await fetchImpl(targetUrl, {
      method: "GET",
      redirect: "manual",
    });
    if (linkRes.status >= 500) {
      issues.push(`testUrl returned HTTP ${linkRes.status}`);
    }
  } catch (err) {
    issues.push(`testUrl unreachable: ${err instanceof Error ? err.message : String(err)}`);
  }

  if (issues.length === 0) {
    return { status: "HEALTHY", lastError: null };
  }

  const hasCriticalAssetFailure = issues.some(
    (msg) => msg.includes("assetlinks.json") || msg.includes("testUrl")
  );
  return {
    status: hasCriticalAssetFailure ? "BROKEN" : "DEGRADED",
    lastError: issues.join("; "),
  };
}

export async function runScheduledLinkMonitorsHandler(deps: {
  store: MonitorStore;
  notifier: PushNotifier;
  fetchImpl?: typeof fetch;
  nowEpochMs?: number;
}): Promise<{ checked: number; alertsSent: number; skipped: number }> {
  const now = deps.nowEpochMs ?? Date.now();
  const monitors = await deps.store.listActiveMonitors();
  let checked = 0;
  let alertsSent = 0;
  let skipped = 0;

  for (const monitor of monitors) {
    const isPro = await deps.store.isUserProActive(monitor.uid, now);
    if (!isPro) {
      skipped++;
      continue;
    }

    const outcome = await checkSingleMonitor(monitor, deps.fetchImpl);
    await deps.store.updateMonitorStatus(monitor.uid, monitor.id, {
      lastStatus: outcome.status,
      lastCheckedAt: now,
      lastError: outcome.lastError,
      updatedAt: now,
    });
    checked++;

    if (outcome.status !== "HEALTHY" && outcome.status !== monitor.lastStatus) {
      const tokens = await deps.store.getUserFcmTokens(monitor.uid);
      if (tokens.length > 0) {
        await deps.notifier.sendMonitorAlert(tokens, {
          domain: monitor.domain,
          status: outcome.status,
          error: outcome.lastError ?? "Link health check failed",
        });
        alertsSent++;
      }
    }
  }

  return { checked, alertsSent, skipped };
}
