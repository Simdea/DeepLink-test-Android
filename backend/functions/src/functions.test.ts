import { createHmac } from "crypto";
import { describe, expect, it } from "vitest";
import { StoreKit2TransactionVerifier, verifyApplePurchaseHandler } from "./appleBilling";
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
  WorkspaceStore,
  handleStripeWebhookHandler,
  hasWorkspacePermission,
  manageWorkspaceMemberHandler,
} from "./teams";
import {
  EntitlementDocument,
  LinkMonitorDocument,
  PlayProductPurchaseResponse,
  PlaySubscriptionV2Response,
  PurchaseTokenIndexDoc,
  WorkspaceDocument,
  WorkspaceMemberDocument,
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

class InMemoryWorkspaceStore implements WorkspaceStore {
  workspaces = new Map<string, WorkspaceDocument>();
  members = new Map<string, Map<string, WorkspaceMemberDocument>>();

  async getWorkspace(workspaceId: string): Promise<WorkspaceDocument | null> {
    return this.workspaces.get(workspaceId) ?? null;
  }

  async saveWorkspace(
    workspaceId: string,
    doc: Partial<WorkspaceDocument> & { id: string }
  ): Promise<void> {
    const existing = this.workspaces.get(workspaceId) ?? {
      id: workspaceId,
      name: "Workspace",
      plan: "FREE" as const,
      seatLimit: 1,
      ownerUid: "",
      billingStatus: "ACTIVE" as const,
      updatedAtEpochMs: 0,
    };
    this.workspaces.set(workspaceId, { ...existing, ...doc });
  }

  async findWorkspaceByStripeSubscription(subscriptionId: string): Promise<WorkspaceDocument | null> {
    for (const ws of this.workspaces.values()) {
      if (ws.stripeSubscriptionId === subscriptionId) return ws;
    }
    return null;
  }

  async getMember(workspaceId: string, uid: string): Promise<WorkspaceMemberDocument | null> {
    return this.members.get(workspaceId)?.get(uid) ?? null;
  }

  async listMembers(workspaceId: string): Promise<WorkspaceMemberDocument[]> {
    return Array.from(this.members.get(workspaceId)?.values() ?? []);
  }

  async saveMember(workspaceId: string, member: WorkspaceMemberDocument): Promise<void> {
    const map = this.members.get(workspaceId) ?? new Map<string, WorkspaceMemberDocument>();
    map.set(member.uid, member);
    this.members.set(workspaceId, map);
  }

  async removeMember(workspaceId: string, uid: string): Promise<void> {
    this.members.get(workspaceId)?.delete(uid);
  }
}

function signStripePayload(rawBody: string, secret: string, timestampSec: number): string {
  const sig = createHmac("sha256", secret)
    .update(`${timestampSec}.${rawBody}`, "utf8")
    .digest("hex");
  return `t=${timestampSec},v1=${sig}`;
}

describe("verifyApplePurchaseHandler", () => {
  it("verifies StoreKit 2 JWS transaction and writes cross-platform Pro entitlement", async () => {
    const store = new InMemoryEntitlementStore();
    const appleVerifier = new StoreKit2TransactionVerifier();
    const payloadB64 = Buffer.from(
      JSON.stringify({
        productId: "pro_annual",
        transactionId: "tx-100",
        originalTransactionId: "orig-100",
        expiresDate: 4_102_444_800_000,
        environment: "Sandbox",
      })
    ).toString("base64url");

    const doc = await verifyApplePurchaseHandler(
      "ios-user-1",
      {
        productId: "pro_annual",
        transactionId: "tx-100",
        signedTransactionInfo: `hdr.${payloadB64}.sig`,
      },
      { appleVerifier, store, nowEpochMs: 1_734_000_000_000 }
    );

    expect(doc.tier).toBe("PRO");
    expect(doc.status).toBe("ACTIVE");
    expect(doc.aiMonthlyQuotaLimit).toBe(300);
    expect(store.claims.get("ios-user-1")?.tier).toBe("pro");
  });

  it("revokes entitlement when StoreKit 2 JWS includes revocationDate", async () => {
    const store = new InMemoryEntitlementStore();
    const appleVerifier = new StoreKit2TransactionVerifier();
    const payloadB64 = Buffer.from(
      JSON.stringify({
        productId: "pro_monthly",
        transactionId: "tx-101",
        originalTransactionId: "orig-101",
        revocationDate: 1_734_000_001_000,
      })
    ).toString("base64url");

    const doc = await verifyApplePurchaseHandler(
      "ios-user-2",
      {
        productId: "pro_monthly",
        transactionId: "tx-101",
        signedTransactionInfo: `hdr.${payloadB64}.sig`,
      },
      { appleVerifier, store, nowEpochMs: 1_734_000_002_000 }
    );

    expect(doc.tier).toBe("FREE");
    expect(doc.status).toBe("REVOKED");
  });
});

describe("Stripe Team Billing & Workspace RBAC", () => {
  it("processes checkout.session.completed and subscription deletion via Stripe webhook", async () => {
    const workspaceStore = new InMemoryWorkspaceStore();
    const entitlementStore = new InMemoryEntitlementStore();
    const secret = "whsec_test_123";
    const nowMs = 1_734_000_000_000;
    const tsSec = Math.floor(nowMs / 1000);

    const checkoutBody = JSON.stringify({
      id: "evt_1",
      type: "checkout.session.completed",
      data: {
        object: {
          customer: "cus_abc",
          subscription: "sub_abc",
          metadata: {
            workspaceId: "ws-team-1",
            workspaceName: "Acme Mobile QA",
            ownerUid: "owner-1",
            seatLimit: "8",
          },
        },
      },
    });

    const checkoutResult = await handleStripeWebhookHandler(
      checkoutBody,
      signStripePayload(checkoutBody, secret, tsSec),
      { webhookSecret: secret, workspaceStore, entitlementStore, nowEpochMs: nowMs }
    );

    expect(checkoutResult).toEqual({
      handled: true,
      eventType: "checkout.session.completed",
      workspaceId: "ws-team-1",
    });

    const ws = await workspaceStore.getWorkspace("ws-team-1");
    expect(ws?.plan).toBe("TEAM");
    expect(ws?.seatLimit).toBe(8);
    expect(ws?.billingStatus).toBe("ACTIVE");
    expect((await workspaceStore.getMember("ws-team-1", "owner-1"))?.role).toBe("OWNER");
    expect((await entitlementStore.getEntitlement("owner-1"))?.tier).toBe("TEAM");
    expect((await entitlementStore.getEntitlement("owner-1"))?.aiMonthlyQuotaLimit).toBe(1000);

    // Cancel subscription via Stripe webhook
    const deleteBody = JSON.stringify({
      id: "evt_2",
      type: "customer.subscription.deleted",
      data: {
        object: {
          id: "sub_abc",
          customer: "cus_abc",
        },
      },
    });

    await handleStripeWebhookHandler(
      deleteBody,
      signStripePayload(deleteBody, secret, tsSec + 5),
      { webhookSecret: secret, workspaceStore, entitlementStore, nowEpochMs: nowMs + 5000 }
    );

    const updatedWs = await workspaceStore.getWorkspace("ws-team-1");
    expect(updatedWs?.plan).toBe("FREE");
    expect(updatedWs?.seatLimit).toBe(1);
    expect(updatedWs?.billingStatus).toBe("CANCELED");
    expect((await entitlementStore.getEntitlement("owner-1"))?.tier).toBe("FREE");
  });

  it("rejects tampered Stripe webhook signatures", async () => {
    const workspaceStore = new InMemoryWorkspaceStore();
    const entitlementStore = new InMemoryEntitlementStore();

    await expect(
      handleStripeWebhookHandler(
        "{}",
        "t=1734000000,v1=deadbeef",
        { webhookSecret: "whsec_real", workspaceStore, entitlementStore, nowEpochMs: 1_734_000_000_000 }
      )
    ).rejects.toMatchObject({ code: "permission-denied" });
  });

  it("enforces workspace RBAC permissions and seat limits", async () => {
    expect(hasWorkspacePermission("OWNER", "manage_members")).toBe(true);
    expect(hasWorkspacePermission("EDITOR", "write_collection")).toBe(true);
    expect(hasWorkspacePermission("EDITOR", "manage_members")).toBe(false);
    expect(hasWorkspacePermission("TESTER", "record_test_run")).toBe(true);
    expect(hasWorkspacePermission("TESTER", "write_collection")).toBe(false);

    const workspaceStore = new InMemoryWorkspaceStore();
    await workspaceStore.saveWorkspace("ws-1", {
      id: "ws-1",
      name: "Mobile QA",
      plan: "TEAM",
      seatLimit: 2,
      ownerUid: "owner-1",
      billingStatus: "ACTIVE",
      updatedAtEpochMs: 1000,
    });
    await workspaceStore.saveMember("ws-1", {
      uid: "owner-1",
      role: "OWNER",
      addedAtEpochMs: 1000,
    });

    // Non-owner cannot add members
    await expect(
      manageWorkspaceMemberHandler(
        "random-user",
        { action: "upsert", workspaceId: "ws-1", targetUid: "editor-1", role: "EDITOR" },
        { workspaceStore }
      )
    ).rejects.toMatchObject({ code: "permission-denied" });

    // Owner adds 2nd seat successfully
    const res = await manageWorkspaceMemberHandler(
      "owner-1",
      { action: "upsert", workspaceId: "ws-1", targetUid: "editor-1", role: "EDITOR" },
      { workspaceStore }
    );
    expect(res).toEqual({ activeSeats: 2, seatLimit: 2 });

    // Adding 3rd seat fails with resource-exhausted
    await expect(
      manageWorkspaceMemberHandler(
        "owner-1",
        { action: "upsert", workspaceId: "ws-1", targetUid: "tester-2", role: "TESTER" },
        { workspaceStore }
      )
    ).rejects.toMatchObject({ code: "resource-exhausted" });
  });
});
