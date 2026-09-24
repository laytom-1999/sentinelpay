import { ApiError } from "@/lib/api";

const FINAL_STATUSES = new Set(["FINALIZED", "MANUALLY_RESOLVED"]);
const TROUBLE_STATUSES = new Set([
  "SUBMISSION_FAILED",
  "EXPIRED",
  "REORGED",
  "RECONCILIATION_REQUIRED",
]);

export function statusPillClass(status: string): string {
  if (FINAL_STATUSES.has(status)) {
    return "status-pill final";
  }
  if (TROUBLE_STATUSES.has(status)) {
    return "status-pill trouble";
  }
  return "status-pill";
}

export function describeError(error: unknown): string {
  if (error instanceof ApiError && error.body) {
    return `${error.body.code}: ${error.body.message} (traceId: ${error.body.traceId})`;
  }
  if (error instanceof Error) {
    return error.message;
  }
  return String(error);
}
