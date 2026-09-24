package io.sentinelpay.chain.gateway;

import io.sentinelpay.chain.config.ChainConfiguration;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.io.IOException;
import java.math.BigInteger;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.logging.Logger;
import okhttp3.OkHttpClient;
import org.web3j.crypto.Credentials;
import org.web3j.crypto.Hash;
import org.web3j.crypto.RawTransaction;
import org.web3j.crypto.TransactionEncoder;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.core.DefaultBlockParameterName;
import org.web3j.protocol.core.DefaultBlockParameter;
import org.web3j.protocol.core.methods.response.EthBaseFee;
import org.web3j.protocol.core.methods.response.EthBlockNumber;
import org.web3j.protocol.core.methods.response.EthCall;
import org.web3j.protocol.core.methods.response.EthEstimateGas;
import org.web3j.protocol.core.methods.response.EthGasPrice;
import org.web3j.protocol.core.methods.response.EthGetTransactionCount;
import org.web3j.protocol.core.methods.response.EthMaxPriorityFeePerGas;
import org.web3j.protocol.core.methods.response.EthSendTransaction;
import org.web3j.protocol.core.methods.response.EthTransaction;
import org.web3j.protocol.core.methods.response.TransactionReceipt;
import org.web3j.protocol.http.HttpService;
import org.web3j.utils.Numeric;

/**
 * Controlled local/testnet gateway. Reads fail over across at most two configured providers. Writes
 * may submit only the exact same signed bytes to the secondary provider after a transport failure.
 */
public final class Web3jChainGateway implements ChainGateway {
  private static final Logger LOGGER = Logger.getLogger(Web3jChainGateway.class.getName());
  private static final BigInteger FALLBACK_GAS_LIMIT = BigInteger.valueOf(500_000);
  private static final BigInteger FALLBACK_PRIORITY_FEE = BigInteger.TEN.pow(9);

  private final ChainConfiguration configuration;
  private final List<RpcClient> rpcClients;
  private final Credentials credentials;
  private final Clock clock;

  public Web3jChainGateway(
      ChainConfiguration configuration,
      String signerPrivateKey,
      Duration httpConnectTimeout,
      Duration httpReadTimeout,
      Clock clock) {
    this.configuration = Objects.requireNonNull(configuration, "Chain configuration must not be null");
    Objects.requireNonNull(signerPrivateKey, "Signer private key must not be null");
    Objects.requireNonNull(httpConnectTimeout, "HTTP connect timeout must not be null");
    Objects.requireNonNull(httpReadTimeout, "HTTP read timeout must not be null");
    this.clock = Objects.requireNonNull(clock, "Clock must not be null");
    this.credentials = Credentials.create(Numeric.cleanHexPrefix(signerPrivateKey.trim()));
    this.rpcClients = buildClients(configuration, httpConnectTimeout, httpReadTimeout);
  }

  /** Compatibility constructor; approval waiting now belongs to the payment orchestrator. */
  public Web3jChainGateway(
      ChainConfiguration configuration,
      String signerPrivateKey,
      Duration httpConnectTimeout,
      Duration httpReadTimeout,
      Duration ignoredApprovalReceiptTimeout,
      Clock clock) {
    this(configuration, signerPrivateKey, httpConnectTimeout, httpReadTimeout, clock);
    Objects.requireNonNull(
        ignoredApprovalReceiptTimeout, "Approval receipt timeout must not be null");
  }

  @Override
  public boolean submissionEnabled() {
    return configuration.outgoingTransactionsEnabled();
  }

  @Override
  public BigInteger pendingNonce(ChainId chainId, EvmAddress signerAddress) {
    requireCallScope(chainId, signerAddress);
    return read(
        "eth_getTransactionCount",
        web3j -> {
          EthGetTransactionCount response =
              web3j
                  .ethGetTransactionCount(
                      credentials.getAddress(), DefaultBlockParameterName.PENDING)
                  .send();
          requireNoError(response.hasError(), errorMessage(response.getError()));
          return response.getTransactionCount();
        });
  }

  @Override
  public PreparedTransaction prepare(
      TransactionCall call, BigInteger nonce, TransactionFeePolicy feePolicy) {
    requireEnabled();
    Objects.requireNonNull(call, "Transaction call must not be null");
    Objects.requireNonNull(nonce, "Nonce must not be null");
    Objects.requireNonNull(feePolicy, "Fee policy must not be null");
    requireCallScope(call.chainId(), call.signerAddress());

    BigInteger gasLimit = estimateGas(call);
    if (gasLimit.compareTo(feePolicy.maxGasLimit()) > 0) {
      throw new ChainGatewayException(
          "GAS_LIMIT_CAP_EXCEEDED", "Estimated gas exceeds the configured transaction cap");
    }

    BigInteger gasPrice = gasPrice();
    BigInteger priorityFee = optionalPriorityFee().orElse(FALLBACK_PRIORITY_FEE);
    priorityFee = priorityFee.max(feePolicy.minPriorityFeePerGas());
    if (priorityFee.compareTo(feePolicy.maxPriorityFeePerGas()) > 0) {
      throw new ChainGatewayException(
          "FEE_CAP_EXCEEDED", "Priority fee exceeds the configured transaction cap");
    }
    BigInteger baseFee = optionalBaseFee().orElse(gasPrice);
    BigInteger maxFee = baseFee.multiply(BigInteger.TWO).add(priorityFee);
    maxFee = maxFee.max(feePolicy.minFeePerGas());
    if (maxFee.compareTo(feePolicy.maxFeePerGas()) > 0) {
      throw new ChainGatewayException(
          "FEE_CAP_EXCEEDED", "Max fee exceeds the configured transaction cap");
    }
    return PreparedTransaction.create(call, nonce, gasLimit, priorityFee, maxFee);
  }

  @Override
  public ChainSimulationEvidence simulate(PreparedTransaction transaction) {
    requireEnabled();
    Objects.requireNonNull(transaction, "Prepared transaction must not be null");
    requireCallScope(transaction.chainId(), transaction.signerAddress());
    List<String> transportFailures = new ArrayList<>();
    for (RpcClient client : rpcClients) {
      try {
        EthBlockNumber blockResponse = client.web3j().ethBlockNumber().send();
        requireNoError(blockResponse.hasError(), errorMessage(blockResponse.getError()));
        BigInteger blockNumber = blockResponse.getBlockNumber();
        org.web3j.protocol.core.methods.request.Transaction call =
            new org.web3j.protocol.core.methods.request.Transaction(
                transaction.signerAddress().canonical(),
                transaction.nonce(),
                null,
                transaction.gasLimit(),
                transaction.targetAddress().canonical(),
                transaction.valueWei(),
                transaction.calldata(),
                transaction.chainId().value(),
                transaction.maxPriorityFeePerGas(),
                transaction.maxFeePerGas());
        EthCall response =
            client.web3j().ethCall(call, DefaultBlockParameter.valueOf(blockNumber)).send();
        if (response.hasError() || response.isReverted()) {
          String reason =
              response.hasError()
                  ? errorMessage(response.getError())
                  : Objects.toString(response.getRevertReason(), "execution reverted");
          throw new ChainGatewayException(
              "SIMULATION_REVERTED", "Prepared transaction simulation failed: " + reason);
        }
        String value = response.getValue() == null ? "0x" : response.getValue();
        log("eth_call", client.host(), "success block=" + blockNumber);
        return new ChainSimulationEvidence(blockNumber, value, client.host(), clock.instant());
      } catch (ChainGatewayException semanticFailure) {
        if ("SIMULATION_REVERTED".equals(semanticFailure.code())) {
          throw semanticFailure;
        }
        transportFailures.add(client.host() + ":" + rootMessage(semanticFailure));
      } catch (IOException transportFailure) {
        transportFailures.add(client.host() + ":" + rootMessage(transportFailure));
      }
    }
    throw unavailable("eth_call", transportFailures);
  }

  @Override
  public SignedTransaction sign(PreparedTransaction transaction) {
    requireEnabled();
    Objects.requireNonNull(transaction, "Prepared transaction must not be null");
    requireCallScope(transaction.chainId(), transaction.signerAddress());
    RawTransaction rawTransaction =
        RawTransaction.createTransaction(
            transaction.chainId().value(),
            transaction.nonce(),
            transaction.gasLimit(),
            transaction.targetAddress().canonical(),
            transaction.valueWei(),
            transaction.calldata(),
            transaction.maxPriorityFeePerGas(),
            transaction.maxFeePerGas());
    byte[] signed = TransactionEncoder.signMessage(rawTransaction, credentials);
    String raw = Numeric.toHexString(signed).toLowerCase(Locale.ROOT);
    TransactionHash localHash =
        new TransactionHash(Numeric.toHexString(Hash.sha3(signed)).toLowerCase(Locale.ROOT));
    return new SignedTransaction(transaction, raw, localHash);
  }

  @Override
  public BroadcastResult broadcast(SignedTransaction transaction) {
    requireEnabled();
    Objects.requireNonNull(transaction, "Signed transaction must not be null");
    List<String> transportFailures = new ArrayList<>();
    for (RpcClient client : rpcClients) {
      try {
        EthSendTransaction response =
            client.web3j().ethSendRawTransaction(transaction.rawTransaction()).send();
        if (response.hasError()) {
          String message = errorMessage(response.getError());
          if (alreadyKnown(message)) {
            return accepted(transaction, client);
          }
          throw new ChainGatewayException(
              "RPC_REJECTED", "Node rejected the signed transaction: " + message);
        }
        TransactionHash remoteHash = new TransactionHash(response.getTransactionHash());
        if (!remoteHash.equals(transaction.transactionHash())) {
          throw new ChainGatewayException(
              "TRANSACTION_HASH_MISMATCH", "Node returned a hash different from the local hash");
        }
        return accepted(transaction, client);
      } catch (IOException exception) {
        transportFailures.add(client.host() + ":" + rootMessage(exception));
        log("eth_sendRawTransaction", client.host(), "transport failure");
      }
    }
    throw new ChainGatewayException(
        "BROADCAST_UNKNOWN",
        "Signed transaction broadcast result is unknown across configured providers: "
            + String.join(";", transportFailures),
        true);
  }

  @Override
  public boolean transactionKnown(TransactionHash transactionHash) {
    requireEnabled();
    Objects.requireNonNull(transactionHash, "Transaction hash must not be null");
    boolean successfulLookup = false;
    List<String> failures = new ArrayList<>();
    for (RpcClient client : rpcClients) {
      try {
        EthTransaction response =
            client.web3j().ethGetTransactionByHash(transactionHash.value()).send();
        requireNoError(response.hasError(), errorMessage(response.getError()));
        successfulLookup = true;
        if (response.getTransaction().isPresent()) {
          log("eth_getTransactionByHash", client.host(), "known=" + transactionHash.value());
          return true;
        }
      } catch (IOException | ChainGatewayException exception) {
        failures.add(client.host() + ":" + rootMessage(exception));
      }
    }
    if (successfulLookup) {
      return false;
    }
    throw unavailable("eth_getTransactionByHash", failures);
  }

  @Override
  public Optional<ChainReceipt> findReceipt(TransactionHash transactionHash) {
    requireEnabled();
    Objects.requireNonNull(transactionHash, "Transaction hash must not be null");
    boolean successfulLookup = false;
    List<String> failures = new ArrayList<>();
    for (RpcClient client : rpcClients) {
      try {
        var response = client.web3j().ethGetTransactionReceipt(transactionHash.value()).send();
        requireNoError(response.hasError(), errorMessage(response.getError()));
        successfulLookup = true;
        Optional<TransactionReceipt> receipt = response.getTransactionReceipt();
        if (receipt.isPresent()) {
          return receipt.map(Web3jChainGateway::toChainReceipt);
        }
      } catch (IOException | ChainGatewayException exception) {
        failures.add(client.host() + ":" + rootMessage(exception));
      }
    }
    if (successfulLookup) {
      return Optional.empty();
    }
    throw unavailable("eth_getTransactionReceipt", failures);
  }

  @Override
  public BigInteger latestBlockNumber(ChainId chainId) {
    requireEnabled();
    if (!configuration.chainId().equals(chainId)) {
      throw new ChainGatewayException("CHAIN_ID_MISMATCH", "Requested chain is not configured");
    }
    return read(
        "eth_blockNumber",
        web3j -> {
          EthBlockNumber response = web3j.ethBlockNumber().send();
          requireNoError(response.hasError(), errorMessage(response.getError()));
          return response.getBlockNumber();
        });
  }

  @Override
  public Optional<ChainFinalityEvidence> finalityTagEvidence(ChainId chainId) {
    if (!configuration.chainId().equals(chainId)) {
      throw new ChainGatewayException("CHAIN_ID_MISMATCH", "Requested chain is not configured");
    }
    Optional<BigInteger> safe = taggedBlockNumber(DefaultBlockParameterName.SAFE);
    Optional<BigInteger> finalized = taggedBlockNumber(DefaultBlockParameterName.FINALIZED);
    if (safe.isEmpty() && finalized.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(
        new ChainFinalityEvidence(safe.orElse(null), finalized.orElse(null), clock.instant()));
  }

  private BroadcastResult accepted(SignedTransaction transaction, RpcClient client) {
    log("eth_sendRawTransaction", client.host(), "accepted=" + transaction.transactionHash().value());
    return new BroadcastResult(transaction.transactionHash(), client.host(), clock.instant());
  }

  private BigInteger estimateGas(TransactionCall call) {
    try {
      return read(
          "eth_estimateGas",
          web3j -> {
            org.web3j.protocol.core.methods.request.Transaction estimate =
                org.web3j.protocol.core.methods.request.Transaction.createFunctionCallTransaction(
                    credentials.getAddress(),
                    null,
                    null,
                    null,
                    call.targetAddress().canonical(),
                    call.calldata());
            EthEstimateGas response = web3j.ethEstimateGas(estimate).send();
            requireNoError(response.hasError(), errorMessage(response.getError()));
            BigInteger used = response.getAmountUsed();
            return used.multiply(BigInteger.valueOf(120)).divide(BigInteger.valueOf(100));
          });
    } catch (ChainGatewayException exception) {
      log("eth_estimateGas", "all", "using bounded fallback");
      return FALLBACK_GAS_LIMIT;
    }
  }

  private BigInteger gasPrice() {
    return read(
        "eth_gasPrice",
        web3j -> {
          EthGasPrice response = web3j.ethGasPrice().send();
          requireNoError(response.hasError(), errorMessage(response.getError()));
          return response.getGasPrice();
        });
  }

  private Optional<BigInteger> optionalPriorityFee() {
    return optionalRead(
        "eth_maxPriorityFeePerGas",
        web3j -> {
          EthMaxPriorityFeePerGas response = web3j.ethMaxPriorityFeePerGas().send();
          requireNoError(response.hasError(), errorMessage(response.getError()));
          return response.getMaxPriorityFeePerGas();
        });
  }

  private Optional<BigInteger> optionalBaseFee() {
    return optionalRead(
        "eth_baseFee",
        web3j -> {
          EthBaseFee response = web3j.ethBaseFee().send();
          requireNoError(response.hasError(), errorMessage(response.getError()));
          return response.getBaseFee();
        });
  }

  private Optional<BigInteger> taggedBlockNumber(DefaultBlockParameterName tag) {
    return optionalRead(
        "eth_getBlockByNumber:" + tag.getValue(),
        web3j -> {
          var response = web3j.ethGetBlockByNumber(tag, false).send();
          requireNoError(response.hasError(), errorMessage(response.getError()));
          if (response.getBlock() == null) {
            throw new IOException("RPC returned no block for tag " + tag.getValue());
          }
          return response.getBlock().getNumber();
        });
  }

  private <T> T read(String method, RpcRead<T> call) {
    requireEnabled();
    List<String> failures = new ArrayList<>();
    for (RpcClient client : rpcClients) {
      try {
        T result = Objects.requireNonNull(call.execute(client.web3j()), "RPC result must not be null");
        log(method, client.host(), "success");
        return result;
      } catch (IOException | ChainGatewayException exception) {
        failures.add(client.host() + ":" + rootMessage(exception));
        log(method, client.host(), "failure");
      }
    }
    throw unavailable(method, failures);
  }

  private <T> Optional<T> optionalRead(String method, RpcRead<T> call) {
    try {
      return Optional.of(read(method, call));
    } catch (ChainGatewayException exception) {
      return Optional.empty();
    }
  }

  private void requireCallScope(ChainId chainId, EvmAddress signerAddress) {
    requireEnabled();
    if (!configuration.chainId().equals(chainId)) {
      throw new ChainGatewayException("CHAIN_ID_MISMATCH", "Transaction chain is not configured");
    }
    EvmAddress configuredSigner = EvmAddress.parse(credentials.getAddress());
    if (!configuredSigner.equals(signerAddress)) {
      throw new ChainGatewayException("SIGNER_MISMATCH", "Transaction signer is not configured");
    }
  }

  private void requireEnabled() {
    if (!configuration.outgoingTransactionsEnabled()) {
      throw new ChainGatewayException(
          "CHAIN_SUBMISSION_DISABLED", "Chain submission is disabled for the active profile");
    }
  }

  private static List<RpcClient> buildClients(
      ChainConfiguration configuration,
      Duration httpConnectTimeout,
      Duration httpReadTimeout) {
    List<URI> uris = new ArrayList<>();
    uris.add(configuration.rpcUrl());
    if (configuration.secondaryRpcUrl() != null
        && !configuration.secondaryRpcUrl().equals(configuration.rpcUrl())) {
      uris.add(configuration.secondaryRpcUrl());
    }
    return uris.stream()
        .limit(2)
        .map(
            uri -> {
              OkHttpClient httpClient =
                  new OkHttpClient.Builder()
                      .connectTimeout(httpConnectTimeout)
                      .readTimeout(httpReadTimeout)
                      .build();
              return new RpcClient(
                  uri.getPort() < 0 ? uri.getHost() : uri.getHost() + ":" + uri.getPort(),
                  Web3j.build(new HttpService(uri.toString(), httpClient)));
            })
        .toList();
  }

  private static ChainReceipt toChainReceipt(TransactionReceipt receipt) {
    return new ChainReceipt(
        new TransactionHash(receipt.getTransactionHash().toLowerCase(Locale.ROOT)),
        successful(receipt),
        receipt.getBlockNumber(),
        receipt.getBlockHash());
  }

  private static boolean successful(TransactionReceipt receipt) {
    return "0x1".equals(receipt.getStatus());
  }

  private static boolean alreadyKnown(String message) {
    String normalized = message.toLowerCase(Locale.ROOT);
    return normalized.contains("already known") || normalized.contains("known transaction");
  }

  private static void requireNoError(boolean hasError, String message) throws IOException {
    if (hasError) {
      throw new IOException(message);
    }
  }

  private static String errorMessage(org.web3j.protocol.core.Response.Error error) {
    return error == null || error.getMessage() == null ? "unknown RPC error" : error.getMessage();
  }

  private static ChainGatewayException unavailable(String method, List<String> failures) {
    return new ChainGatewayException(
        "RPC_UNAVAILABLE", method + " failed across configured providers: " + String.join(";", failures));
  }

  private void log(String method, String provider, String message) {
    LOGGER.fine(
        () ->
            method
                + " chainId="
                + configuration.chainId().value()
                + " provider="
                + provider
                + " "
                + message);
  }

  private static String rootMessage(Throwable throwable) {
    Throwable current = throwable;
    while (current.getCause() != null && current.getCause() != current) {
      current = current.getCause();
    }
    return current.getMessage() == null
        ? current.getClass().getSimpleName()
        : current.getMessage();
  }

  private record RpcClient(String host, Web3j web3j) {}

  @FunctionalInterface
  private interface RpcRead<T> {
    T execute(Web3j web3j) throws IOException;
  }
}
