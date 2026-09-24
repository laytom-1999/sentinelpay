package io.sentinelpay.app.observability;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.Objects;
import java.util.function.Supplier;

/** Creates low-cardinality operational observations that become both metrics and trace spans. */
public final class OperationalObservation {
  private final ObservationRegistry registry;

  public OperationalObservation(ObservationRegistry registry) {
    this.registry = Objects.requireNonNull(registry, "Observation registry must not be null");
  }

  public <T> T observe(String name, String operation, Supplier<T> work) {
    Objects.requireNonNull(work, "Observed work must not be null");
    return Observation.createNotStarted(name, registry)
        .lowCardinalityKeyValue("operation", operation)
        .observe(work);
  }

  public void observe(String name, String operation, Runnable work) {
    Objects.requireNonNull(work, "Observed work must not be null");
    observe(
        name,
        operation,
        () -> {
          work.run();
          return null;
        });
  }
}
