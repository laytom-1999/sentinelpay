package io.sentinelpay.app.payment;

import io.sentinelpay.domain.payment.PaymentIntent;
import io.sentinelpay.domain.payment.PaymentTimelineEntry;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

record PaymentResponse(
    UUID id,
    String merchantId,
    String status,
    long chainId,
    String tokenAddress,
    int tokenDecimals,
    String amountAtomic,
    String recipient,
    String paymentReference,
    Instant createdAt,
    Instant updatedAt,
    List<TimelineEventResponse> timeline) {
  static PaymentResponse from(PaymentIntent payment) {
    return new PaymentResponse(
        payment.id().value(),
        payment.merchantId().value(),
        payment.status().name(),
        payment.chainId().value(),
        payment.token().address().canonical(),
        payment.token().decimals(),
        payment.amount().value(),
        payment.recipient().canonical(),
        payment.paymentReference(),
        payment.createdAt(),
        payment.updatedAt(),
        payment.timeline().stream().map(TimelineEventResponse::from).toList());
  }

  record TimelineEventResponse(
      UUID id, String type, String status, Instant occurredAt, String actorType, String evidenceReference) {
    static TimelineEventResponse from(PaymentTimelineEntry event) {
      return new TimelineEventResponse(
          event.id(),
          event.type().name(),
          event.status().name(),
          event.occurredAt(),
          event.actorType().name(),
          event.evidenceReference());
    }
  }
}
