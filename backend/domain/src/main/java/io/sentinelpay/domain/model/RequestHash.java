package io.sentinelpay.domain.model;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/** SHA-256 digest of a canonical UTF-8 request representation. */
public record RequestHash(String value) {
  private static final String SHA_256_HEX_PATTERN = "^[0-9a-f]{64}$";

  public RequestHash {
    Objects.requireNonNull(value, "value must not be null");
    if (!value.matches(SHA_256_HEX_PATTERN)) {
      throw new IllegalArgumentException("Request hash must be a lower-case SHA-256 hex digest");
    }
  }

  public static RequestHash sha256OfCanonicalUtf8(String canonicalRequest) {
    Objects.requireNonNull(canonicalRequest, "canonicalRequest must not be null");
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256")
          .digest(canonicalRequest.getBytes(StandardCharsets.UTF_8));
      return new RequestHash(HexFormat.of().formatHex(digest));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 must be available in a Java runtime", exception);
    }
  }
}
