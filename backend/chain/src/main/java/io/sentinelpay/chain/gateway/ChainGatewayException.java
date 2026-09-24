package io.sentinelpay.chain.gateway;

import java.util.Objects;

/** Classified gateway failure that is safe to store as payment submission evidence. */
public final class ChainGatewayException extends RuntimeException {
  private final String code;
  private final boolean broadcastUnknown;

  public ChainGatewayException(String code, String message) {
    this(code, message, false);
  }

  public ChainGatewayException(String code, String message, boolean broadcastUnknown) {
    super(message);
    this.code = Objects.requireNonNull(code, "Chain gateway failure code must not be null");
    this.broadcastUnknown = broadcastUnknown;
  }

  public String code() {
    return code;
  }

  public boolean broadcastUnknown() {
    return broadcastUnknown;
  }
}
