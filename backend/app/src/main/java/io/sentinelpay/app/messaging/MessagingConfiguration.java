package io.sentinelpay.app.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.app.observability.OperationalObservation;
import io.sentinelpay.domain.event.OutboxEventType;
import io.sentinelpay.payment.EventPublisher;
import io.sentinelpay.payment.IdempotentEventConsumer;
import io.sentinelpay.payment.JdbcTransactionManager;
import io.sentinelpay.payment.OutboxStore;
import io.sentinelpay.payment.PollingOutboxPublisher;
import io.sentinelpay.payment.ProcessedEventStore;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables restart-safe Redpanda workers only for the explicit PostgreSQL messaging profile. */
@Configuration
@Profile("postgres")
@EnableScheduling
@ConditionalOnProperty(prefix = "sentinelpay.messaging", name = "enabled", havingValue = "true")
class MessagingConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(MessagingConfiguration.class);

  @Bean
  KafkaEventEnvelopeCodec kafkaEventEnvelopeCodec(ObjectMapper objectMapper) {
    return new KafkaEventEnvelopeCodec(objectMapper);
  }

  @Bean(destroyMethod = "close")
  Producer<String, String> domainEventProducer(
      @Value("${sentinelpay.messaging.bootstrap-servers}") String bootstrapServers) {
    Map<String, Object> properties =
        Map.of(
            ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
            bootstrapServers,
            ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,
            StringSerializer.class,
            ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG,
            StringSerializer.class,
            ProducerConfig.ACKS_CONFIG,
            "all",
            ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG,
            true);
    return new KafkaProducer<>(properties);
  }

  @Bean
  EventPublisher eventPublisher(
      Producer<String, String> domainEventProducer, KafkaEventEnvelopeCodec codec) {
    return new KafkaOutboxEventPublisher(domainEventProducer, codec, Duration.ofSeconds(30));
  }

  @Bean
  PollingOutboxPublisher pollingOutboxPublisher(
      OutboxStore outboxStore,
      EventPublisher eventPublisher,
      Clock paymentClock,
      @Value("${sentinelpay.messaging.batch-size:100}") int batchSize) {
    return new PollingOutboxPublisher(outboxStore, eventPublisher, paymentClock, batchSize);
  }

  @Bean
  IdempotentEventConsumer domainEventConsumer(
      ProcessedEventStore processedEvents,
      IdempotentEventConsumer.EventOrderTracker eventOrderTracker,
      JdbcTransactionManager transactions) {
    return new IdempotentEventConsumer(
        processedEvents,
        eventOrderTracker,
        envelope ->
            LOG.info(
                "Applied domain event type={} eventId={} aggregateId={}",
                envelope.eventType(),
                envelope.eventId(),
                envelope.aggregate().id()),
        transactions);
  }

  @Bean(destroyMethod = "close")
  KafkaDomainEventReceiver kafkaDomainEventReceiver(
      KafkaEventEnvelopeCodec codec,
      IdempotentEventConsumer eventConsumer,
      @Value("${sentinelpay.messaging.bootstrap-servers}") String bootstrapServers,
      @Value("${sentinelpay.messaging.consumer-group:sentinelpay-domain-events}") String consumerGroup) {
    Map<String, Object> properties =
        Map.of(
            ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
            bootstrapServers,
            ConsumerConfig.GROUP_ID_CONFIG,
            consumerGroup,
            ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
            StringDeserializer.class,
            ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
            StringDeserializer.class,
            ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
            false,
            ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
            "earliest",
            ConsumerConfig.ISOLATION_LEVEL_CONFIG,
            "read_committed");
    List<String> topics =
        Arrays.stream(OutboxEventType.values()).map(OutboxEventType::wireName).toList();
    return new KafkaDomainEventReceiver(
        new KafkaConsumer<>(properties), codec, eventConsumer, topics);
  }

  @Bean
  MessagingWorker messagingWorker(
      PollingOutboxPublisher outboxPublisher,
      KafkaDomainEventReceiver eventReceiver,
      OperationalObservation observations) {
    return new MessagingWorker(outboxPublisher, eventReceiver, observations);
  }
}
