package io.sentinelpay.chain.transaction;

import io.sentinelpay.domain.payment.PaymentId;
import io.sentinelpay.domain.model.ChainId;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Process-local adapter used by unit tests and the non-PostgreSQL profile. */
public final class InMemoryChainTransactionStore implements ChainTransactionStore {
  private final ConcurrentHashMap<PaymentId, ChainTransaction> transactions = new ConcurrentHashMap<>();

  @Override
  public ChainTransaction recordSubmitted(ChainTransaction transaction) {
    ChainTransaction existing = transactions.putIfAbsent(transaction.paymentId(), transaction);
    if (existing == null || existing.transactionHash().equals(transaction.transactionHash())) {
      return existing == null ? transaction : existing;
    }
    throw new IllegalStateException("Payment already has a different submitted transaction");
  }

  @Override
  public Optional<ChainTransaction> findByPaymentId(PaymentId paymentId) {
    return Optional.ofNullable(transactions.get(paymentId));
  }

  @Override
  public List<ChainTransaction> findByMerchantId(String merchantId) {
    return transactions.values().stream()
        .filter(transaction -> transaction.merchantId().value().equals(merchantId))
        .sorted(Comparator.comparing(ChainTransaction::submittedAt).reversed())
        .toList();
  }

  @Override
  public List<ChainTransaction> findByChainIdAndBlockHash(ChainId chainId, String blockHash) {
    return transactions.values().stream()
        .filter(transaction -> transaction.chainId().equals(chainId))
        .filter(transaction -> blockHash.equals(transaction.blockHash()))
        .toList();
  }

  @Override
  public void save(ChainTransaction transaction) {
    transactions.put(transaction.paymentId(), transaction);
  }
}
