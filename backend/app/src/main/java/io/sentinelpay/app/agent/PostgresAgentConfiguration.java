package io.sentinelpay.app.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.agent.approval.ApprovalRequestStore;
import io.sentinelpay.agent.approval.JdbcApprovalRequestStore;
import io.sentinelpay.agent.action.JdbcSafeActionStore;
import io.sentinelpay.agent.action.SafeActionStore;
import io.sentinelpay.agent.audit.AgentAuditStore;
import io.sentinelpay.agent.audit.JdbcAgentAuditStore;
import io.sentinelpay.agent.knowledge.JdbcPgVectorStore;
import io.sentinelpay.agent.knowledge.VectorStore;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** PostgreSQL-backed agent state. It reuses the payment profile's migrated data source. */
@Configuration
@Profile("postgres")
class PostgresAgentConfiguration {
  @Bean
  VectorStore agentVectorStore(DataSource paymentDataSource, Flyway paymentFlyway) {
    return new JdbcPgVectorStore(paymentDataSource, 256);
  }

  @Bean
  AgentAuditStore agentAuditStore(
      DataSource paymentDataSource, Flyway paymentFlyway, ObjectMapper objectMapper) {
    return new JdbcAgentAuditStore(paymentDataSource, objectMapper);
  }

  @Bean
  ApprovalRequestStore approvalRequestStore(DataSource paymentDataSource, Flyway paymentFlyway) {
    return new JdbcApprovalRequestStore(paymentDataSource);
  }

  @Bean
  SafeActionStore safeActionStore(
      DataSource paymentDataSource, Flyway paymentFlyway, ObjectMapper objectMapper) {
    return new JdbcSafeActionStore(paymentDataSource, objectMapper);
  }
}
