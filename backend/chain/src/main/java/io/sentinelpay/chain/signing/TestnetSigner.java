package io.sentinelpay.chain.signing;

/** Test-account signer for the explicit public-testnet profile. */
public final class TestnetSigner extends Web3jSigningProvider {
  public TestnetSigner(String privateKey) {
    super(SignerType.TESTNET, privateKey);
  }
}
