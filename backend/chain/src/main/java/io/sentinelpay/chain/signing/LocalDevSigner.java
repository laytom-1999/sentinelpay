package io.sentinelpay.chain.signing;

/** Test-account signer for the explicit local/Anvil profile. */
public final class LocalDevSigner extends Web3jSigningProvider {
  public LocalDevSigner(String privateKey) {
    super(SignerType.LOCAL_DEV, privateKey);
  }
}
