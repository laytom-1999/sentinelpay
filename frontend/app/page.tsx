"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import RolePicker from "@/components/RolePicker";
import { formatAtomic, listPayments, listTransactions, type ChainTransaction, type Payment } from "@/lib/api";
import { loadStoredRoleId, storeRoleId, tokenFor } from "@/lib/roles";
import { describeError, statusPillClass } from "@/lib/view";

export default function PaymentsPage() {
  const [roleId, setRoleId] = useState<string>(loadStoredRoleId);
  const [payments, setPayments] = useState<Payment[]>([]);
  const [transactions, setTransactions] = useState<Map<string, ChainTransaction>>(new Map());
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);

  const refresh = useCallback(async (activeRoleId: string) => {
    if (!activeRoleId) {
      return;
    }
    try {
      const token = tokenFor(activeRoleId);
      const [paymentList, transactionList] = await Promise.all([
        listPayments(token),
        listTransactions(token),
      ]);
      setPayments(paymentList);
      setTransactions(new Map(transactionList.map((tx) => [tx.paymentId, tx])));
      setError(null);
    } catch (failure) {
      setPayments([]);
      setTransactions(new Map());
      setError(describeError(failure));
    } finally {
      setLoading(false);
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
    setLoading(true);
    setRoleId(nextRoleId);
  };

  const refreshPayments = () => {
    setLoading(true);
    void refresh(roleId);
  };

  return (
    <>
      <div className="toolbar">
        <RolePicker roleId={roleId} onChange={selectRole} />
        <button onClick={refreshPayments} disabled={loading}>
          {loading ? "Refreshing…" : "Refresh"}
        </button>
      </div>
      {error ? <div className="error">{error}</div> : null}
      <div className="card">
        <table>
          <thead>
            <tr>
              <th>Payment</th>
              <th>Status</th>
              <th>Amount</th>
              <th>Chain</th>
              <th>Transaction</th>
              <th>Created</th>
              <th>Reference</th>
            </tr>
          </thead>
          <tbody>
            {payments.length === 0 ? (
              <tr>
                <td colSpan={7} className="muted">
                  No payments for this merchant scope yet.
                </td>
              </tr>
            ) : (
              payments.map((payment) => (
                <tr key={payment.id}>
                  <td className="mono">
                    <Link className="payment-link" href={`/payments/${payment.id}`}>
                      {payment.id.slice(0, 8)}…
                    </Link>
                  </td>
                  <td>
                    <span className={statusPillClass(payment.status)}>{payment.status}</span>
                  </td>
                  <td>
                    {formatAtomic(payment.amountAtomic, payment.tokenDecimals)}{" "}
                    <span className="muted">
                      ({payment.amountAtomic} atomic, {payment.tokenDecimals} decimals)
                    </span>
                  </td>
                  <td>{payment.chainId}</td>
                  <td className="mono">
                    {transactions.get(payment.id) ? (
                      <>
                        {transactions.get(payment.id)?.transactionHash.slice(0, 10)}…{" "}
                        <span className="muted">({transactions.get(payment.id)?.status})</span>
                      </>
                    ) : (
                      <span className="muted">—</span>
                    )}
                  </td>
                  <td>{payment.createdAt}</td>
                  <td className="mono">{payment.paymentReference}</td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>
    </>
  );
}
