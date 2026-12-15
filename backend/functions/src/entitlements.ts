import { createHash } from "crypto";
import { PlayDeveloperApiClient, mapInAppPurchaseToEntitlement, mapSubscriptionV2ToEntitlement, resolvePackageName } from "./playBilling";
import {
  DEFAULT_PRO_AI_MONTHLY_LIMIT,
  DEFAULT_TEAM_AI_MONTHLY_LIMIT,
  EntitlementDocument,
  PlayDeveloperNotification,
  PlayProductType,
  PurchaseTokenIndexDoc,
  SUPPORTED_SKUS,
  VerifyPlayPurchaseInput,
} from "./types";

export class FunctionsDomainError extends Error {
  constructor(
    public readonly code:
      | "unauthenticated"
      | "invalid-argument"
      | "permission-denied"
      | "resource-exhausted"
      | "not-found",
    message: string
  ) {
    super(message);
  }
}

export interface EntitlementStore {
  getEntitlement(uid: string): Promise<EntitlementDocument | null>;
  saveEntitlement(uid: string, doc: EntitlementDocument): Promise<void>;
  setCustomClaims(uid: string, claims: Record<string, unknown>): Promise<void>;
  savePurchaseTokenIndex(tokenHash: string, doc: PurchaseTokenIndexDoc): Promise<void>;
  getPurchaseTokenIndex(tokenHash: string): Promise<PurchaseTokenIndexDoc | null>;
  incrementAiUsage(
    uid: string,
    monthKey: string,
    limit: number,
    nowEpochMs: number
  ): Promise<{ aiCalls: number; remaining: number }>;
}

export function hashPurchaseToken(purchaseToken: string): string {
  return createHash("sha256").update(purchaseToken).digest("hex");
}

export function currentUtcMonthKey(now: Date = new Date()): string {
  const year = now.getUTCFullYear();
  const month = String(now.getUTCMonth() + 1).padStart(2, "0");
  return `${year}-${month}`;
}

export async function verifyPlayPurchaseHandler(
  uid: string | undefined,
  input: VerifyPlayPurchaseInput,
  deps: {
    playClient: PlayDeveloperApiClient;
    store: EntitlementStore;
    nowEpochMs?: number;
  }
): Promise<EntitlementDocument> {
  if (!uid) {
    throw new FunctionsDomainError("unauthenticated", "Authentication is required.");
  }

  const productId = input.productId?.trim();
  const purchaseToken = input.purchaseToken?.trim();
  const normalizedType = input.productType?.trim().toLowerCase() as PlayProductType;

  if (!productId || !SUPPORTED_SKUS.has(productId)) {
    throw new FunctionsDomainError("invalid-argument", `Unsupported productId: ${input.productId}`);
  }
  if (!purchaseToken) {
    throw new FunctionsDomainError("invalid-argument", "purchaseToken is required.");
  }
  if (normalizedType !== "inapp" && normalizedType !== "subs") {
    throw new FunctionsDomainError("invalid-argument", "productType must be 'inapp' or 'subs'.");
  }

  const now = deps.nowEpochMs ?? Date.now();
  const packageName = resolvePackageName();
  const tokenHash = hashPurchaseToken(purchaseToken);

  let entitlement: EntitlementDocument;
  if (normalizedType === "inapp") {
    const purchase = await deps.playClient.getProductPurchase(packageName, productId, purchaseToken);
    entitlement = mapInAppPurchaseToEntitlement(productId, purchase, tokenHash, now);
  } else {
    const sub = await deps.playClient.getSubscriptionV2(packageName, purchaseToken);
    entitlement = mapSubscriptionV2ToEntitlement(productId, sub, tokenHash, now);
  }

  await deps.store.saveEntitlement(uid, entitlement);
  await deps.store.savePurchaseTokenIndex(tokenHash, {
    uid,
    productId: entitlement.productId ?? productId,
    productType: normalizedType,
    updatedAtEpochMs: now,
  });
  await deps.store.setCustomClaims(uid, {
    tier: entitlement.tier.toLowerCase(),
    expiresAt: entitlement.expiresAtEpochMs,
  });

  return entitlement;
}

export async function handlePlayRtdnHandler(
  notification: PlayDeveloperNotification,
  deps: {
    playClient: PlayDeveloperApiClient;
    store: EntitlementStore;
    nowEpochMs?: number;
  }
): Promise<{ handled: boolean; reason: string; uid?: string; entitlement?: EntitlementDocument }> {
  if (notification.testNotification) {
    return { handled: true, reason: "test_notification" };
  }

  const now = deps.nowEpochMs ?? Date.now();
  const packageName = resolvePackageName(notification.packageName);

  const subNotif = notification.subscriptionNotification;
  const oneTimeNotif = notification.oneTimeProductNotification;
  const voidedNotif = notification.voidedPurchaseNotification;

  const purchaseToken =
    subNotif?.purchaseToken || oneTimeNotif?.purchaseToken || voidedNotif?.purchaseToken;
  if (!purchaseToken) {
    return { handled: false, reason: "missing_purchase_token" };
  }

  const tokenHash = hashPurchaseToken(purchaseToken);
  const index = await deps.store.getPurchaseTokenIndex(tokenHash);
  if (!index) {
    return { handled: false, reason: "unknown_purchase_token" };
  }

  if (voidedNotif) {
    const revoked: EntitlementDocument = {
      tier: "FREE",
      status: "REVOKED",
      productId: index.productId,
      purchaseTokenHash: tokenHash,
      expiresAtEpochMs: null,
      aiMonthlyQuotaLimit: 0,
      updatedAtEpochMs: now,
    };
    await deps.store.saveEntitlement(index.uid, revoked);
    await deps.store.setCustomClaims(index.uid, { tier: "free", expiresAt: null });
    return { handled: true, reason: "voided_purchase", uid: index.uid, entitlement: revoked };
  }

  const productType: PlayProductType = subNotif ? "subs" : oneTimeNotif ? "inapp" : index.productType;
  const productId = subNotif?.subscriptionId || oneTimeNotif?.sku || index.productId;

  const entitlement =
    productType === "inapp"
      ? mapInAppPurchaseToEntitlement(
          productId,
          await deps.playClient.getProductPurchase(packageName, productId, purchaseToken),
          tokenHash,
          now
        )
      : mapSubscriptionV2ToEntitlement(
          productId,
          await deps.playClient.getSubscriptionV2(packageName, purchaseToken),
          tokenHash,
          now
        );

  await deps.store.saveEntitlement(index.uid, entitlement);
  await deps.store.setCustomClaims(index.uid, {
    tier: entitlement.tier.toLowerCase(),
    expiresAt: entitlement.expiresAtEpochMs,
  });

  return {
    handled: true,
    reason: productType === "subs" ? "subscription_updated" : "inapp_updated",
    uid: index.uid,
    entitlement,
  };
}

export async function consumeAiQuotaHandler(
  uid: string | undefined,
  deps: {
    store: EntitlementStore;
    now?: Date;
  }
): Promise<{ tier: string; used: number; limit: number; remaining: number; monthKey: string }> {
  if (!uid) {
    throw new FunctionsDomainError("unauthenticated", "Authentication is required.");
  }

  const now = deps.now ?? new Date();
  const nowMs = now.getTime();
  const entitlement = await deps.store.getEntitlement(uid);

  if (!entitlement || (entitlement.tier !== "PRO" && entitlement.tier !== "TEAM")) {
    throw new FunctionsDomainError(
      "permission-denied",
      "An active Pro or Team subscription is required for Managed Cloud AI."
    );
  }

  if (entitlement.status === "REVOKED" || entitlement.status === "EXPIRED") {
    throw new FunctionsDomainError("permission-denied", "Subscription is no longer active.");
  }

  if (entitlement.expiresAtEpochMs !== null && nowMs > entitlement.expiresAtEpochMs) {
    throw new FunctionsDomainError("permission-denied", "Subscription has expired.");
  }

  const limit =
    entitlement.aiMonthlyQuotaLimit > 0
      ? entitlement.aiMonthlyQuotaLimit
      : entitlement.tier === "TEAM"
        ? DEFAULT_TEAM_AI_MONTHLY_LIMIT
        : DEFAULT_PRO_AI_MONTHLY_LIMIT;

  const monthKey = currentUtcMonthKey(now);
  const result = await deps.store.incrementAiUsage(uid, monthKey, limit, nowMs);

  return {
    tier: entitlement.tier,
    used: result.aiCalls,
    limit,
    remaining: result.remaining,
    monthKey,
  };
}
