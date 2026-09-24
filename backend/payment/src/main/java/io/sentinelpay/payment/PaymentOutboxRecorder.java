package io.sentinelpay.payment;

import io.sentinelpay.domain.event.AggregateReference;
import io.sentinelpay.domain.event.EventEnvelope;
import io.sentinelpay.domain.event.OutboxEventType;
import io.sentinelpay.domain.payment.PaymentIntent;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Builds the versioned payment event payload, validates it through {@link EventEnvelope} so no
 * sensitive field can leak, and appends it to the outbox. The trace ID is the outbox-local marker
 * until real trace propagation arrives with the PostgreSQL adapter.
 */
public final class PaymentOutboxRecorder implements OutboxRecorder {
  private static final String AGGREGATE_TYPE = "payment";
  private static final String OUTBOX_TRACE_MARKER = "outbox";

  private final OutboxStore outbox;

  public PaymentOutboxRecorder(OutboxStore outbox) {
    this.outbox = Objects.requireNonNull(outbox, "Outbox store must not be null");
  }

  @Override
  public void record(PaymentIntent payment, OutboxEventType eventType, Instant occurredAt) {
    Objects.requireNonNull(payment, "Payment must not be null");
    Objects.requireNonNull(eventType, "Event type must not be null");
    Objects.requireNonNull(occurredAt, "Occurrence time must not be null");
    Map<String, Object> payload = payloadOf(payment);
    EventEnvelope envelope =
        new EventEnvelope(
            UUID.randomUUID(),
            eventType.wireName(),
            1,
            occurredAt,
            new AggregateReference(AGGREGATE_TYPE, payment.id().value()),
            payment.merchantId().value(),
            OUTBOX_TRACE_MARKER,
            payload);
    outbox.append(
        new OutboxRecord(
            envelope.eventId(),
            AGGREGATE_TYPE,
            payment.id().value(),
            eventType,
            envelope.schemaVersion(),
            CanonicalJsonWriter.write(envelope.payload()),
            occurredAt,
            null));
  }

  private static Map<String, Object> payloadOf(PaymentIntent payment) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("paymentId", payment.id().value().toString());
    payload.put("merchantId", payment.merchantId().value());
    payload.put("chainId", payment.chainId().value());
    payload.put("tokenAddress", payment.token().address().canonical());
    payload.put("amountAtomic", payment.amount().value());
    payload.put("recipient", payment.recipient().canonical());
    payload.put("status", payment.status().name());
    return payload;
  }
}
