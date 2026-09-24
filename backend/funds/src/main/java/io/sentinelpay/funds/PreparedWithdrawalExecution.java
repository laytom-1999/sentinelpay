package io.sentinelpay.funds;

import io.sentinelpay.chain.gateway.ChainSimulationEvidence;
import io.sentinelpay.chain.transaction.PreparedTransactionExecution;
import java.util.Objects;

/** Exact pre-signing withdrawal and simulation evidence returned to an approval workflow. */
public record PreparedWithdrawalExecution(
    Withdrawal withdrawal,
    PreparedTransactionExecution prepared,
    ChainSimulationEvidence simulation) {
  public PreparedWithdrawalExecution {
    Objects.requireNonNull(withdrawal, "Withdrawal must not be null");
    Objects.requireNonNull(prepared, "Prepared execution must not be null");
    Objects.requireNonNull(simulation, "Simulation evidence must not be null");
  }
}
