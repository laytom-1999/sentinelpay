package io.sentinelpay.chain.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.sentinelpay.chain.config.ChainConfiguration;
import io.sentinelpay.chain.config.ChainProfile;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.io.IOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.web3j.crypto.Credentials;

/** Focused transport-contract tests for the deliberately bounded two-provider policy. */
class Web3jChainGatewayFailoverTest {
  private static final ChainId CHAIN_ID = new ChainId(31_337);
  private static final String PRIVATE_KEY = "1".repeat(64);
  private static final EvmAddress SIGNER =
      EvmAddress.parse(Credentials.create(PRIVATE_KEY).getAddress());
  private static final EvmAddress TARGET =
      EvmAddress.parse("0x2222222222222222222222222222222222222222");
  private static final TransactionHash LOCAL_HASH =
      new TransactionHash("0x" + "ab".repeat(32));
  private static final String RAW_TRANSACTION = "0xdeadbeef";
  private static final Duration RPC_TIMEOUT = Duration.ofSeconds(2);
  // Only the deliberately delayed stubs need a read timeout below their 250 ms delay.
  private static final Duration SHORT_READ_TIMEOUT = Duration.ofMillis(50);

  @Test
  void readTransportFailureFallsBackToSecondary() throws Exception {
    try (RpcStub primary = RpcStub.timeout();
        RpcStub secondary = RpcStub.result("0x2a")) {
      Web3jChainGateway gateway = gateway(primary.uri(), secondary.uri(), SHORT_READ_TIMEOUT);

      assertEquals(BigInteger.valueOf(42), gateway.latestBlockNumber(CHAIN_ID));
      assertEquals(1, primary.requests().size());
      assertEquals(1, secondary.requests().size());
      assertTrue(primary.requests().getFirst().contains("eth_blockNumber"));
      assertTrue(secondary.requests().getFirst().contains("eth_blockNumber"));
    }
  }

  @Test
  void writeTransportFailureSubmitsTheExactSameRawBytesToSecondary() throws Exception {
    try (RpcStub primary = RpcStub.timeout();
        RpcStub secondary = RpcStub.result(LOCAL_HASH.value())) {
      Web3jChainGateway gateway = gateway(primary.uri(), secondary.uri(), SHORT_READ_TIMEOUT);

      BroadcastResult result = gateway.broadcast(signedTransaction());

      assertEquals(LOCAL_HASH, result.transactionHash());
      assertEquals(RAW_TRANSACTION, rawTransaction(primary.requests().getFirst()));
      assertEquals(RAW_TRANSACTION, rawTransaction(secondary.requests().getFirst()));
    }
  }

  @Test
  void explicitNodeRejectionDoesNotTryTheSecondaryProvider() throws Exception {
    try (RpcStub primary = RpcStub.error(-32_000, "insufficient funds");
        RpcStub secondary = RpcStub.result(LOCAL_HASH.value())) {
      Web3jChainGateway gateway = gateway(primary.uri(), secondary.uri());

      ChainGatewayException failure =
          assertThrows(ChainGatewayException.class, () -> gateway.broadcast(signedTransaction()));

      assertEquals("RPC_REJECTED", failure.code());
      assertEquals(1, primary.requests().size());
      assertTrue(secondary.requests().isEmpty());
    }
  }

  @Test
  void twoTransportFailuresRemainUnknownAndPreserveTheLocalHash() throws Exception {
    SignedTransaction signed = signedTransaction();
    try (RpcStub primary = RpcStub.timeout(); RpcStub secondary = RpcStub.timeout()) {
      Web3jChainGateway gateway = gateway(primary.uri(), secondary.uri(), SHORT_READ_TIMEOUT);

      ChainGatewayException failure =
          assertThrows(ChainGatewayException.class, () -> gateway.broadcast(signed));

      assertEquals("BROADCAST_UNKNOWN", failure.code());
      assertTrue(failure.broadcastUnknown());
      assertEquals(LOCAL_HASH, signed.transactionHash());
      assertEquals(RAW_TRANSACTION, rawTransaction(primary.requests().getFirst()));
      assertEquals(RAW_TRANSACTION, rawTransaction(secondary.requests().getFirst()));
    }
  }

  @Test
  void simulationRecordsThePinnedBlockAndExactCallResult() throws Exception {
    try (SimulationRpcStub primary = SimulationRpcStub.success("0x2a", "0x01");
        RpcStub secondary = RpcStub.result("0x0")) {
      Web3jChainGateway gateway = gateway(primary.uri(), secondary.uri());
      PreparedTransaction prepared = signedTransaction().prepared();

      ChainSimulationEvidence evidence = gateway.simulate(prepared);

      assertEquals(BigInteger.valueOf(42), evidence.blockNumber());
      assertEquals("0x01", evidence.returnData());
      assertEquals(2, primary.requests().size());
      assertTrue(primary.requests().get(0).contains("eth_blockNumber"));
      assertTrue(primary.requests().get(1).contains("eth_call"));
      assertTrue(primary.requests().get(1).contains(prepared.targetAddress().canonical()));
      assertTrue(primary.requests().get(1).contains(prepared.calldata()));
    }
  }

  @Test
  void simulationRevertIsAClosedFailureAndDoesNotTryAnotherProvider() throws Exception {
    try (SimulationRpcStub primary = SimulationRpcStub.reverted("0x2a");
        RpcStub secondary = RpcStub.result("0x01")) {
      Web3jChainGateway gateway = gateway(primary.uri(), secondary.uri());

      ChainGatewayException failure =
          assertThrows(
              ChainGatewayException.class,
              () -> gateway.simulate(signedTransaction().prepared()));

      assertEquals("SIMULATION_REVERTED", failure.code());
      assertEquals(2, primary.requests().size());
      assertTrue(secondary.requests().isEmpty());
    }
  }

  private static Web3jChainGateway gateway(URI primary, URI secondary) {
    return gateway(primary, secondary, RPC_TIMEOUT);
  }

  private static Web3jChainGateway gateway(URI primary, URI secondary, Duration readTimeout) {
    ChainConfiguration configuration =
        new ChainConfiguration(
            ChainProfile.LOCAL,
            primary,
            secondary,
            CHAIN_ID,
            1,
            TARGET,
            EvmAddress.parse("0x3333333333333333333333333333333333333333"),
            true);
    return new Web3jChainGateway(
        configuration,
        PRIVATE_KEY,
        RPC_TIMEOUT,
        readTimeout,
        Clock.fixed(Instant.parse("2026-08-11T00:00:00Z"), ZoneOffset.UTC));
  }

  private static SignedTransaction signedTransaction() {
    TransactionCall call =
        new TransactionCall(CHAIN_ID, SIGNER, TARGET, BigInteger.ZERO, "0x");
    PreparedTransaction prepared =
        PreparedTransaction.create(
            call,
            BigInteger.ZERO,
            BigInteger.valueOf(21_000),
            BigInteger.ONE,
            BigInteger.TWO);
    return new SignedTransaction(prepared, RAW_TRANSACTION, LOCAL_HASH);
  }

  private static String rawTransaction(String request) {
    Matcher matcher = Pattern.compile("\\\"params\\\"\\s*:\\s*\\[\\\"([^\\\"]+)\\\"").matcher(request);
    assertTrue(matcher.find(), "eth_sendRawTransaction params were not present");
    return matcher.group(1);
  }

  private record RpcReply(Duration delay, String result, Integer errorCode, String errorMessage) {
    private static RpcReply timeout() {
      return new RpcReply(Duration.ofMillis(250), null, null, null);
    }

    private static RpcReply result(String result) {
      return new RpcReply(Duration.ZERO, result, null, null);
    }

    private static RpcReply error(int errorCode, String errorMessage) {
      return new RpcReply(Duration.ZERO, null, errorCode, errorMessage);
    }
  }

  private static final class RpcStub implements AutoCloseable {
    private static final Pattern ID = Pattern.compile("\\\"id\\\"\\s*:\\s*(\\d+)");
    private final HttpServer server;
    private final RpcReply reply;
    private final List<String> requests = new CopyOnWriteArrayList<>();

    private RpcStub(RpcReply reply) throws IOException {
      this.reply = reply;
      this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      this.server.createContext("/", this::handle);
      this.server.start();
    }

    private static RpcStub timeout() throws IOException {
      return new RpcStub(RpcReply.timeout());
    }

    private static RpcStub result(String result) throws IOException {
      return new RpcStub(RpcReply.result(result));
    }

    private static RpcStub error(int code, String message) throws IOException {
      return new RpcStub(RpcReply.error(code, message));
    }

    private URI uri() {
      return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    private List<String> requests() {
      return List.copyOf(requests);
    }

    private void handle(HttpExchange exchange) throws IOException {
      String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      requests.add(request);
      if (!reply.delay().isZero()) {
        try {
          Thread.sleep(reply.delay());
        } catch (InterruptedException exception) {
          Thread.currentThread().interrupt();
        } finally {
          exchange.close();
        }
        return;
      }
      String id = requestId(request);
      String payload =
          reply.errorCode() == null
              ? "{\"jsonrpc\":\"2.0\",\"id\":"
                  + id
                  + ",\"result\":\""
                  + reply.result()
                  + "\"}"
              : "{\"jsonrpc\":\"2.0\",\"id\":"
                  + id
                  + ",\"error\":{\"code\":"
                  + reply.errorCode()
                  + ",\"message\":\""
                  + reply.errorMessage()
                  + "\"}}";
      byte[] body = payload.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, body.length);
      exchange.getResponseBody().write(body);
      exchange.close();
    }

    private static String requestId(String request) {
      Matcher matcher = ID.matcher(request);
      if (!matcher.find()) {
        throw new IllegalArgumentException("JSON-RPC request did not contain a numeric id");
      }
      return matcher.group(1);
    }

    @Override
    public void close() {
      server.stop(0);
    }
  }

  private static final class SimulationRpcStub implements AutoCloseable {
    private static final Pattern ID = Pattern.compile("\\\"id\\\"\\s*:\\s*(\\d+)");
    private final HttpServer server;
    private final String blockNumber;
    private final String callResult;
    private final boolean reverted;
    private final List<String> requests = new CopyOnWriteArrayList<>();

    private SimulationRpcStub(String blockNumber, String callResult, boolean reverted)
        throws IOException {
      this.blockNumber = blockNumber;
      this.callResult = callResult;
      this.reverted = reverted;
      this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      this.server.createContext("/", this::handle);
      this.server.start();
    }

    private static SimulationRpcStub success(String blockNumber, String callResult)
        throws IOException {
      return new SimulationRpcStub(blockNumber, callResult, false);
    }

    private static SimulationRpcStub reverted(String blockNumber) throws IOException {
      return new SimulationRpcStub(blockNumber, null, true);
    }

    private URI uri() {
      return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    private List<String> requests() {
      return List.copyOf(requests);
    }

    private void handle(HttpExchange exchange) throws IOException {
      String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      requests.add(request);
      Matcher matcher = ID.matcher(request);
      if (!matcher.find()) {
        throw new IllegalArgumentException("JSON-RPC request did not contain a numeric id");
      }
      String result = request.contains("eth_blockNumber") ? blockNumber : callResult;
      String payload =
          reverted && request.contains("eth_call")
              ? "{\"jsonrpc\":\"2.0\",\"id\":"
                  + matcher.group(1)
                  + ",\"error\":{\"code\":3,\"message\":\"execution reverted\"}}"
              : "{\"jsonrpc\":\"2.0\",\"id\":"
                  + matcher.group(1)
                  + ",\"result\":\""
                  + result
                  + "\"}";
      byte[] body = payload.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, body.length);
      exchange.getResponseBody().write(body);
      exchange.close();
    }

    @Override
    public void close() {
      server.stop(0);
    }
  }
}
