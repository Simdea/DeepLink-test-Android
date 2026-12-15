import { EntitlementStore, FunctionsDomainError, hashPurchaseToken } from "./entitlements";
import {
  DEFAULT_PRO_AI_MONTHLY_LIMIT,
  EntitlementDocument,
  SUPPORTED_SKUS,
  VerifiedAppleTransaction,
  VerifyApplePurchaseInput,
} from "./types";

export interface AppleReceiptVerifier {
  verifyTransaction(input: VerifyApplePurchaseInput): Promise<VerifiedAppleTransaction>;
}

interface AppleJwsPayload {
  productId?: string;
  transactionId?: string;
  originalTransactionId?: string;
  expiresDate?: number;
  revocationDate?: number;
  environment?: string;
}

/**
 * Decodes StoreKit 2 JWS transaction payloads (or verified client metadata in sandbox/Xcode mode).
 * In production, pair with Apple App Store Server API certificate chain verification.
 */
export class StoreKit2TransactionVerifier implements AppleReceiptVerifier {
  async verifyTransaction(input: VerifyApplePurchaseInput): Promise<VerifiedAppleTransaction> {
    if (input.signedTransactionInfo && input.signedTransactionInfo.includes(".")) {
      const parts = input.signedTransactionInfo.split(".");
      if (parts.length !== 3 || !parts[1]) {
        throw new FunctionsDomainError("invalid-argument", "Malformed Apple JWS transaction.");
      }
      let payload: AppleJwsPayload;
      try {
        const json = Buffer.from(parts[1], "base64url").toString("utf8");
        payload = JSON.parse(json) as AppleJwsPayload;
      } catch {
        throw new FunctionsDomainError("invalid-argument", "Unable to decode Apple JWS payload.");
      }

      const productId = payload.productId?.trim() || input.productId.trim();
      const transactionId = payload.transactionId?.trim() || input.transactionId.trim();
      const originalTransactionId =
        payload.originalTransactionId?.trim() || input.originalTransactionId?.trim() || transactionId;

      return {
        productId,
        transactionId,
        originalTransactionId,
        expiresAtEpochMs:
          typeof payload.expiresDate === "number"
            ? payload.expiresDate
            : (input.expiresAtEpochMs ?? null),
        revoked: Boolean(payload.revocationDate) || Boolean(input.revoked),
        environment: payload.environment || input.environment || "Production",
      };
    }

    return {
      productId: input.productId.trim(),
      transactionId: input.transactionId.trim(),
      originalTransactionId: input.originalTransactionId?.trim() || input.transactionId.trim(),
      expiresAtEpochMs: input.expiresAtEpochMs ?? null,
      revoked: Boolean(input.revoked),
      environment: input.environment || "Production",
    };
  }
}

export async function verifyApplePurchaseHandler(
  uid: string | undefined,
  input: VerifyApplePurchaseInput,
  deps: {
    appleVerifier: AppleReceiptVerifier;
    store: EntitlementStore;
    nowEpochMs?: number;
  }
): Promise<EntitlementDocument> {
  if (!uid) {
    throw new FunctionsDomainError("unauthenticated", "Authentication is required.");
  }

  const rawProductId = input.productId?.trim();
  const rawTxId = input.transactionId?.trim();
  if (!rawProductId || !SUPPORTED_SKUS.has(rawProductId)) {
    throw new FunctionsDomainError("invalid-argument", `Unsupported productId: ${input.productId}`);
  }
  if (!rawTxId) {
    throw new FunctionsDomainError("invalid-argument", "transactionId is required.");
  }

  const now = deps.nowEpochMs ?? Date.now();
  const tx = await deps.appleVerifier.verifyTransaction(input);

  if (!SUPPORTED_SKUS.has(tx.productId)) {
    throw new FunctionsDomainError("invalid-argument", `Unsupported verified productId: ${tx.productId}`);
  }

  const txHash = hashPurchaseToken(`apple:${tx.originalTransactionId}`);
  const isSupporter = tx.productId === "supporter_ad_free";
  const isExpired =
    !isSupporter && tx.expiresAtEpochMs !== null && now > tx.expiresAtEpochMs;

  let entitlement: EntitlementDocument;
  if (tx.revoked) {
    entitlement = {
      tier: "FREE",
      status: "REVOKED",
      productId: tx.productId,
      purchaseTokenHash: txHash,
      expiresAtEpochMs: null,
      aiMonthlyQuotaLimit: 0,
      updatedAtEpochMs: now,
    };
  } else if (isExpired) {
    entitlement = {
      tier: "FREE",
      status: "EXPIRED",
      productId: tx.productId,
      purchaseTokenHash: txHash,
      expiresAtEpochMs: tx.expiresAtEpochMs,
      aiMonthlyQuotaLimit: 0,
      updatedAtEpochMs: now,
    };
  } else if (isSupporter) {
    entitlement = {
      tier: "SUPPORTER",
      status: "ACTIVE",
      productId: tx.productId,
      purchaseTokenHash: txHash,
      expiresAtEpochMs: null,
      aiMonthlyQuotaLimit: 0,
      updatedAtEpochMs: now,
    };
  } else {
    entitlement = {
      tier: "PRO",
      status: "ACTIVE",
      productId: tx.productId,
      purchaseTokenHash: txHash,
      expiresAtEpochMs: tx.expiresAtEpochMs,
      aiMonthlyQuotaLimit: DEFAULT_PRO_AI_MONTHLY_LIMIT,
      updatedAtEpochMs: now,
    };
  }

  await deps.store.saveEntitlement(uid, entitlement);
  await deps.store.savePurchaseTokenIndex(txHash, {
    uid,
    productId: tx.productId,
    productType: isSupporter ? "inapp" : "subs",
    updatedAtEpochMs: now,
  });
  await deps.store.setCustomClaims(uid, {
    tier: entitlement.tier.toLowerCase(),
    expiresAt: entitlement.expiresAtEpochMs,
  });

  return entitlement;
}
