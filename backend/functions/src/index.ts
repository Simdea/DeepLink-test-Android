import * as admin from "firebase-admin";
import { HttpsError, onCall, onRequest } from "firebase-functions/v2/https";
import { onMessagePublished } from "firebase-functions/v2/pubsub";
import { onSchedule } from "firebase-functions/v2/scheduler";
import { StoreKit2TransactionVerifier, verifyApplePurchaseHandler } from "./appleBilling";
import {
  EntitlementStore,
  FunctionsDomainError,
  consumeAiQuotaHandler,
  handlePlayRtdnHandler,
  verifyPlayPurchaseHandler,
} from "./entitlements";
import { MonitorStore, PushNotifier, runScheduledLinkMonitorsHandler } from "./monitors";
import { GooglePlayDeveloperApiClient } from "./playBilling";
import {
  WorkspaceStore,
  handleStripeWebhookHandler,
  manageWorkspaceMemberHandler,
} from "./teams";
import {
  EntitlementDocument,
  LinkMonitorDocument,
  PlayDeveloperNotification,
  PurchaseTokenIndexDoc,
  VerifyApplePurchaseInput,
  VerifyPlayPurchaseInput,
  WorkspaceDocument,
  WorkspaceMemberDocument,
  WorkspaceRole,
} from "./types";

if (admin.apps.length === 0) {
  admin.initializeApp();
}

const db = admin.firestore();
const auth = admin.auth();
const messaging = admin.messaging();
const playClient = new GooglePlayDeveloperApiClient();

class FirestoreEntitlementStore implements EntitlementStore {
  async getEntitlement(uid: string): Promise<EntitlementDocument | null> {
    const snap = await db.doc(`users/${uid}/entitlement/current`).get();
    if (!snap.exists) return null;
    return snap.data() as EntitlementDocument;
  }

  async saveEntitlement(uid: string, doc: EntitlementDocument): Promise<void> {
    await db.doc(`users/${uid}/entitlement/current`).set(
      {
        ...doc,
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      },
      { merge: true }
    );
  }

  async setCustomClaims(uid: string, claims: Record<string, unknown>): Promise<void> {
    await auth.setCustomUserClaims(uid, claims);
  }

  async savePurchaseTokenIndex(tokenHash: string, doc: PurchaseTokenIndexDoc): Promise<void> {
    await db.doc(`playPurchaseTokens/${tokenHash}`).set(doc, { merge: true });
  }

  async getPurchaseTokenIndex(tokenHash: string): Promise<PurchaseTokenIndexDoc | null> {
    const snap = await db.doc(`playPurchaseTokens/${tokenHash}`).get();
    if (!snap.exists) return null;
    return snap.data() as PurchaseTokenIndexDoc;
  }

  async incrementAiUsage(
    uid: string,
    monthKey: string,
    limit: number,
    nowEpochMs: number
  ): Promise<{ aiCalls: number; remaining: number }> {
    const ref = db.doc(`users/${uid}/usage/${monthKey}`);
    return db.runTransaction(async (tx) => {
      const snap = await tx.get(ref);
      const current = snap.exists ? Number(snap.get("aiCalls") ?? 0) : 0;
      if (current >= limit) {
        throw new FunctionsDomainError(
          "resource-exhausted",
          `Monthly Managed AI quota (${limit}) exceeded.`
        );
      }
      const nextCalls = current + 1;
      tx.set(
        ref,
        {
          aiCalls: nextCalls,
          limit,
          updatedAtEpochMs: nowEpochMs,
        },
        { merge: true }
      );
      return {
        aiCalls: nextCalls,
        remaining: Math.max(0, limit - nextCalls),
      };
    });
  }
}

class FirestoreMonitorStore implements MonitorStore {
  async listActiveMonitors(): Promise<LinkMonitorDocument[]> {
    const snap = await db.collectionGroup("monitors").get();
    return snap.docs.map((doc) => {
      const uid = doc.ref.parent.parent?.id ?? "";
      const data = doc.data();
      return {
        id: doc.id,
        uid,
        domain: String(data.domain ?? ""),
        expectedPackage: (data.expectedPackage as string | null | undefined) ?? null,
        expectedSha256: (data.expectedSha256 as string | null | undefined) ?? null,
        testUrl: String(data.testUrl ?? ""),
        frequency: data.frequency === "HOURLY" ? "HOURLY" : "DAILY",
        lastStatus: (data.lastStatus as LinkMonitorDocument["lastStatus"]) ?? "UNKNOWN",
        lastCheckedAt: (data.lastCheckedAt as number | null | undefined) ?? null,
        lastError: (data.lastError as string | null | undefined) ?? null,
        updatedAt: Number(data.updatedAt ?? 0),
      };
    });
  }

  async isUserProActive(uid: string, nowEpochMs: number): Promise<boolean> {
    if (!uid) return false;
    const snap = await db.doc(`users/${uid}/entitlement/current`).get();
    if (!snap.exists) return false;
    const data = snap.data() as EntitlementDocument;
    if (data.tier !== "PRO" && data.tier !== "TEAM") return false;
    if (data.status === "REVOKED" || data.status === "EXPIRED") return false;
    if (data.expiresAtEpochMs && nowEpochMs > data.expiresAtEpochMs) return false;
    return true;
  }

  async updateMonitorStatus(
    uid: string,
    monitorId: string,
    update: {
      lastStatus: "HEALTHY" | "DEGRADED" | "BROKEN";
      lastCheckedAt: number;
      lastError: string | null;
      updatedAt: number;
    }
  ): Promise<void> {
    await db.doc(`users/${uid}/monitors/${monitorId}`).set(update, { merge: true });
  }

  async getUserFcmTokens(uid: string): Promise<string[]> {
    const snap = await db.collection(`users/${uid}/devices`).get();
    return snap.docs
      .map((doc) => doc.get("fcmToken"))
      .filter((t): t is string => typeof t === "string" && t.length > 0);
  }
}

class FcmPushNotifier implements PushNotifier {
  async sendMonitorAlert(
    tokens: string[],
    payload: { domain: string; status: "DEGRADED" | "BROKEN"; error: string }
  ): Promise<void> {
    if (tokens.length === 0) return;
    await messaging.sendEachForMulticast({
      tokens,
      notification: {
        title: `Link Monitor ${payload.status}: ${payload.domain}`,
        body: payload.error,
      },
      data: {
        domain: payload.domain,
        status: payload.status,
        body: payload.error,
      },
    });
  }
}

const entitlementStore = new FirestoreEntitlementStore();
const monitorStore = new FirestoreMonitorStore();
const pushNotifier = new FcmPushNotifier();
const appleVerifier = new StoreKit2TransactionVerifier();

class FirestoreWorkspaceStore implements WorkspaceStore {
  async getWorkspace(workspaceId: string): Promise<WorkspaceDocument | null> {
    const snap = await db.doc(`workspaces/${workspaceId}`).get();
    if (!snap.exists) return null;
    return { id: snap.id, ...(snap.data() as Omit<WorkspaceDocument, "id">) };
  }

  async saveWorkspace(
    workspaceId: string,
    doc: Partial<WorkspaceDocument> & { id: string }
  ): Promise<void> {
    await db.doc(`workspaces/${workspaceId}`).set(doc, { merge: true });
  }

  async findWorkspaceByStripeSubscription(subscriptionId: string): Promise<WorkspaceDocument | null> {
    const snap = await db
      .collection("workspaces")
      .where("stripeSubscriptionId", "==", subscriptionId)
      .limit(1)
      .get();
    if (snap.empty) return null;
    const first = snap.docs[0];
    return { id: first.id, ...(first.data() as Omit<WorkspaceDocument, "id">) };
  }

  async getMember(workspaceId: string, uid: string): Promise<WorkspaceMemberDocument | null> {
    const snap = await db.doc(`workspaces/${workspaceId}/members/${uid}`).get();
    if (!snap.exists) return null;
    return { uid: snap.id, ...(snap.data() as Omit<WorkspaceMemberDocument, "uid">) };
  }

  async listMembers(workspaceId: string): Promise<WorkspaceMemberDocument[]> {
    const snap = await db.collection(`workspaces/${workspaceId}/members`).get();
    return snap.docs.map((d) => ({
      uid: d.id,
      ...(d.data() as Omit<WorkspaceMemberDocument, "uid">),
    }));
  }

  async saveMember(workspaceId: string, member: WorkspaceMemberDocument): Promise<void> {
    await db.doc(`workspaces/${workspaceId}/members/${member.uid}`).set(member, { merge: true });
  }

  async removeMember(workspaceId: string, uid: string): Promise<void> {
    await db.doc(`workspaces/${workspaceId}/members/${uid}`).delete();
  }
}

const workspaceStore = new FirestoreWorkspaceStore();

function toHttpsError(err: unknown): HttpsError {
  if (err instanceof FunctionsDomainError) {
    return new HttpsError(err.code, err.message);
  }
  const message = err instanceof Error ? err.message : "Internal error";
  return new HttpsError("internal", message);
}

export const verifyPlayPurchase = onCall(async (request) => {
  try {
    const input = (request.data ?? {}) as VerifyPlayPurchaseInput;
    return await verifyPlayPurchaseHandler(request.auth?.uid, input, {
      playClient,
      store: entitlementStore,
    });
  } catch (err) {
    throw toHttpsError(err);
  }
});

export const handlePlayRtdn = onMessagePublished("play-rtdn", async (event) => {
  const rawBase64 = event.data?.message?.data;
  if (!rawBase64) return;
  const jsonStr = Buffer.from(rawBase64, "base64").toString("utf8");
  const notification = JSON.parse(jsonStr) as PlayDeveloperNotification;
  await handlePlayRtdnHandler(notification, {
    playClient,
    store: entitlementStore,
  });
});

export const consumeAiQuota = onCall(async (request) => {
  try {
    return await consumeAiQuotaHandler(request.auth?.uid, {
      store: entitlementStore,
    });
  } catch (err) {
    throw toHttpsError(err);
  }
});

export const runScheduledLinkMonitors = onSchedule("every 24 hours", async () => {
  await runScheduledLinkMonitorsHandler({
    store: monitorStore,
    notifier: pushNotifier,
  });
});

export const verifyApplePurchase = onCall(async (request) => {
  try {
    const input = (request.data ?? {}) as VerifyApplePurchaseInput;
    return await verifyApplePurchaseHandler(request.auth?.uid, input, {
      appleVerifier,
      store: entitlementStore,
    });
  } catch (err) {
    throw toHttpsError(err);
  }
});

export const manageWorkspaceMember = onCall(async (request) => {
  try {
    const input = (request.data ?? {}) as {
      action: "upsert" | "remove";
      workspaceId: string;
      targetUid: string;
      role?: WorkspaceRole;
      email?: string | null;
    };
    return await manageWorkspaceMemberHandler(request.auth?.uid, input, {
      workspaceStore,
    });
  } catch (err) {
    throw toHttpsError(err);
  }
});

export const handleStripeWebhook = onRequest(async (req, res) => {
  try {
    const webhookSecret = process.env.STRIPE_WEBHOOK_SECRET ?? "";
    const signatureHeader = req.header("stripe-signature");
    const rawBody = req.rawBody ? req.rawBody.toString("utf8") : JSON.stringify(req.body ?? {});
    const result = await handleStripeWebhookHandler(rawBody, signatureHeader, {
      webhookSecret,
      workspaceStore,
      entitlementStore,
    });
    res.status(200).json(result);
  } catch (err) {
    if (err instanceof FunctionsDomainError) {
      const status = err.code === "permission-denied" ? 403 : 400;
      res.status(status).json({ error: err.message });
      return;
    }
    res.status(500).json({ error: err instanceof Error ? err.message : "Webhook error" });
  }
});
