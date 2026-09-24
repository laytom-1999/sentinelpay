"use client";

import Link from "next/link";
import { useParams } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import RolePicker from "@/components/RolePicker";
import {
  formatAtomic,
  getOpenCase,
  getPaymentWithTrace,
  listTransactions,
  openCase,
  type ChainTransaction,
  type Payment,
  type ReconciliationCase,
  ApiError,
} from "@/lib/api";
import { loadStoredRoleId, storeRoleId, tokenFor } from "@/lib/roles";
import { describeError, statusPillClass } from "@/lib/view";

export default function PaymentDetailPage() {
  const params = useParams<{ id: string }>();
  const paymentId = params.id;
  const [roleId, setRoleId] = useState<string>(loadStoredRoleId);
  const [payment, setPayment] = useState<Payment | null>(null);
  const [transaction, setTransaction] = useState<ChainTransaction | null>(null);
  const [currentCase, setCurrentCase] = useState<ReconciliationCase | null>(null);
  const [traceId, setTraceId] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const refresh = useCallback(
    async (activeRoleId: string) => {
      if (!activeRoleId || !paymentId) {
        return;
      }
      const token = tokenFor(activeRoleId);
      try {
        const tracedPayment = await getPaymentWithTrace(token, paymentId);
        setPayment(tracedPayment.data);
        setTraceId(tracedPayment.traceId);
        setError(null);
      } catch (failure) {
        setPayment(null);
        setTraceId(null);
        setError(describeError(failure));
        return;
      }
      try {
        const txList = await listTransactions(token);
        setTransaction(txList.find((tx) => tx.paymentId === paymentId) ?? null);
      } catch (failure) {
        setError(describeError(failure));
      }
      try {
        setCurrentCase(await getOpenCase(token, paymentId));
      } catch (failure) {
        if (failure instanceof ApiError && failure.status === 404) {
          setCurrentCase(null);
        } else {
          setError(describeError(failure));
        }
      }
    },
    [paymentId],
  );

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

  const requestReconciliation = async () => {
    try {
      await openCase(tokenFor(roleId), paymentId);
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
      </div>
      {error ? <div className="error">{error}</div> : null}
      {!payment ? (
        <div className="card muted">Loading payment…</div>
      ) : (
        <>
          <div className="card">
            <h2>
              Payment <span className="mono">{payment.id}</span>
            </h2>
            <table>
              <tbody>
                <tr>
                  <th>Status</th>
                  <td>
                    <span className={statusPillClass(payment.status)}>{payment.status}</span>
                  </td>
                </tr>
                <tr>
                  <th>Amount</th>
                  <td>
                    {formatAtomic(payment.amountAtomic, payment.tokenDecimals)} token units{" "}
                    <span className="muted">
                      ({payment.amountAtomic} atomic, {payment.tokenDecimals} decimals)
                    </span>
                  </td>
                </tr>
                <tr>
                  <th>Chain</th>
                  <td>{payment.chainId}</td>
                </tr>
                <tr>
                  <th>Token</th>
                  <td className="mono">{payment.tokenAddress}</td>
                </tr>
                <tr>
                  <th>Recipient</th>
                  <td className="mono">{payment.recipient}</td>
                </tr>
                <tr>
                  <th>Created / updated</th>
                  <td>
                    {payment.createdAt} → {payment.updatedAt}
                  </td>
                </tr>
              </tbody>
            </table>
          </div>

          <div className="card">
            <h3>Observability</h3>
            {traceId ? (
              <p>
                Request trace <span className="mono">{traceId}</span>.
                <br />
                <a
                  className="payment-link"
                  href={`${process.env.NEXT_PUBLIC_GRAFANA_URL ?? "http://localhost:3000"}/explore`}
                  target="_blank"
                  rel="noreferrer"
                >
                  Open Grafana Explore
                </a>
                , select Tempo, and search this trace ID.
              </p>
            ) : (
              <p className="muted">No trace ID was returned by the API.</p>
            )}
          </div>

          <div className="card">
            <h3>Chain transaction</h3>
            {transaction ? (
              <table>
                <tbody>
                  <tr>
                    <th>Hash</th>
                    <td className="mono">{transaction.transactionHash}</td>
                  </tr>
                  <tr>
                    <th>Status</th>
                    <td>
                      <span className={statusPillClass(transaction.status)}>{transaction.status}</span>
                    </td>
                  </tr>
                  <tr>
                    <th>Signer / nonce</th>
                    <td className="mono">
                      {transaction.signerAddress} · #{transaction.nonce}
                    </td>
                  </tr>
                  <tr>
                    <th>Block</th>
                    <td className="mono">
                      {transaction.blockNumber != null
                        ? `${transaction.blockNumber} (${transaction.blockHash})`
                        : "pending receipt"}
                    </td>
                  </tr>
                  {transaction.failureCode ? (
                    <tr>
                      <th>Failure</th>
                      <td className="mono">{transaction.failureCode}</td>
                    </tr>
                  ) : null}
                </tbody>
              </table>
            ) : (
              <p className="muted">No chain transaction recorded for this payment yet.</p>
            )}
          </div>

          <div className="card">
            <h3>Reconciliation</h3>
            {currentCase ? (
              <p>
                Open case <Link className="payment-link" href="/reconciliation">{currentCase.id.slice(0, 8)}…</Link>{" "}
                — reason <strong>{currentCase.reason}</strong>, status{" "}
                <span className={statusPillClass(currentCase.status)}>{currentCase.status}</span>, opened by{" "}
                {currentCase.openedBy}.
              </p>
            ) : (
              <p className="muted">No open reconciliation case for this payment.</p>
            )}
            {!currentCase ? (
              <button className="primary" onClick={() => void requestReconciliation()}>
                Request reconciliation (manual)
              </button>
            ) : null}
          </div>

          <div className="card">
            <h3>Timeline</h3>
            <table>
              <thead>
                <tr>
                  <th>Time</th>
                  <th>Event</th>
                  <th>Status</th>
                  <th>Actor</th>
                  <th>Evidence</th>
                </tr>
              </thead>
              <tbody>
                {payment.timeline.map((entry) => (
                  <tr key={entry.id}>
                    <td>{entry.occurredAt}</td>
                    <td>{entry.type}</td>
                    <td>{entry.status}</td>
                    <td>{entry.actorType}</td>
                    <td className="mono">{entry.evidenceReference ?? "—"}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </>
      )}
    </>
  );
}
