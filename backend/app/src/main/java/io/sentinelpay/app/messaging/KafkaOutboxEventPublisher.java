package io.sentinelpay.app.messaging;

import io.sentinelpay.payment.EventPublisher;
import io.sentinelpay.payment.OutboxRecord;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;

/** Kafka/Redpanda adapter that waits for the broker acknowledgement before outbox publication. */
public final class KafkaOutboxEventPublisher implements EventPublisher {
  private final Producer<String, String> producer;
  private final KafkaEventEnvelopeCodec codec;
  private final Duration acknowledgementTimeout;

  public KafkaOutboxEventPublisher(
      Producer<String, String> producer,
      KafkaEventEnvelopeCodec codec,
      Duration acknowledgementTimeout) {
    this.producer = Objects.requireNonNull(producer, "Kafka producer must not be null");
    this.codec = Objects.requireNonNull(codec, "Event codec must not be null");
    this.acknowledgementTimeout =
        Objects.requireNonNull(acknowledgementTimeout, "Acknowledgement timeout must not be null");
  }

  @Override
  public void publish(OutboxRecord record) {
    Objects.requireNonNull(record, "Outbox record must not be null");
    ProducerRecord<String, String> message =
        new ProducerRecord<>(
            record.eventType().wireName(), record.id().toString(), codec.encode(record));
    try {
      producer.send(message).get(acknowledgementTimeout.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted while waiting for Kafka acknowledgement", exception);
    } catch (ExecutionException | java.util.concurrent.TimeoutException exception) {
      throw new IllegalStateException("Kafka did not acknowledge the outbox event", exception);
    }
  }
}
