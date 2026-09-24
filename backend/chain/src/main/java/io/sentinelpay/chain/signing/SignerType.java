package io.sentinelpay.chain.signing;

/** Identifies the configured signing boundary without revealing credential material. */
public enum SignerType {
  DISABLED,
  LOCAL_DEV,
  TESTNET
}
