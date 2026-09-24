package io.sentinelpay.chain.gateway;

import io.sentinelpay.domain.model.EvmAddress;
import java.util.Objects;

/** Type-safe, unsigned contract invocation. It contains no signer material or transaction hash. */
public record ContractCall(EvmAddress target, String data) {
  public ContractCall {
    Objects.requireNonNull(target, "Contract call target must not be null");
    Objects.requireNonNull(data, "Contract call data must not be null");
    if (!data.matches("(?i)^0x[0-9a-f]+$") || ((data.length() - 2) & 1) != 0) {
      throw new IllegalArgumentException("Contract call data must be hexadecimal bytes");
    }
  }
}
