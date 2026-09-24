package io.sentinelpay.chain.gateway;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.util.Optional;

/** Safe default gateway that cannot create a network or asset-moving side effect. */
public final class DisabledChainGateway implements ChainGateway {
  @Override
  public boolean submissionEnabled() {
    return false;
  }

  @Override
  public BigInteger pendingNonce(ChainId chainId, EvmAddress signerAddress) {
    throw disabled();
  }

  @Override
  public PreparedTransaction prepare(
      TransactionCall call, BigInteger nonce, TransactionFeePolicy feePolicy) {
    throw disabled();
  }

  @Override
  public SignedTransaction sign(PreparedTransaction transaction) {
    throw disabled();
  }

  @Override
  public BroadcastResult broadcast(SignedTransaction transaction) {
    throw disabled();
  }

  @Override
  public boolean transactionKnown(TransactionHash transactionHash) {
    throw disabled();
  }

  @Override
  public Optional<ChainReceipt> findReceipt(TransactionHash transactionHash) {
    throw disabled();
  }

  @Override
  public BigInteger latestBlockNumber(ChainId chainId) {
    throw disabled();
  }

  private static ChainGatewayException disabled() {
    return new ChainGatewayException(
        "CHAIN_SUBMISSION_DISABLED", "Chain submission is disabled for the active profile");
  }
}
