package io.sentinelpay.payment;

import io.sentinelpay.domain.payment.PaymentIntent;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Local process adapter used until the PostgreSQL persistence adapter is introduced. */
public final class InMemoryPaymentIntentRepository implements PaymentIntentRepository {
  private final ConcurrentHashMap<IdempotencySlot, PaymentIntent> paymentsByIdempotencyKey =
      new ConcurrentHashMap<>();
  private final ConcurrentHashMap<MerchantPaymentId, PaymentIntent> paymentsByMerchantAndId =
      new ConcurrentHashMap<>();

  @Override
  public Optional<PaymentIntent> insertIfAbsent(PaymentIntent payment) {
    IdempotencySlot slot = new IdempotencySlot(payment.merchantId().value(), payment.idempotencyKey().value());
    PaymentIntent existing = paymentsByIdempotencyKey.putIfAbsent(slot, payment);
    if (existing != null) {
      return Optional.of(existing);
    }
    paymentsByMerchantAndId.put(
        new MerchantPaymentId(payment.merchantId().value(), payment.id().value()), payment);
    return Optional.empty();
  }

  @Override
  public void save(PaymentIntent payment) {
    paymentsByIdempotencyKey.put(
        new IdempotencySlot(payment.merchantId().value(), payment.idempotencyKey().value()), payment);
    paymentsByMerchantAndId.put(
        new MerchantPaymentId(payment.merchantId().value(), payment.id().value()), payment);
  }

  @Override
  public Optional<PaymentIntent> findByMerchantIdAndId(String merchantId, UUID id) {
    return Optional.ofNullable(paymentsByMerchantAndId.get(new MerchantPaymentId(merchantId, id)));
  }

  @Override
  public List<PaymentIntent> findByMerchantId(String merchantId) {
    return paymentsByMerchantAndId.values().stream()
        .filter(payment -> payment.merchantId().value().equals(merchantId))
        .sorted(Comparator.comparing(PaymentIntent::createdAt).thenComparing(payment -> payment.id().value()).reversed())
        .toList();
  }

  @Override
  public List<PaymentIntent> listAllForOperationalMetrics() {
    return List.copyOf(paymentsByMerchantAndId.values());
  }

  private record IdempotencySlot(String merchantId, String idempotencyKey) {}

  private record MerchantPaymentId(String merchantId, UUID paymentId) {}
}
