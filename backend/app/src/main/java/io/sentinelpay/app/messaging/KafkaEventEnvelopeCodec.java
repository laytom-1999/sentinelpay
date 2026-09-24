package io.sentinelpay.app.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.sentinelpay.domain.event.AggregateReference;
import io.sentinelpay.domain.event.EventEnvelope;
import io.sentinelpay.payment.OutboxRecord;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Converts durable outbox rows to and from the versioned Kafka wire envelope. */
public final class KafkaEventEnvelopeCodec {
  private static final TypeReference<LinkedHashMap<String, Object>> PAYLOAD_TYPE =
      new TypeReference<>() {};

  private final ObjectMapper objectMapper;

  public KafkaEventEnvelopeCodec(ObjectMapper objectMapper) {
    this.objectMapper = Objects.requireNonNull(objectMapper, "Object mapper must not be null");
  }

  public String encode(OutboxRecord record) {
    Objects.requireNonNull(record, "Outbox record must not be null");
    try {
      JsonNode payload = objectMapper.readTree(record.payloadJson());
      String merchantId = requiredText(payload, "merchantId");
      ObjectNode aggregate = objectMapper.createObjectNode();
      aggregate.put("type", record.aggregateType());
      aggregate.put("id", record.aggregateId().toString());

      ObjectNode envelope = objectMapper.createObjectNode();
      envelope.put("eventId", record.id().toString());
      envelope.put("eventType", record.eventType().wireName());
      envelope.put("schemaVersion", record.schemaVersion());
      envelope.put("occurredAt", record.createdAt().toString());
      envelope.set("aggregate", aggregate);
      envelope.put("merchantId", merchantId);
      envelope.put("traceId", "outbox-" + record.id());
      envelope.set("payload", payload);
      return objectMapper.writeValueAsString(envelope);
    } catch (JsonProcessingException exception) {
      throw new IllegalArgumentException("Outbox payload is not valid JSON", exception);
    }
  }

  public EventEnvelope decode(String message) {
    Objects.requireNonNull(message, "Kafka message must not be null");
    try {
      JsonNode envelope = objectMapper.readTree(message);
      JsonNode aggregate = requiredObject(envelope, "aggregate");
      JsonNode payloadNode = requiredObject(envelope, "payload");
      Map<String, Object> payload = objectMapper.convertValue(payloadNode, PAYLOAD_TYPE);
      return new EventEnvelope(
          UUID.fromString(requiredText(envelope, "eventId")),
          requiredText(envelope, "eventType"),
          requiredInt(envelope, "schemaVersion"),
          Instant.parse(requiredText(envelope, "occurredAt")),
          new AggregateReference(
              requiredText(aggregate, "type"), UUID.fromString(requiredText(aggregate, "id"))),
          requiredText(envelope, "merchantId"),
          requiredText(envelope, "traceId"),
          payload);
    } catch (JsonProcessingException exception) {
      throw new IllegalArgumentException("Kafka message is not valid JSON", exception);
    }
  }

  private static JsonNode requiredObject(JsonNode parent, String field) {
    JsonNode value = parent.path(field);
    if (!value.isObject()) {
      throw new IllegalArgumentException("Kafka event field must be an object: " + field);
    }
    return value;
  }

  private static String requiredText(JsonNode parent, String field) {
    JsonNode value = parent.path(field);
    if (!value.isTextual() || value.textValue().isBlank()) {
      throw new IllegalArgumentException("Kafka event field must be non-blank text: " + field);
    }
    return value.textValue();
  }

  private static int requiredInt(JsonNode parent, String field) {
    JsonNode value = parent.path(field);
    if (!value.canConvertToInt() || value.intValue() < 1) {
      throw new IllegalArgumentException("Kafka event field must be a positive integer: " + field);
    }
    return value.intValue();
  }
}
