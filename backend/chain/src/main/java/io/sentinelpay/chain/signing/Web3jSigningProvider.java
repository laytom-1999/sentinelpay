package io.sentinelpay.chain.signing;

import io.sentinelpay.domain.model.EvmAddress;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import org.web3j.crypto.Credentials;
import org.web3j.crypto.Sign;
import org.web3j.utils.Numeric;

abstract class Web3jSigningProvider implements SigningProvider {
  private final SignerType type;
  private final Credentials credentials;
  private final EvmAddress address;

  Web3jSigningProvider(SignerType type, String privateKey) {
    this.type = Objects.requireNonNull(type, "Signer type must not be null");
    if (privateKey == null || privateKey.isBlank()) {
      throw new IllegalArgumentException("SENTINEL_SIGNER_PRIVATE_KEY must be set for this profile");
    }
    String normalized = Numeric.cleanHexPrefix(privateKey.trim());
    if (!normalized.matches("(?i)[0-9a-f]{64}")) {
      throw new IllegalArgumentException("SENTINEL_SIGNER_PRIVATE_KEY must be a 32-byte hexadecimal value");
    }
    this.credentials = Credentials.create(normalized);
    this.address = EvmAddress.parse(credentials.getAddress());
  }

  @Override
  public final SignerType type() {
    return type;
  }

  @Override
  public final Optional<EvmAddress> address() {
    return Optional.of(address);
  }

  @Override
  public final String signPersonalMessage(byte[] payload) {
    Objects.requireNonNull(payload, "Signing payload must not be null");
    if (payload.length == 0) {
      throw new IllegalArgumentException("Signing payload must not be empty");
    }
    Sign.SignatureData signature = Sign.signPrefixedMessage(payload, credentials.getEcKeyPair());
    byte[] result = new byte[65];
    System.arraycopy(signature.getR(), 0, result, 0, 32);
    System.arraycopy(signature.getS(), 0, result, 32, 32);
    System.arraycopy(signature.getV(), 0, result, 64, 1);
    try {
      return Numeric.toHexString(result);
    } finally {
      Arrays.fill(result, (byte) 0);
    }
  }
}
