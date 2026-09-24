package io.sentinelpay.app.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import io.sentinelpay.agent.audit.AgentAuditStore;
import io.sentinelpay.mcp.McpProtocol;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.test.web.client.TestRestTemplate;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "sentinelpay.mcp.enabled=true",
      "sentinelpay.receipt-tracking.enabled=false",
      "sentinelpay.withdrawals.tracking-enabled=false",
      "sentinelpay.indexer.enabled=false",
      "sentinel.chain.outgoing-transactions-enabled=false",
      "sentinel.chain.rpc-url=http://127.0.0.1:8545",
      "sentinel.chain.chain-id=31337",
      "sentinel.chain.finality-confirmations=1",
      "sentinel.chain.payment-router-address=0x1111111111111111111111111111111111111111",
      "sentinel.chain.mock-usdc-address=0x2222222222222222222222222222222222222222"
    })
@ActiveProfiles("local")
class ReadOnlyMcpEndpointTest {
  private static final String TOKEN = "sentinelpay-local-merchant-token-v1";

  @LocalServerPort private int port;
  @Autowired private TestRestTemplate rest;
  @Autowired private AgentAuditStore audits;

  @Test
  void officialClientNegotiatesListsAndCallsTheSamePaymentFactsAsRest() {
    JsonNode restPayment = createPayment();

    try (McpSyncClient client = client(TOKEN)) {
      McpSchema.InitializeResult initialized = client.initialize();
      assertEquals(McpProtocol.SPECIFICATION_REVISION, initialized.protocolVersion());
      assertEquals("sentinelpay-readonly", initialized.serverInfo().name());

      List<McpSchema.Tool> tools = client.listTools().tools();
      assertEquals(
          List.of(
              "get_payment_status",
              "get_reconciliation_case",
              "get_transaction_timeline",
              "search_runbook"),
          tools.stream().map(McpSchema.Tool::name).toList());
      assertTrue(tools.stream().allMatch(tool -> Boolean.TRUE.equals(tool.annotations().readOnlyHint())));
      assertTrue(tools.stream().allMatch(tool -> Boolean.FALSE.equals(tool.annotations().destructiveHint())));
      assertFalse(tools.stream().anyMatch(tool -> tool.name().contains("approval")));

      McpSchema.CallToolResult result =
          client.callTool(
              McpSchema.CallToolRequest.builder("get_payment_status")
                  .arguments(Map.of("paymentId", restPayment.path("id").asText()))
                  .build());

      assertEquals(false, result.isError());
      Map<?, ?> mcpPayment = (Map<?, ?>) result.structuredContent();
      assertEquals(restPayment.path("id").asText(), mcpPayment.get("paymentId"));
      assertEquals(restPayment.path("merchantId").asText(), mcpPayment.get("merchantId"));
      assertEquals(restPayment.path("status").asText(), mcpPayment.get("status"));
      assertTrue(
          audits.entries().stream()
              .anyMatch(
                  entry ->
                      entry.providerName().equals("mcp")
                          && entry.toolCalls().equals(List.of("get_payment_status"))));
    }
  }

  @Test
  void transportRejectsMissingIdentityAndUntrustedOriginsBeforeProtocolHandling() throws Exception {
    HttpClient http = HttpClient.newHttpClient();
    String initialize =
        """
        {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"raw-test","version":"1"}}}
        """;
    HttpRequest missingIdentity =
        HttpRequest.newBuilder(URI.create(baseUrl() + McpProtocol.ENDPOINT))
            .header("Accept", "application/json, text/event-stream")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(initialize))
            .build();
    HttpRequest untrustedOrigin =
        HttpRequest.newBuilder(URI.create(baseUrl() + McpProtocol.ENDPOINT))
            .header("Authorization", "Bearer " + TOKEN)
            .header("Origin", "https://attacker.example")
            .header("Accept", "application/json, text/event-stream")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(initialize))
            .build();

    assertEquals(401, http.send(missingIdentity, HttpResponse.BodyHandlers.ofString()).statusCode());
    assertEquals(403, http.send(untrustedOrigin, HttpResponse.BodyHandlers.ofString()).statusCode());
  }

  @Test
  void malformedAndOverLimitArgumentsReturnToolErrorsWithoutExpandingCapabilities() {
    JsonNode payment = createPayment();
    try (McpSyncClient client = client(TOKEN)) {
      client.initialize();
      McpSchema.CallToolResult malformed =
          client.callTool(
              McpSchema.CallToolRequest.builder("get_payment_status")
                  .arguments(Map.of("paymentId", "not-a-uuid", "extra", "value"))
                  .build());
      McpSchema.CallToolResult overLimit =
          client.callTool(
              McpSchema.CallToolRequest.builder("get_transaction_timeline")
                  .arguments(Map.of("paymentId", payment.path("id").asText(), "limit", 51))
                  .build());

      assertEquals(true, malformed.isError());
      assertEquals(true, overLimit.isError());
      assertEquals(4, client.listTools().tools().size());
    }
  }

  private JsonNode createPayment() {
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(TOKEN);
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.set("Idempotency-Key", "mcp-endpoint-test-" + UUID.randomUUID());
    String request =
        """
        {
          "chainId": 31337,
          "tokenAddress": "0x1111111111111111111111111111111111111111",
          "tokenDecimals": 6,
          "amountAtomic": "12500000",
          "recipient": "0x2222222222222222222222222222222222222222"
        }
        """;
    ResponseEntity<JsonNode> response =
        rest.exchange(
            "/api/v1/payments",
            HttpMethod.POST,
            new HttpEntity<>(request, headers),
            JsonNode.class);
    assertEquals(HttpStatus.CREATED, response.getStatusCode());
    assertNotNull(response.getBody());
    return response.getBody();
  }

  private McpSyncClient client(String token) {
    HttpClientStreamableHttpTransport transport =
        HttpClientStreamableHttpTransport.builder(baseUrl())
            .endpoint(McpProtocol.ENDPOINT)
            .supportedProtocolVersions(List.of(McpProtocol.SPECIFICATION_REVISION))
            .httpRequestCustomizer(
                (builder, method, endpoint, body, context) ->
                    builder.header("Authorization", "Bearer " + token))
            .connectTimeout(Duration.ofSeconds(3))
            .build();
    return McpClient.sync(transport)
        .clientInfo(McpSchema.Implementation.builder("sentinelpay-contract-test", "1.0.0").build())
        .initializationTimeout(Duration.ofSeconds(5))
        .requestTimeout(Duration.ofSeconds(5))
        .build();
  }

  private String baseUrl() {
    return "http://127.0.0.1:" + port;
  }
}
