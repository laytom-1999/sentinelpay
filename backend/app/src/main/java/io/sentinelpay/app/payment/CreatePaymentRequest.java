package io.sentinelpay.app.payment;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

record CreatePaymentRequest(
    @NotNull @Positive Long chainId,
    @NotBlank String tokenAddress,
    @NotNull @Min(0) @Max(255) Integer tokenDecimals,
    @NotBlank String amountAtomic,
    @NotBlank String recipient) {}
