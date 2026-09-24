package io.sentinelpay.chain.nonce;

import java.math.BigInteger;

/** Supplies the node's current pending nonce when a scope has no local allocation yet. */
@FunctionalInterface
public interface PendingNonceSource {
  BigInteger pendingNonce(NonceScope scope);
}
