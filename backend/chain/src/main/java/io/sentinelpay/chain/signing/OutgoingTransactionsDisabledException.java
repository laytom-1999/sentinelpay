package io.sentinelpay.chain.signing;

/** Raised whenever the default no-signer configuration is asked to sign anything. */
public final class OutgoingTransactionsDisabledException extends IllegalStateException {
  public OutgoingTransactionsDisabledException() {
    super("Outgoing transactions are disabled for the active chain profile");
  }
}
