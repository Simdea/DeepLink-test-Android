import { describe, expect, it } from "vitest";
import {
  EntitlementStore,
  FunctionsDomainError,
  consumeAiQuotaHandler,
  handlePlayRtdnHandler,
  hashPurchaseToken,
  verifyPlayPurchaseHandler,
} from "./entitlements";
import { MonitorStore, PushNotifier, runScheduledLinkMonitorsHandler } from "./monitors";
import { PlayDeveloperApiClient } from "./playBilling";
import {
  EntitlementDocument,
  LinkMonitorDocument,
  PlayProductPurchaseResponse,
  PlaySubscriptionV2Response,
  PurchaseTokenIndexDoc,
} from "./types";

class FakePlayClient implements PlayDeveloperApiClient {
  productResponse: PlayProductPurchaseResponse = { purchaseState: 0 };
  subscriptionResponse: PlaySubscriptionV2Response = {
    subscriptionState: "SUBSCRIPTION_STATE_ACTIVE",
    lineItems: [{ productId: "pro_monthly", expiryTime: "2099-01-01T00:00:00Z" }],
  };

  async getProductPurchase(): Promise<PlayProductPurchaseResponse> {
    return this.productResponse;
  }

  async getSubscriptionV2(): Promise<PlaySubscriptionV2Response> {
    return this.subscriptionResponse;
  }
}

class InMemoryEntitlementStore implements EntitlementStore {
  entitlements = new Map<string, EntitlementDocument>();
  claims = new Map<string, Record<string, unknown>>();
  tokenIndex = new Map<string, PurchaseTokenIndexDoc>();
  usage = new Map<string, number>();

  async getEntitlement(uid: string): Promise<EntitlementDocument | null> {
    return this.entitlements.get(uid) ?? null;
  }

  async saveEntitlement(uid: string, doc: EntitlementDocument): Promise<void> {
    this.entitlements.set(uid, doc);
  }

  async setCustomClaims(uid: string, claims: Record<string, unknown>): Promise<void> {
    this.claims.set(uid, claims);
  }

  async savePurchaseTokenIndex(tokenHash: string, doc: PurchaseTokenIndexDoc): Promise<void> {
    this.tokenIndex.set(tokenHash, doc);
  }

  async getPurchaseTokenIndex(tokenHash: string): Promise<PurchaseTokenIndexDoc | null> {
    return this.tokenIndex.get(tokenHash) ?? null;
  }

  async incrementAiUsage(
    uid: string,
    monthKey: string,
    limit: number
  ): Promise<{ aiCalls: number; remaining: number }> {
    const key = `${uid}:${monthKey}`;
    const current = this.usage.get(key) ?? 0;
    if (current >= limit) {
      throw new FunctionsDomainError("resource-exhausted", "Monthly AI quota exceeded");
    }
    const next = current + 1;
    this.usage.set(key, next);
    return { aiCalls: next, remaining: limit - next };
  }
}

describe("Play Billing verification & RTDN", () => {
  it("verifies supporter INAPP purchase, writes entitlement, token index, and custom claims", async () => {
    const playClient = new FakePlayClient();
    const store = new InMemoryEntitlementStore();

    const doc = await verifyPlayPurchaseHandler(
      "user-1",
      { productId: "supporter_ad_free", purchaseToken: "tok-inapp", productType: "inapp" },
      { playClient, store, nowEpochMs: 1000 }
    );

    expect(doc.tier).toBe("SUPPORTER");
    expect(doc.status).toBe("ACTIVE");
    expect(store.claims.get("user-1")).toEqual({ tier: "supporter", expiresAt: null });
    expect(store.tokenIndex.get(hashPurchaseToken("tok-inapp"))?.uid).toBe("user-1");
  });

  it("verifies pro SUBS purchase and handles RTDN revocation cleanly", async () => {
    const playClient = new FakePlayClient();
    const store = new InMemoryEntitlementStore();

    const proDoc = await verifyPlayPurchaseHandler(
      "user-2",
      { productId: "pro_monthly", purchaseToken: "tok-pro", productType: "subs" },
      { playClient, store, nowEpochMs: 1000 }
    );
    expect(proDoc.tier).toBe("PRO");
    expect(proDoc.aiMonthlyQuotaLimit).toBe(300);
    expect(store.claims.get("user-2")?.tier).toBe("pro");

    // Simulate voided/revoked RTDN event
    const rtdnResult = await handlePlayRtdnHandler(
      {
        packageName: "com.simdea.deeplinktester",
        voidedPurchaseNotification: { purchaseToken: "tok-pro", orderId: "GPA.123" },
      },
      { playClient, store, nowEpochMs: 2000 }
    );

    expect(rtdnResult.handled).toBe(true);
    expect(rtdnResult.entitlement?.tier).toBe("FREE");
    expect(rtdnResult.entitlement?.status).toBe("REVOKED");
    expect(store.claims.get("user-2")).toEqual({ tier: "free", expiresAt: null });
  });

  it("rejects unauthenticated or invalid SKU calls", async () => {
    const playClient = new FakePlayClient();
    const store = new InMemoryEntitlementStore();

    await expect(
      verifyPlayPurchaseHandler(
        undefined,
        { productId: "pro_monthly", purchaseToken: "t", productType: "subs" },
        { playClient, store }
      )
    ).rejects.toMatchObject({ code: "unauthenticated" });

    await expect(
      verifyPlayPurchaseHandler(
        "user-1",
        { productId: "invalid_sku", purchaseToken: "t", productType: "subs" },
        { playClient, store }
      )
    ).rejects.toMatchObject({ code: "invalid-argument" });
  });
});

describe("consumeAiQuotaHandler", () => {
  it("tracks monthly usage for Pro users and enforces the monthly limit", async () => {
    const store = new InMemoryEntitlementStore();
    await store.saveEntitlement("pro-user", {
      tier: "PRO",
      status: "ACTIVE",
      productId: "pro_annual",
      expiresAtEpochMs: Date.UTC(2099, 0, 1),
      aiMonthlyQuotaLimit: 2,
      updatedAtEpochMs: 1000,
    });

    const fixedDate = new Date("2026-12-15T12:00:00Z");
    const first = await consumeAiQuotaHandler("pro-user", { store, now: fixedDate });
    expect(first).toEqual({ tier: "PRO", used: 1, limit: 2, remaining: 1, monthKey: "2026-12" });

    const second = await consumeAiQuotaHandler("pro-user", { store, now: fixedDate });
    expect(second.remaining).toBe(0);

    await expect(
      consumeAiQuotaHandler("pro-user", { store, now: fixedDate })
    ).rejects.toMatchObject({ code: "resource-exhausted" });
  });

  it("denies Free users", async () => {
    const store = new InMemoryEntitlementStore();
    await store.saveEntitlement("free-user", {
      tier: "FREE",
      status: "ACTIVE",
      productId: null,
      expiresAtEpochMs: null,
      aiMonthlyQuotaLimit: 0,
      updatedAtEpochMs: 1000,
    });

    await expect(consumeAiQuotaHandler("free-user", { store })).rejects.toMatchObject({
      code: "permission-denied",
    });
  });
});

describe("runScheduledLinkMonitorsHandler", () => {
  it("checks Pro monitors and dispatches FCM alert on broken assetlinks", async () => {
    const monitors: LinkMonitorDocument[] = [
      {
        id: "m1",
        uid: "pro-1",
        domain: "broken.example.com",
        expectedPackage: "com.simdea.deeplinktester",
        testUrl: "https://broken.example.com/item/1",
        frequency: "DAILY",
        lastStatus: "HEALTHY",
        lastCheckedAt: null,
        updatedAt: 1000,
      },
      {
        id: "m2",
        uid: "free-1",
        domain: "skipped.example.com",
        testUrl: "https://skipped.example.com",
        frequency: "DAILY",
        lastStatus: "UNKNOWN",
        lastCheckedAt: null,
        updatedAt: 1000,
      },
    ];

    const updatedStatuses = new Map<string, string>();
    const sentAlerts: Array<{ domain: string; status: string; error: string }> = [];

    const store: MonitorStore = {
      async listActiveMonitors() {
        return monitors;
      },
      async isUserProActive(uid) {
        return uid === "pro-1";
      },
      async updateMonitorStatus(_uid, monitorId, update) {
        updatedStatuses.set(monitorId, update.lastStatus);
      },
      async getUserFcmTokens() {
        return ["fcm-token-1"];
      },
    };

    const notifier: PushNotifier = {
      async sendMonitorAlert(_tokens, payload) {
        sentAlerts.push(payload);
      },
    };

    const fakeFetch: typeof fetch = async (input) => {
      const url = String(input);
      if (url.includes("assetlinks.json")) {
        return new Response(JSON.stringify([{ target: { package_name: "com.wrong.app" } }]), {
          status: 200,
        });
      }
      if (url.includes("apple-app-site-association")) {
        return new Response(JSON.stringify({ applinks: { details: [] } }), { status: 200 });
      }
      return new Response("OK", { status: 200 });
    };

    const summary = await runScheduledLinkMonitorsHandler({
      store,
      notifier,
      fetchImpl: fakeFetch,
      nowEpochMs: 5000,
    });

    expect(summary).toEqual({ checked: 1, alertsSent: 1, skipped: 1 });
    expect(updatedStatuses.get("m1")).toBe("BROKEN");
    expect(sentAlerts).toHaveLength(1);
    expect(sentAlerts[0].domain).toBe("broken.example.com");
    expect(sentAlerts[0].status).toBe("BROKEN");
  });
});
