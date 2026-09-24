package io.sentinelpay.funds;

import java.util.Objects;

public record WithdrawalCreationResult(Withdrawal withdrawal, boolean created) {
  public WithdrawalCreationResult {
    Objects.requireNonNull(withdrawal, "Withdrawal must not be null");
  }
}
