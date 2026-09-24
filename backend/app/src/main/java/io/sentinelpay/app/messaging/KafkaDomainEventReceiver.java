package io.sentinelpay.app.messaging;

import io.sentinelpay.payment.IdempotentEventConsumer;
import java.time.Duration;
import java.util.Collection;
import java.util.Objects;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;

/** Polls domain events and commits offsets only after every record passes the durable ledger. */
public final class KafkaDomainEventReceiver implements AutoCloseable {
  private final Consumer<String, String> consumer;
  private final KafkaEventEnvelopeCodec codec;
  private final IdempotentEventConsumer eventConsumer;

  public KafkaDomainEventReceiver(
      Consumer<String, String> consumer,
      KafkaEventEnvelopeCodec codec,
      IdempotentEventConsumer eventConsumer,
      Collection<String> topics) {
    this.consumer = Objects.requireNonNull(consumer, "Kafka consumer must not be null");
    this.codec = Objects.requireNonNull(codec, "Event codec must not be null");
    this.eventConsumer = Objects.requireNonNull(eventConsumer, "Event consumer must not be null");
    consumer.subscribe(Objects.requireNonNull(topics, "Topics must not be null"));
  }

  public int pollBatch(Duration timeout) {
    ConsumerRecords<String, String> messages =
        consumer.poll(Objects.requireNonNull(timeout, "Poll timeout must not be null"));
    for (ConsumerRecord<String, String> message : messages) {
      eventConsumer.consume(codec.decode(message.value()));
    }
    if (!messages.isEmpty()) {
      consumer.commitSync();
    }
    return messages.count();
  }

  @Override
  public void close() {
    consumer.close();
  }
}
