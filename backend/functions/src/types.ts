export type EntitlementTier = "FREE" | "SUPPORTER" | "PRO" | "TEAM";

export type EntitlementStatus = "ACTIVE" | "GRACE_PERIOD" | "CANCELED" | "EXPIRED" | "REVOKED";

export type PlayProductType = "inapp" | "subs";

export const ANDROID_PACKAGE_NAME = "com.simdea.deeplinktester";

export const DEFAULT_PRO_AI_MONTHLY_LIMIT = 300;
export const DEFAULT_TEAM_AI_MONTHLY_LIMIT = 1000;

export const SUPPORTED_SKUS = new Set([
  "supporter_ad_free",
  "pro_monthly",
  "pro_annual",
]);

export interface VerifyPlayPurchaseInput {
  productId: string;
  purchaseToken: string;
  productType: string;
}

export interface EntitlementDocument {
  tier: EntitlementTier;
  status: EntitlementStatus;
  productId: string | null;
  purchaseTokenHash?: string | null;
  expiresAtEpochMs: number | null;
  aiMonthlyQuotaLimit: number;
  updatedAtEpochMs: number;
}

export interface PurchaseTokenIndexDoc {
  uid: string;
  productId: string;
  productType: PlayProductType;
  updatedAtEpochMs: number;
}

export interface UsageDocument {
  aiCalls: number;
  updatedAtEpochMs: number;
}

export interface LinkMonitorDocument {
  id: string;
  uid: string;
  domain: string;
  expectedPackage?: string | null;
  expectedSha256?: string | null;
  testUrl: string;
  frequency: "DAILY" | "HOURLY";
  lastStatus: "UNKNOWN" | "HEALTHY" | "DEGRADED" | "BROKEN";
  lastCheckedAt: number | null;
  lastError?: string | null;
  updatedAt: number;
}

export interface PlayProductPurchaseResponse {
  purchaseState?: number; // 0 = Purchased, 1 = Canceled, 2 = Pending
  acknowledgementState?: number;
  orderId?: string;
}

export interface PlaySubscriptionLineItem {
  productId?: string;
  expiryTime?: string; // RFC3339 timestamp
}

export interface PlaySubscriptionV2Response {
  subscriptionState?: string;
  latestOrderId?: string;
  acknowledgementState?: string;
  lineItems?: PlaySubscriptionLineItem[];
}

export interface PlayDeveloperNotification {
  version?: string;
  packageName?: string;
  eventTimeMillis?: string;
  subscriptionNotification?: {
    version?: string;
    notificationType?: number;
    purchaseToken?: string;
    subscriptionId?: string;
  };
  oneTimeProductNotification?: {
    version?: string;
    notificationType?: number;
    purchaseToken?: string;
    sku?: string;
  };
  voidedPurchaseNotification?: {
    purchaseToken?: string;
    orderId?: string;
  };
  testNotification?: {
    version?: string;
  };
}

export type WorkspaceRole = "OWNER" | "EDITOR" | "TESTER";

export type WorkspaceBillingStatus = "ACTIVE" | "TRIALING" | "PAST_DUE" | "CANCELED";

export type WorkspacePlan = "FREE" | "TEAM";

export interface WorkspaceDocument {
  id: string;
  name: string;
  plan: WorkspacePlan;
  seatLimit: number;
  activeSeats?: number;
  ownerUid: string;
  billingStatus: WorkspaceBillingStatus;
  stripeCustomerId?: string | null;
  stripeSubscriptionId?: string | null;
  updatedAtEpochMs: number;
}

export interface WorkspaceMemberDocument {
  uid: string;
  role: WorkspaceRole;
  email?: string | null;
  addedAtEpochMs: number;
}

export interface VerifyApplePurchaseInput {
  productId: string;
  transactionId: string;
  originalTransactionId?: string;
  signedTransactionInfo?: string;
  expiresAtEpochMs?: number | null;
  environment?: string;
  revoked?: boolean;
}

export interface VerifiedAppleTransaction {
  productId: string;
  transactionId: string;
  originalTransactionId: string;
  expiresAtEpochMs: number | null;
  revoked: boolean;
  environment: string;
}

export interface StripeWebhookEvent {
  id: string;
  type: string;
  data: {
    object: Record<string, unknown>;
  };
}
