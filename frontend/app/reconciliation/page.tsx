"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import RolePicker from "@/components/RolePicker";
import { listCases, recordCaseAction, type ReconciliationCase } from "@/lib/api";
import { loadStoredRoleId, storeRoleId, tokenFor } from "@/lib/roles";
import { describeError, statusPillClass } from "@/lib/view";

const CASE_ACTIONS = ["ACKNOWLEDGED", "INVESTIGATING", "RESOLVED", "ESCALATED"] as const;

export default function ReconciliationPage() {
  const [roleId, setRoleId] = useState<string>(loadStoredRoleId);
  const [cases, setCases] = useState<ReconciliationCase[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [note, setNote] = useState("");

  const refresh = useCallback(async (activeRoleId: string) => {
    if (!activeRoleId) {
      return;
    }
    try {
      const reconciliationCases = await listCases(tokenFor(activeRoleId));
      setCases(reconciliationCases);
      setError(null);
    } catch (failure) {
      setCases([]);
      setError(describeError(failure));
    }
  }, []);

  useEffect(() => {
    if (!roleId) {
      return;
    }

    const timeoutId = window.setTimeout(() => void refresh(roleId), 0);
    return () => window.clearTimeout(timeoutId);
  }, [roleId, refresh]);

  const selectRole = (nextRoleId: string) => {
    storeRoleId(nextRoleId);
    setRoleId(nextRoleId);
  };

  const applyAction = async (caseId: string, action: string) => {
    try {
      await recordCaseAction(tokenFor(roleId), caseId, action, note.trim());
      await refresh(roleId);
    } catch (failure) {
      setError(describeError(failure));
    }
  };

  return (
    <>
      <div className="toolbar">
        <RolePicker roleId={roleId} onChange={selectRole} />
        <button onClick={() => void refresh(roleId)}>Refresh</button>
        <input
          type="text"
          placeholder="Action note (reason, recorded with every action)"
          value={note}
          onChange={(event) => setNote(event.target.value)}
        />
      </div>
      {error ? <div className="error">{error}</div> : null}
      {cases.length === 0 ? (
        <div className="card muted">No reconciliation cases for this merchant scope.</div>
      ) : (
        cases.map((reconciliationCase) => (
          <div className="card" key={reconciliationCase.id}>
            <h3>
              Case <span className="mono">{reconciliationCase.id}</span>{" "}
              <span className={statusPillClass(reconciliationCase.status)}>
                {reconciliationCase.status}
              </span>
            </h3>
            <p>
              {reconciliationCase.paymentId !== null ? (
                <>
                  Payment{" "}
                  <Link
                    className="payment-link"
                    href={`/payments/${reconciliationCase.paymentId}`}
                  >
                    {reconciliationCase.paymentId}
                  </Link>
                </>
              ) : (
                <>
                  Withdrawal <span className="mono">{reconciliationCase.withdrawalId}</span>
                </>
              )}{" "}
              — reason <strong>{reconciliationCase.reason}</strong>, opened by{" "}
              {reconciliationCase.openedBy} at {reconciliationCase.openedAt}.
            </p>
            <p className="muted mono">Evidence: {reconciliationCase.evidence}</p>
            {reconciliationCase.status === "RESOLVED" ? null : (
              <div className="toolbar">
                {CASE_ACTIONS.map((action) => (
                  <button
                    key={action}
                    onClick={() => void applyAction(reconciliationCase.id, action)}
                    disabled={action === reconciliationCase.status}
                  >
                    {action}
                  </button>
                ))}
              </div>
            )}
            <table>
              <thead>
                <tr>
                  <th>Time</th>
                  <th>Action</th>
                  <th>Operator</th>
                  <th>Note</th>
                </tr>
              </thead>
              <tbody>
                {reconciliationCase.actions.length === 0 ? (
                  <tr>
                    <td colSpan={4} className="muted">
                      No actions recorded yet.
                    </td>
                  </tr>
                ) : (
                  reconciliationCase.actions.map((action) => (
                    <tr key={action.id}>
                      <td>{action.occurredAt}</td>
                      <td>{action.action}</td>
                      <td>{action.operatorId}</td>
                      <td>{action.note ?? "—"}</td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        ))
      )}
    </>
  );
}
