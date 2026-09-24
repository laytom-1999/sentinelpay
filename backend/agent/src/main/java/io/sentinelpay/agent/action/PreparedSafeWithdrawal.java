package io.sentinelpay.agent.action;

import io.sentinelpay.chain.gateway.ChainSimulationEvidence;
import io.sentinelpay.chain.transaction.PreparedTransactionExecution;
import java.util.Objects;
import java.util.UUID;

public record PreparedSafeWithdrawal(
    UUID withdrawalId,
    PreparedTransactionExecution prepared,
    ChainSimulationEvidence simulation) {
  public PreparedSafeWithdrawal {
    Objects.requireNonNull(withdrawalId, "Withdrawal ID must not be null");
    Objects.requireNonNull(prepared, "Prepared transaction must not be null");
    Objects.requireNonNull(simulation, "Simulation evidence must not be null");
  }
}
