package io.sentinelpay.payment;

import io.sentinelpay.domain.access.MerchantScopedRepository;
import io.sentinelpay.domain.payment.PaymentIntent;
import java.util.List;
import java.util.Optional;

/** Persistence port. Every read names the merchant scope and every write is atomically idempotent. */
public interface PaymentIntentRepository extends MerchantScopedRepository<PaymentIntent> {
  Optional<PaymentIntent> insertIfAbsent(PaymentIntent payment);

  void save(PaymentIntent payment);

  /** Merchant-scoped listing for operational consoles, newest first. */
  List<PaymentIntent> findByMerchantId(String merchantId);

  /** Cross-tenant aggregate reserved for ops gauges; never serves merchant-scoped reads. */
  List<PaymentIntent> listAllForOperationalMetrics();
}
