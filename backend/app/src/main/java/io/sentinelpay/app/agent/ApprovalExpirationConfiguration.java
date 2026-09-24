package io.sentinelpay.app.agent;

import io.sentinelpay.agent.approval.ApprovalService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
class ApprovalExpirationConfiguration {
  @Bean
  ApprovalExpirationWorker approvalExpirationWorker(
      ApprovalService approvals,
      @Value("${sentinelpay.approvals.expiry-batch-size:100}") int batchSize) {
    return new ApprovalExpirationWorker(approvals, batchSize);
  }
}

final class ApprovalExpirationWorker {
  private static final Logger LOG = LoggerFactory.getLogger(ApprovalExpirationWorker.class);

  private final ApprovalService approvals;
  private final int batchSize;

  ApprovalExpirationWorker(ApprovalService approvals, int batchSize) {
    if (batchSize <= 0) {
      throw new IllegalArgumentException("Approval expiry batch size must be positive");
    }
    this.approvals = approvals;
    this.batchSize = batchSize;
  }

  @Scheduled(
      initialDelayString = "${sentinelpay.approvals.expiry-scan-initial-delay-ms:60000}",
      fixedDelayString = "${sentinelpay.approvals.expiry-scan-delay-ms:60000}")
  void expireDueApprovals() {
    int expired = approvals.expirePending(batchSize);
    if (expired > 0) {
      LOG.info("Expired approval requests count={}", expired);
    }
  }
}
