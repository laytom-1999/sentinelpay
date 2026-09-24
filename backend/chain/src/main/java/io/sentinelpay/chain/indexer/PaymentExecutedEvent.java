package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.util.Objects;

/** Parsed PaymentRouter evidence; it has no authority to alter payment state by itself. */
public record PaymentExecutedEvent(
    ChainEventKey key,
    BigInteger blockNumber,
    String blockHash,
    EvmAddress contractAddress,
    EvmAddress payer,
    EvmAddress token,
    EvmAddress recipient,
    BigInteger amount,
    String paymentReference) {
  public PaymentExecutedEvent {
    Objects.requireNonNull(key, "Event key must not be null");
    Objects.requireNonNull(blockNumber, "Block number must not be null");
    Objects.requireNonNull(contractAddress, "Contract address must not be null");
    Objects.requireNonNull(payer, "Payer must not be null");
    Objects.requireNonNull(token, "Token must not be null");
    Objects.requireNonNull(recipient, "Recipient must not be null");
    Objects.requireNonNull(amount, "Amount must not be null");
    if (blockNumber.signum() < 0 || amount.signum() < 0) {
      throw new IllegalArgumentException("Block number and amount must not be negative");
    }
    blockHash = HexValues.hash(blockHash, "Event block hash");
    paymentReference = HexValues.hash(paymentReference, "Payment reference");
  }

  public IndexedChainEvent indexedEvent(BlockHeader header) {
    Objects.requireNonNull(header, "Block header must not be null");
    if (!key.chainId().equals(header.chainId())
        || !blockNumber.equals(header.number())
        || !blockHash.equals(header.hash())) {
      throw new IllegalArgumentException("Event does not match its indexed block header");
    }
    return new IndexedChainEvent(
        key, header, contractAddress, "PAYMENT_EXECUTED", paymentReference, true);
  }
}
