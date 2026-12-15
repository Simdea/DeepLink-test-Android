import { createHmac, timingSafeEqual } from "crypto";
import { EntitlementStore, FunctionsDomainError } from "./entitlements";
import {
  DEFAULT_TEAM_AI_MONTHLY_LIMIT,
  EntitlementDocument,
  StripeWebhookEvent,
  WorkspaceBillingStatus,
  WorkspaceDocument,
  WorkspaceMemberDocument,
  WorkspaceRole,
} from "./types";

export type WorkspacePermission =
  | "read"
  | "record_test_run"
  | "write_collection"
  | "write_environment"
  | "manage_members"
  | "manage_billing"
  | "delete_workspace";

const VALID_ROLES = new Set<WorkspaceRole>(["OWNER", "EDITOR", "TESTER"]);

export function hasWorkspacePermission(
  role: WorkspaceRole | null | undefined,
  permission: WorkspacePermission
): boolean {
  if (!role || !VALID_ROLES.has(role)) return false;
  switch (permission) {
    case "read":
    case "record_test_run":
      return true;
    case "write_collection":
    case "write_environment":
      return role === "OWNER" || role === "EDITOR";
    case "manage_members":
    case "manage_billing":
    case "delete_workspace":
      return role === "OWNER";
  }
}

export interface WorkspaceStore {
  getWorkspace(workspaceId: string): Promise<WorkspaceDocument | null>;
  saveWorkspace(workspaceId: string, doc: Partial<WorkspaceDocument> & { id: string }): Promise<void>;
  findWorkspaceByStripeSubscription(subscriptionId: string): Promise<WorkspaceDocument | null>;
  getMember(workspaceId: string, uid: string): Promise<WorkspaceMemberDocument | null>;
  listMembers(workspaceId: string): Promise<WorkspaceMemberDocument[]>;
  saveMember(workspaceId: string, member: WorkspaceMemberDocument): Promise<void>;
  removeMember(workspaceId: string, uid: string): Promise<void>;
}

export async function assertWorkspacePermission(
  workspaceStore: WorkspaceStore,
  workspaceId: string,
  uid: string | undefined,
  permission: WorkspacePermission
): Promise<WorkspaceMemberDocument> {
  if (!uid) {
    throw new FunctionsDomainError("unauthenticated", "Authentication is required.");
  }
  const member = await workspaceStore.getMember(workspaceId, uid);
  if (!member || !hasWorkspacePermission(member.role, permission)) {
    throw new FunctionsDomainError(
      "permission-denied",
      `Workspace permission '${permission}' requires a higher role.`
    );
  }
  return member;
}

export async function manageWorkspaceMemberHandler(
  actorUid: string | undefined,
  input: {
    action: "upsert" | "remove";
    workspaceId: string;
    targetUid: string;
    role?: WorkspaceRole;
    email?: string | null;
  },
  deps: {
    workspaceStore: WorkspaceStore;
    nowEpochMs?: number;
  }
): Promise<{ activeSeats: number; seatLimit: number }> {
  const workspaceId = input.workspaceId?.trim();
  const targetUid = input.targetUid?.trim();
  if (!workspaceId || !targetUid) {
    throw new FunctionsDomainError("invalid-argument", "workspaceId and targetUid are required.");
  }

  await assertWorkspacePermission(deps.workspaceStore, workspaceId, actorUid, "manage_members");

  const workspace = await deps.workspaceStore.getWorkspace(workspaceId);
  if (!workspace) {
    throw new FunctionsDomainError("not-found", `Workspace ${workspaceId} does not exist.`);
  }

  const now = deps.nowEpochMs ?? Date.now();
  const existingMembers = await deps.workspaceStore.listMembers(workspaceId);

  if (input.action === "remove") {
    if (targetUid === workspace.ownerUid) {
      throw new FunctionsDomainError("invalid-argument", "Cannot remove the workspace owner.");
    }
    await deps.workspaceStore.removeMember(workspaceId, targetUid);
    const updatedCount = Math.max(1, existingMembers.filter((m) => m.uid !== targetUid).length);
    await deps.workspaceStore.saveWorkspace(workspaceId, {
      id: workspaceId,
      activeSeats: updatedCount,
      updatedAtEpochMs: now,
    });
    return { activeSeats: updatedCount, seatLimit: workspace.seatLimit };
  }

  const role = input.role ?? "TESTER";
  if (!VALID_ROLES.has(role)) {
    throw new FunctionsDomainError("invalid-argument", `Invalid workspace role: ${role}`);
  }

  const alreadyMember = existingMembers.some((m) => m.uid === targetUid);
  if (!alreadyMember && existingMembers.length >= workspace.seatLimit) {
    throw new FunctionsDomainError(
      "resource-exhausted",
      `Workspace seat limit (${workspace.seatLimit}) reached. Upgrade seats in Stripe billing.`
    );
  }

  await deps.workspaceStore.saveMember(workspaceId, {
    uid: targetUid,
    role,
    email: input.email ?? null,
    addedAtEpochMs: now,
  });

  const nextCount = alreadyMember ? existingMembers.length : existingMembers.length + 1;
  await deps.workspaceStore.saveWorkspace(workspaceId, {
    id: workspaceId,
    activeSeats: nextCount,
    updatedAtEpochMs: now,
  });

  return { activeSeats: nextCount, seatLimit: workspace.seatLimit };
}

export function verifyStripeWebhookSignature(
  rawBody: string,
  signatureHeader: string | undefined,
  webhookSecret: string,
  nowEpochSec: number = Math.floor(Date.now() / 1000),
  toleranceSec: number = 300
): boolean {
  if (!signatureHeader || !webhookSecret) return false;

  const elements = signatureHeader.split(",").map((part) => part.trim());
  let timestamp: number | null = null;
  const signatures: string[] = [];

  for (const el of elements) {
    const [k, v] = el.split("=", 2);
    if (k === "t" && v) {
      const parsed = Number(v);
      if (Number.isFinite(parsed)) timestamp = parsed;
    } else if (k === "v1" && v) {
      signatures.push(v);
    }
  }

  if (timestamp === null || signatures.length === 0) return false;
  if (Math.abs(nowEpochSec - timestamp) > toleranceSec) return false;

  const expectedHex = createHmac("sha256", webhookSecret)
    .update(`${timestamp}.${rawBody}`, "utf8")
    .digest("hex");
  const expectedBuf = Buffer.from(expectedHex, "hex");

  return signatures.some((sig) => {
    try {
      const actualBuf = Buffer.from(sig, "hex");
      return actualBuf.length === expectedBuf.length && timingSafeEqual(actualBuf, expectedBuf);
    } catch {
      return false;
    }
  });
}

function mapStripeSubStatus(status: unknown): WorkspaceBillingStatus {
  switch (String(status ?? "").toLowerCase()) {
    case "trialing":
      return "TRIALING";
    case "past_due":
    case "unpaid":
      return "PAST_DUE";
    case "canceled":
    case "incomplete_expired":
      return "CANCELED";
    default:
      return "ACTIVE";
  }
}

function extractMetadataString(obj: Record<string, unknown>, key: string): string | undefined {
  const metadata = obj.metadata as Record<string, unknown> | undefined;
  const val = metadata?.[key];
  return typeof val === "string" && val.trim().length > 0 ? val.trim() : undefined;
}

function extractSeatLimit(obj: Record<string, unknown>, fallback: number): number {
  const metaSeats = Number(extractMetadataString(obj, "seatLimit") ?? extractMetadataString(obj, "seats"));
  if (Number.isFinite(metaSeats) && metaSeats > 0) {
    return Math.floor(metaSeats);
  }
  const items = (obj.items as { data?: Array<{ quantity?: number }> } | undefined)?.data;
  const qty = Number(items?.[0]?.quantity);
  if (Number.isFinite(qty) && qty > 0) {
    return Math.floor(qty);
  }
  const topQty = Number(obj.quantity);
  if (Number.isFinite(topQty) && topQty > 0) {
    return Math.floor(topQty);
  }
  return fallback;
}

export async function handleStripeWebhookHandler(
  rawBody: string,
  signatureHeader: string | undefined,
  deps: {
    webhookSecret: string;
    workspaceStore: WorkspaceStore;
    entitlementStore: EntitlementStore;
    nowEpochMs?: number;
  }
): Promise<{ handled: boolean; eventType: string; workspaceId?: string }> {
  const nowMs = deps.nowEpochMs ?? Date.now();
  const isValid = verifyStripeWebhookSignature(
    rawBody,
    signatureHeader,
    deps.webhookSecret,
    Math.floor(nowMs / 1000)
  );
  if (!isValid) {
    throw new FunctionsDomainError("permission-denied", "Invalid Stripe webhook signature.");
  }

  let event: StripeWebhookEvent;
  try {
    event = JSON.parse(rawBody) as StripeWebhookEvent;
  } catch {
    throw new FunctionsDomainError("invalid-argument", "Invalid Stripe event JSON payload.");
  }

  const obj = event.data?.object ?? {};
  const subscriptionId =
    typeof obj.subscription === "string"
      ? obj.subscription
      : typeof obj.id === "string" && event.type.startsWith("customer.subscription.")
        ? obj.id
        : undefined;
  const customerId = typeof obj.customer === "string" ? obj.customer : undefined;

  let workspaceId =
    extractMetadataString(obj, "workspaceId") ||
    (typeof obj.client_reference_id === "string" ? obj.client_reference_id.trim() : undefined);

  let existingWorkspace = workspaceId
    ? await deps.workspaceStore.getWorkspace(workspaceId)
    : subscriptionId
      ? await deps.workspaceStore.findWorkspaceByStripeSubscription(subscriptionId)
      : null;

  if (!workspaceId && existingWorkspace) {
    workspaceId = existingWorkspace.id;
  }

  if (!workspaceId) {
    return { handled: false, eventType: event.type };
  }

  const ownerUid =
    extractMetadataString(obj, "ownerUid") ?? existingWorkspace?.ownerUid ?? "";

  switch (event.type) {
    case "checkout.session.completed": {
      const seatLimit = extractSeatLimit(obj, existingWorkspace?.seatLimit ?? 5);
      const workspaceName =
        extractMetadataString(obj, "workspaceName") ?? existingWorkspace?.name ?? "Team Workspace";

      await deps.workspaceStore.saveWorkspace(workspaceId, {
        id: workspaceId,
        name: workspaceName,
        plan: "TEAM",
        seatLimit,
        ownerUid,
        billingStatus: "ACTIVE",
        stripeCustomerId: customerId ?? existingWorkspace?.stripeCustomerId ?? null,
        stripeSubscriptionId: subscriptionId ?? existingWorkspace?.stripeSubscriptionId ?? null,
        updatedAtEpochMs: nowMs,
      });

      if (ownerUid) {
        await deps.workspaceStore.saveMember(workspaceId, {
          uid: ownerUid,
          role: "OWNER",
          addedAtEpochMs: nowMs,
        });
        await grantOwnerTeamEntitlement(deps.entitlementStore, ownerUid, subscriptionId ?? null, nowMs);
      }

      return { handled: true, eventType: event.type, workspaceId };
    }

    case "customer.subscription.created":
    case "customer.subscription.updated": {
      const billingStatus = mapStripeSubStatus(obj.status);
      const isCanceled = billingStatus === "CANCELED";
      const seatLimit = isCanceled
        ? 1
        : extractSeatLimit(obj, existingWorkspace?.seatLimit ?? 5);
      const periodEndSec = Number(obj.current_period_end);
      const expiresAtEpochMs =
        Number.isFinite(periodEndSec) && periodEndSec > 0 ? periodEndSec * 1000 : null;

      await deps.workspaceStore.saveWorkspace(workspaceId, {
        id: workspaceId,
        name: existingWorkspace?.name ?? "Team Workspace",
        plan: isCanceled ? "FREE" : "TEAM",
        seatLimit,
        ownerUid,
        billingStatus,
        stripeCustomerId: customerId ?? existingWorkspace?.stripeCustomerId ?? null,
        stripeSubscriptionId: subscriptionId ?? existingWorkspace?.stripeSubscriptionId ?? null,
        updatedAtEpochMs: nowMs,
      });

      if (ownerUid) {
        if (isCanceled) {
          await revokeOwnerTeamEntitlement(deps.entitlementStore, ownerUid, nowMs);
        } else {
          await grantOwnerTeamEntitlement(
            deps.entitlementStore,
            ownerUid,
            subscriptionId ?? null,
            nowMs,
            expiresAtEpochMs
          );
        }
      }

      return { handled: true, eventType: event.type, workspaceId };
    }

    case "customer.subscription.deleted": {
      await deps.workspaceStore.saveWorkspace(workspaceId, {
        id: workspaceId,
        name: existingWorkspace?.name ?? "Team Workspace",
        plan: "FREE",
        seatLimit: 1,
        ownerUid,
        billingStatus: "CANCELED",
        stripeCustomerId: customerId ?? existingWorkspace?.stripeCustomerId ?? null,
        stripeSubscriptionId: subscriptionId ?? existingWorkspace?.stripeSubscriptionId ?? null,
        updatedAtEpochMs: nowMs,
      });

      if (ownerUid) {
        await revokeOwnerTeamEntitlement(deps.entitlementStore, ownerUid, nowMs);
      }

      return { handled: true, eventType: event.type, workspaceId };
    }

    case "invoice.payment_failed": {
      await deps.workspaceStore.saveWorkspace(workspaceId, {
        id: workspaceId,
        billingStatus: "PAST_DUE",
        updatedAtEpochMs: nowMs,
      });
      return { handled: true, eventType: event.type, workspaceId };
    }

    default:
      return { handled: false, eventType: event.type, workspaceId };
  }
}

async function grantOwnerTeamEntitlement(
  entitlementStore: EntitlementStore,
  ownerUid: string,
  subscriptionId: string | null,
  nowMs: number,
  expiresAtEpochMs: number | null = null
): Promise<void> {
  const doc: EntitlementDocument = {
    tier: "TEAM",
    status: "ACTIVE",
    productId: subscriptionId ?? "team_seat_monthly",
    expiresAtEpochMs,
    aiMonthlyQuotaLimit: DEFAULT_TEAM_AI_MONTHLY_LIMIT,
    updatedAtEpochMs: nowMs,
  };
  await entitlementStore.saveEntitlement(ownerUid, doc);
  await entitlementStore.setCustomClaims(ownerUid, {
    tier: "team",
    expiresAt: expiresAtEpochMs,
  });
}

async function revokeOwnerTeamEntitlement(
  entitlementStore: EntitlementStore,
  ownerUid: string,
  nowMs: number
): Promise<void> {
  const doc: EntitlementDocument = {
    tier: "FREE",
    status: "CANCELED",
    productId: null,
    expiresAtEpochMs: null,
    aiMonthlyQuotaLimit: 0,
    updatedAtEpochMs: nowMs,
  };
  await entitlementStore.saveEntitlement(ownerUid, doc);
  await entitlementStore.setCustomClaims(ownerUid, {
    tier: "free",
    expiresAt: null,
  });
}
