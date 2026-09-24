package io.sentinelpay.chain.gateway;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.util.Locale;
import java.util.Objects;
import org.web3j.crypto.Hash;

/** Exact unsigned EIP-1559 payload fields persisted before signing. */
public record PreparedTransaction(
    ChainId chainId,
    EvmAddress signerAddress,
    EvmAddress targetAddress,
    BigInteger valueWei,
    String calldata,
    BigInteger nonce,
    BigInteger gasLimit,
    BigInteger maxPriorityFeePerGas,
    BigInteger maxFeePerGas,
    String unsignedPayloadHash) {
  public PreparedTransaction {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(signerAddress, "Signer address must not be null");
    Objects.requireNonNull(targetAddress, "Target address must not be null");
    Objects.requireNonNull(valueWei, "Transaction value must not be null");
    Objects.requireNonNull(calldata, "Calldata must not be null");
    Objects.requireNonNull(nonce, "Nonce must not be null");
    Objects.requireNonNull(gasLimit, "Gas limit must not be null");
    Objects.requireNonNull(maxPriorityFeePerGas, "Priority fee must not be null");
    Objects.requireNonNull(maxFeePerGas, "Max fee must not be null");
    Objects.requireNonNull(unsignedPayloadHash, "Unsigned payload hash must not be null");
    if (valueWei.signum() < 0
        || nonce.signum() < 0
        || gasLimit.signum() <= 0
        || maxPriorityFeePerGas.signum() < 0
        || maxFeePerGas.signum() <= 0
        || maxPriorityFeePerGas.compareTo(maxFeePerGas) > 0) {
      throw new IllegalArgumentException("Prepared transaction contains invalid numeric fields");
    }
  }

  public static PreparedTransaction create(
      TransactionCall call,
      BigInteger nonce,
      BigInteger gasLimit,
      BigInteger maxPriorityFeePerGas,
      BigInteger maxFeePerGas) {
    String canonical =
        call.chainId().value()
            + "|"
            + call.signerAddress().canonical()
            + "|"
            + call.targetAddress().canonical()
            + "|"
            + call.valueWei()
            + "|"
            + call.calldata().toLowerCase(Locale.ROOT)
            + "|"
            + nonce
            + "|"
            + gasLimit
            + "|"
            + maxPriorityFeePerGas
            + "|"
            + maxFeePerGas;
    return new PreparedTransaction(
        call.chainId(),
        call.signerAddress(),
        call.targetAddress(),
        call.valueWei(),
        call.calldata().toLowerCase(Locale.ROOT),
        nonce,
        gasLimit,
        maxPriorityFeePerGas,
        maxFeePerGas,
        Hash.sha3String(canonical));
  }
}
