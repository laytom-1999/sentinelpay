package io.sentinelpay.app.messaging;

import io.micrometer.observation.ObservationRegistry;
import io.sentinelpay.app.observability.OperationalObservation;
import io.sentinelpay.payment.PollingOutboxPublisher;
import java.time.Duration;
import java.util.Objects;
import org.springframework.scheduling.annotation.Scheduled;

/** Runs bounded outbox publication and consumer polling loops on the Spring scheduler. */
final class MessagingWorker {
  private final PollingOutboxPublisher publisher;
  private final KafkaDomainEventReceiver receiver;
  private final OperationalObservation observations;

  MessagingWorker(PollingOutboxPublisher publisher, KafkaDomainEventReceiver receiver) {
    this(
        publisher,
        receiver,
        new OperationalObservation(ObservationRegistry.NOOP));
  }

  MessagingWorker(
      PollingOutboxPublisher publisher,
      KafkaDomainEventReceiver receiver,
      OperationalObservation observations) {
    this.publisher = Objects.requireNonNull(publisher, "Outbox publisher must not be null");
    this.receiver = Objects.requireNonNull(receiver, "Event receiver must not be null");
    this.observations = Objects.requireNonNull(observations, "Observations must not be null");
  }

  @Scheduled(fixedDelayString = "${sentinelpay.messaging.publish-delay-ms:1000}")
  void publishOutboxBatch() {
    observations.observe("sentinelpay.outbox.publish", "poll", publisher::publishBatch);
  }

  @Scheduled(fixedDelayString = "${sentinelpay.messaging.consume-delay-ms:1000}")
  void consumeDomainEvents() {
    observations.observe(
        "sentinelpay.messaging.consume", "poll", () -> receiver.pollBatch(Duration.ofMillis(250)));
  }
}
