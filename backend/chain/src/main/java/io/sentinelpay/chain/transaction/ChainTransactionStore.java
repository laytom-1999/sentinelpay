package io.sentinelpay.chain.transaction;

import io.sentinelpay.domain.payment.PaymentId;
import io.sentinelpay.domain.model.ChainId;
import java.util.List;
import java.util.Optional;

/** Persistence port for submission and receipt evidence. */
public interface ChainTransactionStore {
  ChainTransaction recordSubmitted(ChainTransaction transaction);

  Optional<ChainTransaction> findByPaymentId(PaymentId paymentId);

  /** Merchant-scoped listing for operational consoles, newest submission first. */
  List<ChainTransaction> findByMerchantId(String merchantId);

  List<ChainTransaction> findByChainIdAndBlockHash(ChainId chainId, String blockHash);

  void save(ChainTransaction transaction);
}
