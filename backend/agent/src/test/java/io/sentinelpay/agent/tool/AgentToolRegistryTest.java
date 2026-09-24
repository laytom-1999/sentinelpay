package io.sentinelpay.agent.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/** The registry is the allow-list: unknown tools, wrong roles, and bad arguments all fail closed. */
class AgentToolRegistryTest {
  private static final ActorPrincipal OPS_VIEWER =
      new ActorPrincipal(
          "ops-viewer",
          ActorType.HUMAN_OPERATOR,
          Set.of(ActorRole.OPS_VIEWER),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);
  private static final ActorPrincipal APPROVER =
      new ActorPrincipal(
          "approver",
          ActorType.HUMAN_OPERATOR,
          Set.of(ActorRole.APPROVER),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);

  @Test
  void schemaRejectsUnknownFieldsMissingFieldsAndWrongTypes() {
    ToolSchema schema =
        new ToolSchema(
            "demo_tool",
            "Demo tool.",
            true,
            Set.of(ActorRole.OPS_VIEWER),
            Map.of(
                "paymentId", new ToolSchema.ParamSpec("uuid", "Payment identifier"),
                "limit", new ToolSchema.ParamSpec("integer", "Limit")),
            List.of("paymentId"),
            List.of("INVALID_ARGUMENTS"));

    assertEquals(Map.of("valid", true), schema.validate(Map.of("paymentId", "8f9c1a52-0c7d-4c5e-9a1a-51d6f5b3b1a0")));

    Map<String, Object> unknownField =
        schema.validate(Map.of("paymentId", "8f9c1a52-0c7d-4c5e-9a1a-51d6f5b3b1a0", "evil", "x"));
    assertEquals(false, unknownField.get("valid"));
    assertTrue(unknownField.get("errors").toString().contains("Unknown field"));

    Map<String, Object> missing = schema.validate(Map.of());
    assertEquals(false, missing.get("valid"));
    assertTrue(missing.get("errors").toString().contains("Missing required field"));

    Map<String, Object> wrongType = schema.validate(Map.of("paymentId", "not-a-uuid"));
    assertEquals(false, wrongType.get("valid"));
    assertTrue(wrongType.get("errors").toString().contains("must be of type uuid"));
  }

  @Test
  void rejectsToolsThatAreNotOnTheAllowList() {
    try (AgentToolRegistry registry = new AgentToolRegistry(Duration.ofSeconds(5))) {
      registry.register(readonlyTool("allowed_tool", Set.of(ActorRole.OPS_VIEWER)));

      Map<String, Object> result = registry.invoke("sendRawTransaction", OPS_VIEWER, Map.of());

      assertEquals("UNKNOWN_TOOL", errorCode(result));
    }
  }

  @Test
  void deniesDisallowedRolesWithoutRevealingResourceExistence() {
    try (AgentToolRegistry registry = new AgentToolRegistry(Duration.ofSeconds(5))) {
      registry.register(readonlyTool("restricted_tool", Set.of(ActorRole.OPS_VIEWER)));

      Map<String, Object> denied = registry.invoke("restricted_tool", APPROVER, Map.of());

      assertEquals("ACCESS_DENIED", errorCode(denied));
    }
  }

  @Test
  void returnsSchemaErrorsForInvalidArguments() {
    try (AgentToolRegistry registry = new AgentToolRegistry(Duration.ofSeconds(5))) {
      registry.register(uuidTool());

      Map<String, Object> rejected =
          registry.invoke("uuid_tool", OPS_VIEWER, Map.of("paymentId", "nope"));

      assertEquals("INVALID_ARGUMENTS", errorCode(rejected));
      assertTrue(rejected.containsKey("validationErrors"));
    }
  }

  @Test
  void onlyReadOnlyToolsCanBeRegistered() {
    try (AgentToolRegistry registry = new AgentToolRegistry(Duration.ofSeconds(5))) {
      AgentTool mutating =
          new AgentTool() {
            @Override
            public ToolSchema schema() {
              return new ToolSchema(
                  "mutating_tool", "Not allowed.", false, Set.of(ActorRole.OPS_VIEWER),
                  Map.of(), List.of(), List.of());
            }

            @Override
            public Map<String, Object> execute(ActorPrincipal actor, Map<String, Object> arguments) {
              return Map.of();
            }
          };

      assertThrows(IllegalArgumentException.class, () -> registry.register(mutating));
      assertThrows(
          IllegalArgumentException.class, () -> registry.registerControlledSideEffect(mutating));
    }
  }

  @Test
  void timeoutCancelsAnInterruptCooperativeReadOnlyTool() throws InterruptedException {
    AtomicBoolean interrupted = new AtomicBoolean();
    CountDownLatch started = new CountDownLatch(1);
    AgentTool slowTool =
        blockingTool(
            "slow_tool",
            () -> {
              started.countDown();
              try {
                Thread.sleep(10_000);
              } catch (InterruptedException exception) {
                interrupted.set(true);
                Thread.currentThread().interrupt();
              }
            });

    try (AgentToolRegistry registry = new AgentToolRegistry(Duration.ofMillis(20))) {
      registry.register(slowTool);
      Map<String, Object> result = registry.invoke("slow_tool", OPS_VIEWER, Map.of());

      assertEquals("TOOL_TIMEOUT", errorCode(result));
      assertTrue(started.await(1, TimeUnit.SECONDS));
      assertTrue(waitFor(interrupted, Duration.ofSeconds(1)));
    }
  }

  @Test
  void boundedExecutorRejectsExcessWorkAndClosesCleanly() throws Exception {
    ThreadPoolExecutor bounded =
        new ThreadPoolExecutor(
            1,
            1,
            0,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(1),
            new ThreadPoolExecutor.AbortPolicy());
    CountDownLatch release = new CountDownLatch(1);
    AgentTool blocking = blockingTool("blocking_tool", () -> await(release));

    AgentToolRegistry registry = new AgentToolRegistry(Duration.ofSeconds(2), bounded);
    registry.register(blocking);
    try (ExecutorService callers = Executors.newFixedThreadPool(2)) {
      var first = callers.submit(() -> registry.invoke("blocking_tool", OPS_VIEWER, Map.of()));
      assertTrue(waitFor(() -> bounded.getActiveCount() == 1, Duration.ofSeconds(1)));
      var second = callers.submit(() -> registry.invoke("blocking_tool", OPS_VIEWER, Map.of()));
      assertTrue(waitFor(() -> bounded.getQueue().size() == 1, Duration.ofSeconds(1)));

      Map<String, Object> rejected = registry.invoke("blocking_tool", OPS_VIEWER, Map.of());
      assertEquals("TOOL_BUSY", errorCode(rejected));

      release.countDown();
      assertEquals(true, first.get().get("ok"));
      assertEquals(true, second.get().get("ok"));
    } finally {
      registry.close();
    }
    assertTrue(bounded.isShutdown());
    assertEquals(
        "TOOL_RUNTIME_CLOSED",
        errorCode(registry.invoke("blocking_tool", OPS_VIEWER, Map.of())));
  }

  private static String errorCode(Map<String, Object> result) {
    Object error = result.get("error");
    assertTrue(error instanceof Map<?, ?>);
    return String.valueOf(((Map<?, ?>) error).get("code"));
  }

  private static AgentTool readonlyTool(String name, Set<ActorRole> roles) {
    return new AgentTool() {
      @Override
      public ToolSchema schema() {
        return new ToolSchema(name, "Test tool.", true, roles, Map.of(), List.of(), List.of());
      }

      @Override
      public Map<String, Object> execute(ActorPrincipal actor, Map<String, Object> arguments) {
        return Map.of("ok", true);
      }
    };
  }

  private static AgentTool uuidTool() {
    return new AgentTool() {
      @Override
      public ToolSchema schema() {
        return new ToolSchema(
            "uuid_tool",
            "UUID tool.",
            true,
            Set.of(ActorRole.OPS_VIEWER),
            Map.of("paymentId", new ToolSchema.ParamSpec("uuid", "Payment identifier")),
            List.of("paymentId"),
            List.of("INVALID_ARGUMENTS"));
      }

      @Override
      public Map<String, Object> execute(ActorPrincipal actor, Map<String, Object> arguments) {
        return Map.of("ok", true);
      }
    };
  }

  private static AgentTool blockingTool(String name, Runnable action) {
    return new AgentTool() {
      @Override
      public ToolSchema schema() {
        return new ToolSchema(
            name, "Blocking test tool.", true, Set.of(ActorRole.OPS_VIEWER),
            Map.of(), List.of(), List.of());
      }

      @Override
      public Map<String, Object> execute(ActorPrincipal actor, Map<String, Object> arguments) {
        action.run();
        return Map.of("ok", true);
      }
    };
  }

  private static void await(CountDownLatch latch) {
    try {
      latch.await();
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
    }
  }

  private static boolean waitFor(AtomicBoolean condition, Duration timeout)
      throws InterruptedException {
    return waitFor(condition::get, timeout);
  }

  private static boolean waitFor(java.util.function.BooleanSupplier condition, Duration timeout)
      throws InterruptedException {
    long deadline = System.nanoTime() + timeout.toNanos();
    while (System.nanoTime() < deadline) {
      if (condition.getAsBoolean()) {
        return true;
      }
      Thread.sleep(5);
    }
    return condition.getAsBoolean();
  }
}
