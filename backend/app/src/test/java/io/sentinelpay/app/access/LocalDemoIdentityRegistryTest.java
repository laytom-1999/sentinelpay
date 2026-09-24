package io.sentinelpay.app.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class LocalDemoIdentityRegistryTest {
  private final LocalDemoIdentityRegistry registry = new LocalDemoIdentityRegistry();

  @Test
  void resolvesTheFixedMerchantFixtureWithoutExposingItInConfiguration() {
    var actor = registry.authenticate("sentinelpay-local-merchant-token-v1");

    assertTrue(actor.isPresent());
    assertEquals("demo-merchant-api", actor.orElseThrow().actorId());
    assertTrue(actor.orElseThrow().hasMerchantScope("demo-merchant"));
  }

  @Test
  void rejectsAnUnknownOrBlankCredential() {
    assertFalse(registry.authenticate("not-a-demo-token").isPresent());
    assertFalse(registry.authenticate("").isPresent());
  }
}
