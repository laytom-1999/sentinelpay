package io.sentinelpay.app.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.observation.ObservationRegistry;
import io.sentinelpay.agent.answer.StructuredAnswerParser;
import io.sentinelpay.agent.action.InMemorySafeActionStore;
import io.sentinelpay.agent.action.SafeActionStore;
import io.sentinelpay.agent.approval.ApprovalRequestStore;
import io.sentinelpay.agent.approval.ApprovalService;
import io.sentinelpay.agent.approval.InMemoryApprovalRequestStore;
import io.sentinelpay.agent.audit.AgentAuditStore;
import io.sentinelpay.agent.audit.InMemoryAgentAuditStore;
import io.sentinelpay.agent.copilot.ChatModel;
import io.sentinelpay.agent.copilot.CopilotService;
import io.sentinelpay.agent.copilot.MockChatModel;
import io.sentinelpay.agent.knowledge.DocumentChunker;
import io.sentinelpay.agent.knowledge.HashingEmbeddingModel;
import io.sentinelpay.agent.knowledge.InMemoryVectorStore;
import io.sentinelpay.agent.knowledge.KnowledgeBase;
import io.sentinelpay.agent.knowledge.KnowledgeDocumentLoader;
import io.sentinelpay.agent.knowledge.EmbeddingModel;
import io.sentinelpay.agent.knowledge.VectorStore;
import io.sentinelpay.agent.tool.AgentToolRegistry;
import io.sentinelpay.agent.tool.impl.CreateApprovalRequestTool;
import io.sentinelpay.agent.tool.impl.DecodeCalldataTool;
import io.sentinelpay.agent.tool.impl.GetPaymentStatusTool;
import io.sentinelpay.agent.tool.impl.GetReconciliationCaseTool;
import io.sentinelpay.agent.tool.impl.GetTransactionTimelineTool;
import io.sentinelpay.agent.tool.impl.SearchRunbookTool;
import io.sentinelpay.domain.access.AuthorizationService;
import io.sentinelpay.payment.PaymentIntentRepository;
import io.sentinelpay.reconciliation.ReconciliationCaseStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Wires the read-only operations copilot with the deterministic mock model. The model adapter port
 * keeps a real Spring AI or vendor integration a drop-in replacement.
 */
@Configuration
class CopilotConfiguration {
  private static final Logger LOGGER = LoggerFactory.getLogger(CopilotConfiguration.class);
  private static final List<Path> KNOWLEDGE_BASE_CANDIDATES =
      List.of(
          Path.of("docs", "knowledge-base"),
          Path.of("..", "docs", "knowledge-base"),
          Path.of("..", "..", "docs", "knowledge-base"));

  @Bean
  KnowledgeBase agentKnowledgeBase(VectorStore agentVectorStore, EmbeddingModel agentEmbeddingModel) {
    KnowledgeBase knowledgeBase =
        new KnowledgeBase(agentVectorStore, agentEmbeddingModel, new DocumentChunker(1200));
    KnowledgeDocumentLoader loader = new KnowledgeDocumentLoader();
    for (Path candidate : KNOWLEDGE_BASE_CANDIDATES) {
      if (!Files.isDirectory(candidate)) {
        continue;
      }
      try (Stream<Path> files = Files.list(candidate)) {
        files
            .filter(file -> file.getFileName().toString().endsWith(".md"))
            .sorted()
            .forEach(file -> ingest(knowledgeBase, loader, file));
      } catch (IOException exception) {
        throw new IllegalStateException("Unable to read the knowledge base directory " + candidate, exception);
      }
      LOGGER.info("Loaded {} knowledge chunks from {}", knowledgeBase.indexedChunks(), candidate);
      return knowledgeBase;
    }
    LOGGER.warn("No knowledge base directory found; runbook retrieval will return no evidence");
    return knowledgeBase;
  }

  private static void ingest(KnowledgeBase knowledgeBase, KnowledgeDocumentLoader loader, Path file) {
    try {
      String id = file.getFileName().toString().replaceAll("\\.md$", "");
      knowledgeBase.ingest(loader.parse(id, Files.readString(file)));
    } catch (IOException exception) {
      throw new IllegalStateException("Unable to read knowledge document " + file, exception);
    }
  }

  @Bean(destroyMethod = "close")
  AgentToolRegistry agentToolRegistry(
      PaymentIntentRepository payments,
      AuthorizationService authorization,
      ReconciliationCaseStore reconciliationCases,
      KnowledgeBase agentKnowledgeBase,
      ApprovalService approvalService) {
    AgentToolRegistry registry = new AgentToolRegistry(Duration.ofSeconds(5));
    registry.register(new GetPaymentStatusTool(payments, authorization));
    registry.register(new GetTransactionTimelineTool(payments, authorization));
    registry.register(new GetReconciliationCaseTool(reconciliationCases, authorization));
    registry.register(new DecodeCalldataTool());
    registry.register(new SearchRunbookTool(agentKnowledgeBase));
    registry.registerControlledSideEffect(new CreateApprovalRequestTool(approvalService));
    return registry;
  }

  @Bean
  @Profile("!postgres")
  VectorStore agentVectorStore() {
    return new InMemoryVectorStore();
  }

  @Bean
  @Profile("!real-provider")
  EmbeddingModel agentEmbeddingModel() {
    return new HashingEmbeddingModel(256);
  }

  @Bean
  @Profile("!real-provider")
  ChatModel agentChatModel(ObjectMapper objectMapper) {
    return new MockChatModel(objectMapper);
  }

  @Bean
  @Profile("!postgres")
  AgentAuditStore agentAuditStore() {
    return new InMemoryAgentAuditStore();
  }

  @Bean
  @Profile("!postgres")
  ApprovalRequestStore approvalRequestStore() {
    return new InMemoryApprovalRequestStore();
  }

  @Bean
  @Profile("!postgres")
  SafeActionStore safeActionStore() {
    return new InMemorySafeActionStore();
  }

  @Bean
  ApprovalService approvalService(
      ApprovalRequestStore approvalRequestStore,
      PaymentIntentRepository payments,
      ReconciliationCaseStore reconciliationCases,
      AuthorizationService authorization,
      Clock paymentClock,
      @Value("${sentinelpay.approvals.ttl:15m}") Duration approvalTtl) {
    return new ApprovalService(
        approvalRequestStore, payments, reconciliationCases, authorization, paymentClock, approvalTtl);
  }

  @Bean
  CopilotService copilotService(
      AgentToolRegistry agentToolRegistry,
      ChatModel agentChatModel,
      ObjectMapper objectMapper,
      KnowledgeBase agentKnowledgeBase,
      AgentAuditStore agentAuditStore,
      AuthorizationService authorization,
      ObservationRegistry observationRegistry,
      Clock paymentClock) {
    return new CopilotService(
        agentToolRegistry,
        agentChatModel,
        new StructuredAnswerParser(objectMapper),
        agentKnowledgeBase,
        agentAuditStore,
        authorization,
        observationRegistry,
        paymentClock);
  }
}
