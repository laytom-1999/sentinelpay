package io.sentinelpay.chain.gateway;

import java.math.BigInteger;
import java.util.Objects;

/** Deterministic EIP-1559 fee bounds. It never authorizes automatic repricing. */
public record TransactionFeePolicy(
    BigInteger maxGasLimit,
    BigInteger minPriorityFeePerGas,
    BigInteger maxPriorityFeePerGas,
    BigInteger minFeePerGas,
    BigInteger maxFeePerGas) {
  private static final BigInteger GWEI = BigInteger.TEN.pow(9);

  public TransactionFeePolicy {
    Objects.requireNonNull(maxGasLimit, "Maximum gas limit must not be null");
    Objects.requireNonNull(minPriorityFeePerGas, "Minimum priority fee must not be null");
    Objects.requireNonNull(maxPriorityFeePerGas, "Maximum priority fee must not be null");
    Objects.requireNonNull(minFeePerGas, "Minimum max fee must not be null");
    Objects.requireNonNull(maxFeePerGas, "Maximum max fee must not be null");
    if (maxGasLimit.signum() <= 0
        || minPriorityFeePerGas.signum() < 0
        || maxPriorityFeePerGas.signum() <= 0
        || minFeePerGas.signum() < 0
        || maxFeePerGas.signum() <= 0) {
      throw new IllegalArgumentException("Fee policy values must be positive or zero where allowed");
    }
    if (minPriorityFeePerGas.compareTo(maxPriorityFeePerGas) > 0
        || minFeePerGas.compareTo(maxFeePerGas) > 0
        || maxPriorityFeePerGas.compareTo(maxFeePerGas) > 0) {
      throw new IllegalArgumentException("Fee policy minimums and maximums are inconsistent");
    }
  }

  public static TransactionFeePolicy conservativeLocalTestnetDefaults() {
    return new TransactionFeePolicy(
        BigInteger.valueOf(1_000_000),
        BigInteger.ZERO,
        GWEI.multiply(BigInteger.valueOf(5)),
        BigInteger.ZERO,
        GWEI.multiply(BigInteger.valueOf(200)));
  }

  /** Requires a 12.5% bump while preserving the configured absolute caps. */
  public TransactionFeePolicy replacementFor(
      BigInteger previousPriorityFeePerGas, BigInteger previousMaxFeePerGas) {
    return new TransactionFeePolicy(
        maxGasLimit,
        bumped(previousPriorityFeePerGas),
        maxPriorityFeePerGas,
        bumped(previousMaxFeePerGas),
        maxFeePerGas);
  }

  private static BigInteger bumped(BigInteger value) {
    Objects.requireNonNull(value, "Previous fee must not be null");
    return value.multiply(BigInteger.valueOf(1125)).add(BigInteger.valueOf(999)).divide(BigInteger.valueOf(1000));
  }
}
