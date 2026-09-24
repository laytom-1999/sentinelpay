package io.sentinelpay.reconciliation;

import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.EvmAddress;
import java.util.Objects;

/** On-chain transfer facts parsed from an indexed event, used only for comparison. */
public record ChainTransferEvidence(String transactionHash, AtomicAmount amount, EvmAddress recipient) {
  public ChainTransferEvidence {
    Objects.requireNonNull(transactionHash, "Transaction hash must not be null");
    Objects.requireNonNull(amount, "Amount must not be null");
    Objects.requireNonNull(recipient, "Recipient must not be null");
    if (transactionHash.isBlank()) {
      throw new IllegalArgumentException("Transaction hash must not be blank");
    }
  }
}
