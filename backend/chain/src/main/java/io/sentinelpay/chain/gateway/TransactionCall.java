package io.sentinelpay.chain.gateway;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.util.Objects;

/** Exact EVM call intent before nonce and fee fields are attached. */
public record TransactionCall(
    ChainId chainId,
    EvmAddress signerAddress,
    EvmAddress targetAddress,
    BigInteger valueWei,
    String calldata) {
  public TransactionCall {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(signerAddress, "Signer address must not be null");
    Objects.requireNonNull(targetAddress, "Target address must not be null");
    Objects.requireNonNull(valueWei, "Transaction value must not be null");
    Objects.requireNonNull(calldata, "Calldata must not be null");
    if (valueWei.signum() < 0) {
      throw new IllegalArgumentException("Transaction value must not be negative");
    }
    if (!calldata.startsWith("0x")) {
      throw new IllegalArgumentException("Calldata must be 0x-prefixed");
    }
  }
}
