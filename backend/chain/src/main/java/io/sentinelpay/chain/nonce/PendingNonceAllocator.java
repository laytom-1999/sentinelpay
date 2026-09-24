package io.sentinelpay.chain.nonce;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Serializes pending nonce allocation per {@link NonceScope}. The caller persists the resulting
 * nonce together with its transaction hash after the controlled submission path receives one.
 */
public final class PendingNonceAllocator {
  private final ConcurrentMap<NonceScope, ScopeState> states = new ConcurrentHashMap<>();

  public BigInteger allocate(ChainId chainId, EvmAddress signerAddress, PendingNonceSource source) {
    Objects.requireNonNull(source, "Pending nonce source must not be null");
    NonceScope scope = new NonceScope(chainId, signerAddress);
    return states.computeIfAbsent(scope, ignored -> new ScopeState()).allocate(scope, source);
  }

  private static final class ScopeState {
    private BigInteger nextNonce;

    synchronized BigInteger allocate(NonceScope scope, PendingNonceSource source) {
      BigInteger networkPendingNonce = Objects.requireNonNull(source.pendingNonce(scope), "Pending nonce must not be null");
      if (networkPendingNonce.signum() < 0) {
        throw new IllegalArgumentException("Pending nonce must not be negative");
      }
      if (nextNonce == null || networkPendingNonce.compareTo(nextNonce) > 0) {
        nextNonce = networkPendingNonce;
      }
      BigInteger allocated = nextNonce;
      nextNonce = nextNonce.add(BigInteger.ONE);
      return allocated;
    }
  }
}
