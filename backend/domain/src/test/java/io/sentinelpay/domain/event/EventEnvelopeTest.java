package io.sentinelpay.domain.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EventEnvelopeTest {
  @Test
  void preservesVersionedTenantScopedEventMetadata() {
    UUID paymentId = UUID.randomUUID();
    EventEnvelope envelope =
        new EventEnvelope(
            UUID.randomUUID(),
            OutboxEventType.PAYMENT_TRANSACTION_SUBMITTED_V1.wireName(),
            1,
            Instant.parse("2026-07-30T00:00:00Z"),
            new AggregateReference("payment_intent", paymentId),
            "demo-merchant",
            "trace-00000001",
            Map.of("transactionHash", "0xabc"));

    assertEquals(paymentId, envelope.aggregate().id());
    assertEquals("demo-merchant", envelope.merchantId());
  }

  @Test
  void rejectsCredentialBearingEventPayloads() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new EventEnvelope(
                UUID.randomUUID(),
                "payment.created.v1",
                1,
                Instant.now(),
                new AggregateReference("payment_intent", UUID.randomUUID()),
                "demo-merchant",
                "trace-00000002",
                Map.of("accessToken", "must-not-be-published")));
  }
}
