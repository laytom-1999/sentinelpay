package io.sentinelpay.payment;

/** Broker delivery port. Topics are derived from the event wire name. */
public interface EventPublisher {
  void publish(OutboxRecord record);
}
