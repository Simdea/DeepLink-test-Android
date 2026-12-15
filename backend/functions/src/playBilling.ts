import { GoogleAuth } from "google-auth-library";
import {
  ANDROID_PACKAGE_NAME,
  DEFAULT_PRO_AI_MONTHLY_LIMIT,
  EntitlementDocument,
  EntitlementStatus,
  PlayProductPurchaseResponse,
  PlaySubscriptionV2Response,
} from "./types";

export interface PlayDeveloperApiClient {
  getProductPurchase(
    packageName: string,
    productId: string,
    purchaseToken: string
  ): Promise<PlayProductPurchaseResponse>;

  getSubscriptionV2(
    packageName: string,
    purchaseToken: string
  ): Promise<PlaySubscriptionV2Response>;
}

export class GooglePlayDeveloperApiClient implements PlayDeveloperApiClient {
  private readonly auth: GoogleAuth;
  private readonly fetchImpl: typeof fetch;

  constructor(fetchImpl: typeof fetch = fetch) {
    this.auth = new GoogleAuth({
      scopes: ["https://www.googleapis.com/auth/androidpublisher"],
    });
    this.fetchImpl = fetchImpl;
  }

  async getProductPurchase(
    packageName: string,
    productId: string,
    purchaseToken: string
  ): Promise<PlayProductPurchaseResponse> {
    const url =
      `https://androidpublisher.googleapis.com/androidpublisher/v3/applications/` +
      `${encodeURIComponent(packageName)}/purchases/products/` +
      `${encodeURIComponent(productId)}/tokens/${encodeURIComponent(purchaseToken)}`;
    return this.authorizedGet<PlayProductPurchaseResponse>(url);
  }

  async getSubscriptionV2(
    packageName: string,
    purchaseToken: string
  ): Promise<PlaySubscriptionV2Response> {
    const url =
      `https://androidpublisher.googleapis.com/androidpublisher/v3/applications/` +
      `${encodeURIComponent(packageName)}/purchases/subscriptionsv2/tokens/` +
      `${encodeURIComponent(purchaseToken)}`;
    return this.authorizedGet<PlaySubscriptionV2Response>(url);
  }

  private async authorizedGet<T>(url: string): Promise<T> {
    const client = await this.auth.getClient();
    const tokenResponse = await client.getAccessToken();
    const accessToken = tokenResponse.token;
    if (!accessToken) {
      throw new Error("Failed to acquire Google Play Developer API access token.");
    }

    const res = await this.fetchImpl(url, {
      method: "GET",
      headers: {
        Authorization: `Bearer ${accessToken}`,
        Accept: "application/json",
      },
    });

    if (!res.ok) {
      const bodyText = await res.text().catch(() => "");
      throw new Error(`Play Developer API HTTP ${res.status}: ${bodyText}`);
    }
    return (await res.json()) as T;
  }
}

export function mapInAppPurchaseToEntitlement(
  productId: string,
  purchase: PlayProductPurchaseResponse,
  tokenHash: string,
  nowEpochMs: number = Date.now()
): EntitlementDocument {
  // purchaseState: 0 = Purchased, 1 = Canceled, 2 = Pending
  if (purchase.purchaseState === 0) {
    return {
      tier: "SUPPORTER",
      status: "ACTIVE",
      productId,
      purchaseTokenHash: tokenHash,
      expiresAtEpochMs: null,
      aiMonthlyQuotaLimit: 0,
      updatedAtEpochMs: nowEpochMs,
    };
  }
  return {
    tier: "FREE",
    status: purchase.purchaseState === 1 ? "REVOKED" : "EXPIRED",
    productId,
    purchaseTokenHash: tokenHash,
    expiresAtEpochMs: null,
    aiMonthlyQuotaLimit: 0,
    updatedAtEpochMs: nowEpochMs,
  };
}

export function mapSubscriptionV2ToEntitlement(
  fallbackProductId: string,
  sub: PlaySubscriptionV2Response,
  tokenHash: string,
  nowEpochMs: number = Date.now()
): EntitlementDocument {
  const lineItem = sub.lineItems?.[0];
  const productId = lineItem?.productId || fallbackProductId;
  const expiryEpochMs = lineItem?.expiryTime ? Date.parse(lineItem.expiryTime) : null;
  const validExpiry = expiryEpochMs !== null && !Number.isNaN(expiryEpochMs) ? expiryEpochMs : null;

  const state = sub.subscriptionState ?? "SUBSCRIPTION_STATE_UNSPECIFIED";
  let status: EntitlementStatus;
  let grantPro = false;

  switch (state) {
    case "SUBSCRIPTION_STATE_ACTIVE":
      status = "ACTIVE";
      grantPro = true;
      break;
    case "SUBSCRIPTION_STATE_IN_GRACE_PERIOD":
      status = "GRACE_PERIOD";
      grantPro = true;
      break;
    case "SUBSCRIPTION_STATE_CANCELED":
      // Canceled subscriptions remain active until expiryTime
      if (validExpiry !== null && validExpiry > nowEpochMs) {
        status = "CANCELED";
        grantPro = true;
      } else {
        status = "EXPIRED";
        grantPro = false;
      }
      break;
    case "SUBSCRIPTION_STATE_ON_HOLD":
    case "SUBSCRIPTION_STATE_PAUSED":
    case "SUBSCRIPTION_STATE_EXPIRED":
      status = "EXPIRED";
      grantPro = false;
      break;
    default:
      status = "REVOKED";
      grantPro = false;
      break;
  }

  return {
    tier: grantPro ? "PRO" : "FREE",
    status,
    productId,
    purchaseTokenHash: tokenHash,
    expiresAtEpochMs: validExpiry,
    aiMonthlyQuotaLimit: grantPro ? DEFAULT_PRO_AI_MONTHLY_LIMIT : 0,
    updatedAtEpochMs: nowEpochMs,
  };
}

export function resolvePackageName(explicitPackageName?: string): string {
  return explicitPackageName?.trim() || process.env.PLAY_PACKAGE_NAME || ANDROID_PACKAGE_NAME;
}
