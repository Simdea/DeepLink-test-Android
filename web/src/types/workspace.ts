export type WorkspaceRole = "OWNER" | "EDITOR" | "TESTER";

export interface WorkspaceMember {
  uid: string;
  email?: string;
  displayName?: string;
  role: WorkspaceRole;
  addedAtEpochMs: number;
}

export interface EnvironmentVariableSpec {
  key: string;
  value: string;
  isSecret: boolean;
}

export interface TeamEnvironment {
  id: string;
  name: string;
  variables: EnvironmentVariableSpec[];
  updatedAt: number;
}

export interface TeamLinkItem {
  id: string;
  title: string;
  uri: string;
  notes?: string;
  platforms: Array<"android" | "ios">;
  updatedAt: number;
}

export interface TeamCollection {
  id: string;
  name: string;
  description?: string;
  isPublicSheet?: boolean;
  links: TeamLinkItem[];
  updatedAt: number;
}

export interface TeamWorkspace {
  id: string;
  name: string;
  plan: "FREE" | "TEAM";
  seatLimit: number;
  activeSeats: number;
  ownerUid: string;
  billingStatus?: "ACTIVE" | "PAST_DUE" | "CANCELED" | "TRIALING";
  members: WorkspaceMember[];
  environments: TeamEnvironment[];
  collections: TeamCollection[];
}
