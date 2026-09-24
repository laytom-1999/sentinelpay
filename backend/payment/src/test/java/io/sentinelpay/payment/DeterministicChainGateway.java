package io.sentinelpay.payment;

import io.sentinelpay.chain.gateway.BroadcastResult;
import io.sentinelpay.chain.gateway.ChainGateway;
import io.sentinelpay.chain.gateway.ChainGatewayException;
import io.sentinelpay.chain.gateway.ChainReceipt;
import io.sentinelpay.chain.gateway.PreparedTransaction;
import io.sentinelpay.chain.gateway.SignedTransaction;
import io.sentinelpay.chain.gateway.TransactionCall;
import io.sentinelpay.chain.gateway.TransactionFeePolicy;
import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.web3j.crypto.Hash;

/** Deterministic low-level gateway used by payment orchestration tests. */
final class DeterministicChainGateway implements ChainGateway {
  private final Optional<ChainReceipt> approvalReceipt;
  private final Optional<ChainReceipt> receipt;
  private final ChainGatewayException failure;
  private final BigInteger latestBlock;
  private final Instant now;
  private final List<TransactionCall> preparedCalls = new ArrayList<>();
  private final List<SignedTransaction> broadcasts = new ArrayList<>();
  private boolean broadcastUnknownOnce;

  DeterministicChainGateway(
      Optional<ChainReceipt> receipt,
      ChainGatewayException failure,
      BigInteger latestBlock,
      Instant now) {
    this(receipt, receipt, failure, latestBlock, now);
  }

  DeterministicChainGateway(
      Optional<ChainReceipt> approvalReceipt,
      Optional<ChainReceipt> receipt,
      ChainGatewayException failure,
      BigInteger latestBlock,
      Instant now) {
    this(approvalReceipt, receipt, failure, latestBlock, now, false);
  }

  DeterministicChainGateway(
      Optional<ChainReceipt> approvalReceipt,
      Optional<ChainReceipt> receipt,
      ChainGatewayException failure,
      BigInteger latestBlock,
      Instant now,
      boolean broadcastUnknownOnce) {
    this.approvalReceipt = approvalReceipt;
    this.receipt = receipt;
    this.failure = failure;
    this.latestBlock = latestBlock;
    this.now = now;
    this.broadcastUnknownOnce = broadcastUnknownOnce;
  }

  List<TransactionCall> preparedCalls() {
    return List.copyOf(preparedCalls);
  }

  List<SignedTransaction> broadcasts() {
    return List.copyOf(broadcasts);
  }

  @Override
  public BigInteger pendingNonce(ChainId chainId, EvmAddress signerAddress) {
    failIfConfigured();
    return BigInteger.valueOf(7);
  }

  @Override
  public PreparedTransaction prepare(
      TransactionCall call, BigInteger nonce, TransactionFeePolicy feePolicy) {
    failIfConfigured();
    preparedCalls.add(call);
    return PreparedTransaction.create(
        call,
        nonce,
        BigInteger.valueOf(100_000),
        BigInteger.valueOf(1_000_000_000L),
        BigInteger.valueOf(2_000_000_000L));
  }

  @Override
  public SignedTransaction sign(PreparedTransaction transaction) {
    failIfConfigured();
    String raw = "0x" + String.format("%064x", transaction.nonce().add(BigInteger.ONE));
    return new SignedTransaction(transaction, raw, new TransactionHash(Hash.sha3(raw)));
  }

  @Override
  public BroadcastResult broadcast(SignedTransaction transaction) {
    failIfConfigured();
    broadcasts.add(transaction);
    if (broadcastUnknownOnce) {
      broadcastUnknownOnce = false;
      throw new ChainGatewayException(
          "BROADCAST_UNKNOWN", "simulated response timeout", true);
    }
    return new BroadcastResult(transaction.transactionHash(), "test-rpc", now);
  }

  @Override
  public boolean transactionKnown(TransactionHash transactionHash) {
    return false;
  }

  @Override
  public Optional<ChainReceipt> findReceipt(TransactionHash transactionHash) {
    Optional<ChainReceipt> selected =
        broadcasts.isEmpty()
                || broadcasts.getFirst().transactionHash().equals(transactionHash)
            ? approvalReceipt
            : receipt;
    return selected.map(
        value ->
            new ChainReceipt(
                transactionHash,
                value.successful(),
                value.blockNumber(),
                value.blockHash()));
  }

  @Override
  public BigInteger latestBlockNumber(ChainId chainId) {
    return latestBlock;
  }

  private void failIfConfigured() {
    if (failure != null) {
      throw failure;
    }
  }
}
