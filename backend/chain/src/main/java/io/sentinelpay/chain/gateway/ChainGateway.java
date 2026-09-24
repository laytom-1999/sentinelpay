package io.sentinelpay.chain.gateway;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.util.Optional;

/** External EVM boundary. Implementations classify and time-bound every RPC operation. */
public interface ChainGateway {
  default boolean submissionEnabled() {
    return true;
  }

  BigInteger pendingNonce(ChainId chainId, EvmAddress signerAddress);

  PreparedTransaction prepare(
      TransactionCall call, BigInteger nonce, TransactionFeePolicy feePolicy);

  default ChainSimulationEvidence simulate(PreparedTransaction transaction) {
    throw new ChainGatewayException(
        "SIMULATION_UNSUPPORTED", "The configured chain gateway does not support simulation");
  }

  SignedTransaction sign(PreparedTransaction transaction);

  BroadcastResult broadcast(SignedTransaction transaction);

  boolean transactionKnown(TransactionHash transactionHash);

  Optional<ChainReceipt> findReceipt(TransactionHash transactionHash);

  BigInteger latestBlockNumber(ChainId chainId);

  default Optional<ChainFinalityEvidence> finalityTagEvidence(ChainId chainId) {
    return Optional.empty();
  }
}
