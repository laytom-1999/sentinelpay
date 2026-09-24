package io.sentinelpay.payment;

import java.util.Objects;
import java.util.function.Supplier;

/** Executes a unit of application work atomically when a persistent adapter supports transactions. */
public interface TransactionRunner {
  <T> T required(Supplier<T> work);

  default void required(Runnable work) {
    Objects.requireNonNull(work, "Transactional work must not be null");
    required(
        () -> {
          work.run();
          return null;
        });
  }

  static TransactionRunner direct() {
    return new TransactionRunner() {
      @Override
      public <T> T required(Supplier<T> work) {
        return Objects.requireNonNull(work, "Transactional work must not be null").get();
      }
    };
  }
}
