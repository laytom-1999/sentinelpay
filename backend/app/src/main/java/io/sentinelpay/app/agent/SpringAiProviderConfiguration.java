package io.sentinelpay.app.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.agent.copilot.ChatModel;
import io.sentinelpay.agent.copilot.SpringAiChatModelAdapter;
import io.sentinelpay.agent.knowledge.EmbeddingModel;
import io.sentinelpay.agent.knowledge.SpringAiEmbeddingModelAdapter;
import io.sentinelpay.agent.tool.AgentToolRegistry;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Explicit real-provider profile. No provider bean or credential is required in default CI. */
@Configuration
@Profile("real-provider")
class SpringAiProviderConfiguration {
  @Bean(destroyMethod = "close")
  ChatModel agentChatModel(
      org.springframework.ai.chat.model.ChatModel springAiChatModel,
      AgentToolRegistry tools,
      ObjectMapper objectMapper,
      @Value("${sentinelpay.agent.provider.name:openai-compatible}") String providerName,
      @Value("${sentinelpay.agent.provider.model}") String modelName,
      @Value("${sentinelpay.agent.provider.timeout:20s}") Duration timeout) {
    return new SpringAiChatModelAdapter(
        springAiChatModel, tools, objectMapper, providerName, modelName, timeout);
  }

  @Bean
  EmbeddingModel agentEmbeddingModel(
      org.springframework.ai.embedding.EmbeddingModel springAiEmbeddingModel) {
    return new SpringAiEmbeddingModelAdapter(springAiEmbeddingModel, 256);
  }
}
