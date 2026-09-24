package io.sentinelpay.app.funds;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

record CreateWithdrawalRequest(
    @NotNull @Positive Long chainId,
    @NotBlank String tokenAddress,
    @NotBlank String destination,
    @NotBlank String amountAtomic) {}
