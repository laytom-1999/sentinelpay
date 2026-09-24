package io.sentinelpay.app.observability;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;

/** The troubleshooting dashboard scrape target must expose every SentinelPay gauge. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OperationalMetricsEndpointTest {
  @Autowired private TestRestTemplate restTemplate;

  @Test
  void prometheusEndpointExposesTheOperationalGauges() {
    String body = restTemplate.getForObject("/actuator/prometheus", String.class);
    String sample = body == null ? "null" : body.substring(0, Math.min(body.length(), 800));

    assertTrue(body.contains("sentinelpay_payments_by_status"), sample);
    assertTrue(body.contains("status=\"CREATED\""), sample);
    assertTrue(body.contains("sentinelpay_outbox_backlog"), sample);
    assertTrue(body.contains("sentinelpay_reconciliation_cases_open"), sample);
    assertTrue(body.contains("sentinelpay_processed_events"), sample);
    assertTrue(body.contains("outcome=\"OUT_OF_ORDER_REJECTED\""), sample);
    assertTrue(body.contains("sentinelpay_indexer_lag_blocks"), sample);
  }

  @Test
  void healthEndpointStaysOpenForComposeHealthchecks() {
    String body = restTemplate.getForObject("/actuator/health", String.class);

    assertTrue(body.contains("UP"));
  }
}
