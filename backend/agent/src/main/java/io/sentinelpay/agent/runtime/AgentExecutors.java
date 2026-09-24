package io.sentinelpay.agent.runtime;

import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Creates small, bounded platform-thread executors for external and tool calls. */
public final class AgentExecutors {
  private AgentExecutors() {}

  public static ExecutorService bounded(String threadPrefix, int threads, int queueCapacity) {
    Objects.requireNonNull(threadPrefix, "Thread prefix must not be null");
    if (threadPrefix.isBlank() || threads < 1 || queueCapacity < 1) {
      throw new IllegalArgumentException("Executor name and capacities must be positive");
    }
    return new ThreadPoolExecutor(
        threads,
        threads,
        0L,
        TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(queueCapacity),
        Thread.ofPlatform().name(threadPrefix + "-", 0).factory(),
        new ThreadPoolExecutor.AbortPolicy());
  }
}
