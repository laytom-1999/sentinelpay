/**
 * Fixed local-profile demo identities. These tokens are only accepted by the backend `local`
 * Spring profile and never by a deployed environment. The console is a development tool: it shows
 * test data only and never renders keys, mnemonics, or service credentials.
 */
export interface DemoRole {
  id: string;
  label: string;
  token: string;
}

export const DEMO_ROLES: DemoRole[] = [
  {
    id: "merchant",
    label: "Merchant API (read payments)",
    token: "sentinelpay-local-merchant-token-v1",
  },
  {
    id: "ops-viewer",
    label: "Ops viewer (read only)",
    token: "sentinelpay-local-ops-viewer-token-v1",
  },
  {
    id: "ops-operator",
    label: "Ops operator (cases + actions)",
    token: "sentinelpay-local-operator-token-v1",
  },
  {
    id: "approver",
    label: "Approver",
    token: "sentinelpay-local-approver-token-v1",
  },
  {
    id: "admin",
    label: "Local demo admin",
    token: "sentinelpay-local-admin-token-v1",
  },
];

const STORAGE_KEY = "sentinelpay-console-role";

export function loadStoredRoleId(): string {
  if (typeof window === "undefined") {
    return DEMO_ROLES[0].id;
  }
  return window.localStorage.getItem(STORAGE_KEY) ?? DEMO_ROLES[0].id;
}

export function storeRoleId(roleId: string): void {
  if (typeof window !== "undefined") {
    window.localStorage.setItem(STORAGE_KEY, roleId);
  }
}

export function tokenFor(roleId: string): string {
  return DEMO_ROLES.find((role) => role.id === roleId)?.token ?? DEMO_ROLES[0].token;
}
