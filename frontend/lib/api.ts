export type ApiBaseUrl = string;

export interface TimelineEvent {
  id: string;
  type: string;
  status: string;
  occurredAt: string;
  actorType: string;
  evidenceReference: string | null;
}

export interface Payment {
  id: string;
  merchantId: string;
  status: string;
  chainId: number;
  tokenAddress: string;
  tokenDecimals: number;
  amountAtomic: string;
  recipient: string;
  paymentReference: string;
  createdAt: string;
  updatedAt: string;
  timeline: TimelineEvent[];
}

export interface CaseAction {
  id: string;
  action: string;
  operatorId: string;
  note: string | null;
  occurredAt: string;
}

export interface ChainTransaction {
  paymentId: string;
  chainId: number;
  transactionHash: string;
  signerAddress: string;
  nonce: number;
  status: string;
  submittedAt: string;
  blockNumber: number | null;
  blockHash: string | null;
  failureCode: string | null;
}

interface ReconciliationCaseDetails {
  id: string;
  merchantId: string;
  reason: string;
  status: string;
  evidence: string;
  openedBy: string;
  openedAt: string;
  updatedAt: string;
  actions: CaseAction[];
}

/** A case belongs to exactly one aggregate, matching the backend/OpenAPI invariant. */
export type ReconciliationCase = ReconciliationCaseDetails &
  (
    | { paymentId: string; withdrawalId: null }
    | { paymentId: null; withdrawalId: string }
  );

export interface ApiErrorBody {
  code: string;
  message: string;
  traceId: string;
}

export class ApiError extends Error {
  readonly status: number;
  readonly body: ApiErrorBody | null;

  constructor(status: number, body: ApiErrorBody | null) {
    super(body ? `${body.code}: ${body.message}` : `HTTP ${status}`);
    this.status = status;
    this.body = body;
  }
}

export interface TracedResponse<T> {
  data: T;
  traceId: string | null;
}

export function apiBaseUrl(): string {
  return process.env.NEXT_PUBLIC_API_URL ?? "http://localhost:8080";
}

async function requestWithTrace<T>(
  token: string,
  path: string,
  init?: RequestInit,
): Promise<TracedResponse<T>> {
  const response = await fetch(`${apiBaseUrl()}${path}`, {
    ...init,
    headers: {
      Authorization: `Bearer ${token}`,
      "Content-Type": "application/json",
      ...(init?.headers ?? {}),
    },
    cache: "no-store",
  });
  if (!response.ok) {
    let body: ApiErrorBody | null = null;
    try {
      body = (await response.json()) as ApiErrorBody;
    } catch {
      body = null;
    }
    throw new ApiError(response.status, body);
  }
  return {
    data: (await response.json()) as T,
    traceId: response.headers.get("X-Trace-Id"),
  };
}

async function request<T>(token: string, path: string, init?: RequestInit): Promise<T> {
  return (await requestWithTrace<T>(token, path, init)).data;
}

export function listPayments(token: string): Promise<Payment[]> {
  return request(token, "/api/v1/payments");
}

export function listTransactions(token: string): Promise<ChainTransaction[]> {
  return request(token, "/api/v1/transactions");
}

export function getPayment(token: string, paymentId: string): Promise<Payment> {
  return request(token, `/api/v1/payments/${paymentId}`);
}

export function getPaymentWithTrace(
  token: string,
  paymentId: string,
): Promise<TracedResponse<Payment>> {
  return requestWithTrace(token, `/api/v1/payments/${paymentId}`);
}

export function getOpenCase(token: string, paymentId: string): Promise<ReconciliationCase> {
  return request(token, `/api/v1/payments/${paymentId}/reconciliation-case`);
}

export function openCase(token: string, paymentId: string): Promise<ReconciliationCase> {
  return request(token, `/api/v1/payments/${paymentId}/reconcile`, { method: "POST" });
}

export function listCases(token: string): Promise<ReconciliationCase[]> {
  return request(token, "/api/v1/reconciliation-cases");
}

export function recordCaseAction(
  token: string,
  caseId: string,
  action: string,
  note: string,
): Promise<ReconciliationCase> {
  return request(token, `/api/v1/reconciliation-cases/${caseId}/actions`, {
    method: "POST",
    body: JSON.stringify({ action, note }),
  });
}

/** Formats an atomic amount without floating point: "12500000"/6 -> "12.500000". */
export function formatAtomic(amountAtomic: string, decimals: number): string {
  const padded = amountAtomic.padStart(decimals + 1, "0");
  const splitAt = padded.length - decimals;
  const whole = padded.slice(0, splitAt);
  const fraction = padded.slice(splitAt);
  return fraction.length === 0 ? whole : `${whole}.${fraction}`;
}
