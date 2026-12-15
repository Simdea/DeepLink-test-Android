import { initializeApp, getApps } from "firebase/app";
import {
  collection,
  doc,
  getDoc,
  getDocs,
  getFirestore,
  setDoc,
} from "firebase/firestore";
import {
  TeamCollection,
  TeamEnvironment,
  TeamLinkItem,
  TeamWorkspace,
  WorkspaceMember,
} from "../types/workspace";

const SEED_WORKSPACES: TeamWorkspace[] = [
  {
    id: "growth-mobile",
    name: "Growth & Lifecycle Team",
    plan: "TEAM",
    seatLimit: 10,
    activeSeats: 4,
    ownerUid: "owner-alex",
    billingStatus: "ACTIVE",
    members: [
      { uid: "owner-alex", displayName: "Alex (Lead)", email: "alex@simdea.dev", role: "OWNER", addedAtEpochMs: 1730000000000 },
      { uid: "editor-maya", displayName: "Maya (Growth)", email: "maya@simdea.dev", role: "EDITOR", addedAtEpochMs: 1730001000000 },
      { uid: "tester-sam", displayName: "Sam (QA)", email: "sam@simdea.dev", role: "TESTER", addedAtEpochMs: 1730002000000 },
    ],
    environments: [
      {
        id: "staging",
        name: "Staging",
        updatedAt: 1734000000000,
        variables: [
          { key: "host", value: "staging.shop.example.com", isSecret: false },
          { key: "scheme", value: "shopapp-stg", isSecret: false },
          { key: "product_id", value: "sku_sneaker_99", isSecret: false },
          { key: "qa_token", value: "stg_secret_98765", isSecret: true },
        ],
      },
      {
        id: "production",
        name: "Production",
        updatedAt: 1734000000000,
        variables: [
          { key: "host", value: "shop.example.com", isSecret: false },
          { key: "scheme", value: "shopapp", isSecret: false },
          { key: "product_id", value: "sku_sneaker_01", isSecret: false },
          { key: "qa_token", value: "prod_secret_live", isSecret: true },
        ],
      },
    ],
    collections: [
      {
        id: "spring-campaign",
        name: "Spring Launch Campaign QR Sheet",
        description: "Shareable marketing & QA verification links for Android App Links and iOS Universal Links.",
        isPublicSheet: true,
        updatedAt: 1734000000000,
        links: [
          {
            id: "lnk-pdp",
            title: "Hero Sneaker PDP (Universal / App Link)",
            uri: "https://{{host}}/products/{{product_id}}?utm_source=qr_sheet&utm_medium=print&utm_campaign=spring_launch",
            notes: "Should open ProductDetailActivity / ProductView directly.",
            platforms: ["android", "ios"],
            updatedAt: 1734000000000,
          },
          {
            id: "lnk-checkout",
            title: "One-Tap Promo Cart (Custom Scheme)",
            uri: "{{scheme}}://cart/apply?promo=SPRING25&token={{qa_token}}&utm_source=email&utm_campaign=spring_launch",
            notes: "Verifies custom scheme handoff and promo code hydration.",
            platforms: ["android", "ios"],
            updatedAt: 1734000000000,
          },
          {
            id: "lnk-referral",
            title: "Creator Referral Deep Link",
            uri: "https://{{host}}/r/creator42?utm_source=influencer&utm_medium=story&utm_campaign=spring_launch",
            notes: "Verify attribution preservation across redirect hops.",
            platforms: ["android", "ios"],
            updatedAt: 1734000000000,
          },
        ],
      },
      {
        id: "release-regression",
        name: "v3.2 Release QA Checklist",
        description: "Core regression suite executed before Play Store & App Store submission.",
        isPublicSheet: true,
        updatedAt: 1734000000000,
        links: [
          {
            id: "lnk-auth",
            title: "Magic Link Sign-In Callback",
            uri: "https://{{host}}/auth/callback?nonce={{$uuid}}&ts={{$timestamp}}",
            platforms: ["android", "ios"],
            updatedAt: 1734000000000,
          },
          {
            id: "lnk-settings",
            title: "In-App Notification Preferences",
            uri: "{{scheme}}://settings/notifications",
            platforms: ["android", "ios"],
            updatedAt: 1734000000000,
          },
        ],
      },
    ],
  },
];

function getFirebaseDb() {
  const apiKey = import.meta.env?.VITE_FIREBASE_API_KEY;
  const projectId = import.meta.env?.VITE_FIREBASE_PROJECT_ID;
  if (!apiKey || !projectId) {
    return null;
  }
  const app =
    getApps().length > 0
      ? getApps()[0]
      : initializeApp({
          apiKey,
          authDomain: import.meta.env?.VITE_FIREBASE_AUTH_DOMAIN,
          projectId,
          appId: import.meta.env?.VITE_FIREBASE_APP_ID,
        });
  return getFirestore(app);
}

export async function loadWorkspaces(): Promise<TeamWorkspace[]> {
  const db = getFirebaseDb();
  if (!db) {
    return structuredClone(SEED_WORKSPACES);
  }
  try {
    const snap = await getDocs(collection(db, "workspaces"));
    if (snap.empty) {
      return structuredClone(SEED_WORKSPACES);
    }
    const results: TeamWorkspace[] = [];
    for (const wsDoc of snap.docs) {
      const ws = await loadWorkspaceById(wsDoc.id);
      if (ws) results.push(ws);
    }
    return results.length > 0 ? results : structuredClone(SEED_WORKSPACES);
  } catch {
    return structuredClone(SEED_WORKSPACES);
  }
}

export async function loadWorkspaceById(workspaceId: string): Promise<TeamWorkspace | null> {
  const db = getFirebaseDb();
  if (!db) {
    return structuredClone(SEED_WORKSPACES.find((w) => w.id === workspaceId) ?? null);
  }
  try {
    const wsSnap = await getDoc(doc(db, "workspaces", workspaceId));
    if (!wsSnap.exists()) {
      return structuredClone(SEED_WORKSPACES.find((w) => w.id === workspaceId) ?? null);
    }
    const data = wsSnap.data();
    const [membersSnap, envsSnap, colsSnap] = await Promise.all([
      getDocs(collection(db, "workspaces", workspaceId, "members")),
      getDocs(collection(db, "workspaces", workspaceId, "environments")),
      getDocs(collection(db, "workspaces", workspaceId, "collections")),
    ]);

    const members: WorkspaceMember[] = membersSnap.docs.map((d) => ({
      uid: d.id,
      ...(d.data() as Omit<WorkspaceMember, "uid">),
    }));

    const environments: TeamEnvironment[] = envsSnap.docs.map((d) => ({
      id: d.id,
      ...(d.data() as Omit<TeamEnvironment, "id">),
    }));

    const collections: TeamCollection[] = colsSnap.docs.map((d) => ({
      id: d.id,
      ...(d.data() as Omit<TeamCollection, "id">),
    }));

    return {
      id: wsSnap.id,
      name: String(data.name ?? "Workspace"),
      plan: data.plan === "TEAM" ? "TEAM" : "FREE",
      seatLimit: Number(data.seatLimit ?? 1),
      activeSeats: Number(data.activeSeats ?? members.length),
      ownerUid: String(data.ownerUid ?? ""),
      billingStatus: (data.billingStatus as TeamWorkspace["billingStatus"]) ?? "ACTIVE",
      members,
      environments,
      collections,
    };
  } catch {
    return structuredClone(SEED_WORKSPACES.find((w) => w.id === workspaceId) ?? null);
  }
}

export async function saveTeamLink(
  workspaceId: string,
  collectionId: string,
  link: TeamLinkItem,
  currentCollection: TeamCollection
): Promise<TeamCollection> {
  const updated: TeamCollection = {
    ...currentCollection,
    links: [...currentCollection.links, link],
    updatedAt: Date.now(),
  };
  const db = getFirebaseDb();
  if (db) {
    await setDoc(
      doc(db, "workspaces", workspaceId, "collections", collectionId),
      updated,
      { merge: true }
    );
  }
  return updated;
}
