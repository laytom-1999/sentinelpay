package io.sentinelpay.app.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.sentinelpay.chain.gateway.BroadcastResult;
import io.sentinelpay.chain.gateway.ChainGateway;
import io.sentinelpay.chain.gateway.ChainFinalityEvidence;
import io.sentinelpay.chain.gateway.ChainReceipt;
import io.sentinelpay.chain.gateway.ChainSimulationEvidence;
import io.sentinelpay.chain.gateway.PreparedTransaction;
import io.sentinelpay.chain.gateway.SignedTransaction;
import io.sentinelpay.chain.gateway.TransactionCall;
import io.sentinelpay.chain.gateway.TransactionFeePolicy;
import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/** Counts RPC failures per operation without changing the delegate's behavior or contract. */
public final class InstrumentedChainGateway implements ChainGateway {
  static final String RPC_FAILURE_METRIC = "sentinelpay.rpc.failures";
  static final String RPC_PROVIDER_METRIC = "sentinelpay.rpc.provider.selection";

  private final ChainGateway delegate;
  private final MeterRegistry meterRegistry;
  private final OperationalObservation observations;

  public InstrumentedChainGateway(ChainGateway delegate, MeterRegistry meterRegistry) {
    this(
        delegate,
        meterRegistry,
        new OperationalObservation(io.micrometer.observation.ObservationRegistry.NOOP));
  }

  public InstrumentedChainGateway(
      ChainGateway delegate,
      MeterRegistry meterRegistry,
      OperationalObservation observations) {
    this.delegate = Objects.requireNonNull(delegate, "Delegate gateway must not be null");
    this.meterRegistry = Objects.requireNonNull(meterRegistry, "Meter registry must not be null");
    this.observations = Objects.requireNonNull(observations, "Observations must not be null");
  }

  @Override
  public boolean submissionEnabled() {
    return delegate.submissionEnabled();
  }

  @Override
  public BigInteger pendingNonce(ChainId chainId, EvmAddress signerAddress) {
    return observed("pendingNonce", () -> delegate.pendingNonce(chainId, signerAddress));
  }

  @Override
  public PreparedTransaction prepare(
      TransactionCall call, BigInteger nonce, TransactionFeePolicy feePolicy) {
    return observed("prepareTransaction", () -> delegate.prepare(call, nonce, feePolicy));
  }

  @Override
  public ChainSimulationEvidence simulate(PreparedTransaction transaction) {
    return observed("simulateTransaction", () -> delegate.simulate(transaction));
  }

  @Override
  public SignedTransaction sign(PreparedTransaction transaction) {
    return observed("signTransaction", () -> delegate.sign(transaction));
  }

  @Override
  public BroadcastResult broadcast(SignedTransaction transaction) {
    BroadcastResult result =
        observed("broadcastTransaction", () -> delegate.broadcast(transaction));
    Counter.builder(RPC_PROVIDER_METRIC)
        .tag("method", "broadcastTransaction")
        .tag("provider", result.providerHost())
        .register(meterRegistry)
        .increment();
    return result;
  }

  @Override
  public boolean transactionKnown(TransactionHash transactionHash) {
    return observed("transactionKnown", () -> delegate.transactionKnown(transactionHash));
  }

  @Override
  public Optional<ChainReceipt> findReceipt(TransactionHash transactionHash) {
    return observed("findReceipt", () -> delegate.findReceipt(transactionHash));
  }

  @Override
  public BigInteger latestBlockNumber(ChainId chainId) {
    return observed("latestBlockNumber", () -> delegate.latestBlockNumber(chainId));
  }

  @Override
  public Optional<ChainFinalityEvidence> finalityTagEvidence(ChainId chainId) {
    return observed("finalityTagEvidence", () -> delegate.finalityTagEvidence(chainId));
  }

  private <T> T observed(String method, Supplier<T> work) {
    return observations.observe(
        "sentinelpay.rpc",
        method,
        () -> {
          try {
            return work.get();
          } catch (RuntimeException exception) {
            failure(method).increment();
            throw exception;
          }
        });
  }

  private Counter failure(String method) {
    return Counter.builder(RPC_FAILURE_METRIC).tag("method", method).register(meterRegistry);
  }
}
