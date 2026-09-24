package io.sentinelpay.agent.copilot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.agent.tool.AgentTool;
import io.sentinelpay.agent.tool.AgentToolRegistry;
import io.sentinelpay.agent.tool.ToolSchema;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

class SpringAiChatModelAdapterTest {
  private final ObjectMapper objectMapper = new ObjectMapper();

  @Test
  void convertsTypedOutputAndPreservesProviderUsage() {
    String json =
        """
        {"summary":"Insufficient evidence to judge","facts":[],"inference":[],
         "recommendedAction":"Escalate with the trace.","citations":[],
         "requiresHumanApproval":false}
        """;
    var providerResponse =
        new org.springframework.ai.chat.model.ChatResponse(
            List.of(new Generation(new AssistantMessage(json))),
            ChatResponseMetadata.builder().usage(new DefaultUsage(11, 7, 18)).build());
    CapturingModel provider = new CapturingModel(providerResponse);

    try (SpringAiChatModelAdapter adapter = adapter(provider, Duration.ofSeconds(1))) {
      ChatResponse response = adapter.respond(request());

      assertFalse(response.wantsTools());
      assertEquals(11, response.usage().promptTokens());
      assertEquals(7, response.usage().completionTokens());
      assertTrue(response.finalOutput().contains("Insufficient evidence to judge"));
      assertFalse(
          org.springframework.ai.model.tool.ToolCallingChatOptions.isInternalToolExecutionEnabled(
              provider.prompt.getOptions()));
      String systemPrompt =
          ((SystemMessage) provider.prompt.getInstructions().getFirst()).getText();
      assertTrue(systemPrompt.contains("Choose exactly one response mode"));
      assertTrue(systemPrompt.contains("provider's native tool/function-calling mechanism"));
      assertTrue(systemPrompt.contains("The schema below applies only to FINAL MODE"));
      assertFalse(systemPrompt.contains("The final response must conform exactly"));
    }
  }

  @Test
  void malformedProviderToolArgumentsReachTheExistingSchemaGuard() {
    var toolCall =
        new AssistantMessage.ToolCall("call-1", "function", "demo_tool", "not-json");
    var assistant = AssistantMessage.builder().content("").toolCalls(List.of(toolCall)).build();
    CapturingModel provider =
        new CapturingModel(
            new org.springframework.ai.chat.model.ChatResponse(List.of(new Generation(assistant))));

    try (SpringAiChatModelAdapter adapter = adapter(provider, Duration.ofSeconds(1))) {
      ChatResponse response = adapter.respond(request());

      assertTrue(response.wantsTools());
      assertTrue(response.toolCalls().getFirst().arguments().containsKey("__malformedToolArguments"));
    }
  }

  @Test
  void providerTimeoutHasAStableFailureCodeAndCancelsCooperativeWork() throws InterruptedException {
    AtomicBoolean interrupted = new AtomicBoolean();
    CountDownLatch started = new CountDownLatch(1);
    org.springframework.ai.chat.model.ChatModel slowProvider =
        prompt -> {
          started.countDown();
          try {
            Thread.sleep(500);
          } catch (InterruptedException exception) {
            interrupted.set(true);
            Thread.currentThread().interrupt();
          }
          return new org.springframework.ai.chat.model.ChatResponse(
              List.of(new Generation(new AssistantMessage("{}"))));
        };

    try (SpringAiChatModelAdapter adapter = adapter(slowProvider, Duration.ofMillis(10))) {
      AgentModelException exception =
          assertThrows(AgentModelException.class, () -> adapter.respond(request()));
      assertEquals("PROVIDER_TIMEOUT", exception.code());
      assertTrue(started.await(1, TimeUnit.SECONDS));
      assertTrue(waitFor(interrupted, Duration.ofSeconds(1)));
    }
  }

  @Test
  void closedProviderExecutorRejectsNewCalls() {
    CapturingModel provider =
        new CapturingModel(
            new org.springframework.ai.chat.model.ChatResponse(
                List.of(new Generation(new AssistantMessage("{}")))));
    SpringAiChatModelAdapter adapter = adapter(provider, Duration.ofSeconds(1));

    adapter.close();

    AgentModelException exception =
        assertThrows(AgentModelException.class, () -> adapter.respond(request()));
    assertEquals("PROVIDER_BUSY", exception.code());
  }

  @Test
  void providerRateLimitHasAStableFailureCode() {
    org.springframework.ai.chat.model.ChatModel rateLimited =
        prompt -> {
          throw new IllegalStateException("429 rate limit exceeded");
        };

    try (SpringAiChatModelAdapter adapter = adapter(rateLimited, Duration.ofSeconds(1))) {
      AgentModelException exception =
          assertThrows(AgentModelException.class, () -> adapter.respond(request()));
      assertEquals("PROVIDER_RATE_LIMIT", exception.code());
    }
  }

  @Test
  void toolCallbackPublishesStrictSchemaButCannotExecute() {
    ToolSchema schema = demoTool().schema();
    SpringAiToolCallbackAdapter callback = new SpringAiToolCallbackAdapter(schema, objectMapper);

    assertTrue(callback.getToolDefinition().inputSchema().contains("additionalProperties"));
    assertThrows(UnsupportedOperationException.class, () -> callback.call("{}"));
  }

  private SpringAiChatModelAdapter adapter(
      org.springframework.ai.chat.model.ChatModel provider, Duration timeout) {
    AgentToolRegistry tools = new AgentToolRegistry(Duration.ofSeconds(1));
    tools.register(demoTool());
    return new SpringAiChatModelAdapter(
        provider, tools, objectMapper, "test-provider", "test-model", timeout);
  }

  private static ChatRequest request() {
    return new ChatRequest("safe system prompt", "question", List.of(), List.of());
  }

  private static AgentTool demoTool() {
    return new AgentTool() {
      @Override
      public ToolSchema schema() {
        return new ToolSchema(
            "demo_tool",
            "Returns deterministic test data.",
            true,
            Set.of(ActorRole.OPS_VIEWER),
            Map.of("paymentId", new ToolSchema.ParamSpec("uuid", "Payment identifier")),
            List.of("paymentId"),
            List.of("INVALID_ARGUMENTS"));
      }

      @Override
      public Map<String, Object> execute(
          ActorPrincipal actor, Map<String, Object> arguments) {
        return Map.of("ok", true);
      }
    };
  }

  private static final class CapturingModel implements org.springframework.ai.chat.model.ChatModel {
    private final org.springframework.ai.chat.model.ChatResponse response;
    private Prompt prompt;

    private CapturingModel(org.springframework.ai.chat.model.ChatResponse response) {
      this.response = response;
    }

    @Override
    public org.springframework.ai.chat.model.ChatResponse call(Prompt prompt) {
      this.prompt = prompt;
      return response;
    }
  }

  private static boolean waitFor(AtomicBoolean condition, Duration timeout)
      throws InterruptedException {
    long deadline = System.nanoTime() + timeout.toNanos();
    while (System.nanoTime() < deadline) {
      if (condition.get()) {
        return true;
      }
      Thread.sleep(5);
    }
    return condition.get();
  }
}
