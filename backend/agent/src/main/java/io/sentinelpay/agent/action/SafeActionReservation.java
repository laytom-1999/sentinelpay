package io.sentinelpay.agent.action;

import java.util.Objects;

public record SafeActionReservation(SafeErc20Action action, boolean created) {
  public SafeActionReservation {
    Objects.requireNonNull(action, "Safe action must not be null");
  }
}
