package io.sentinelpay.domain.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import org.junit.jupiter.api.Test;

class DataValueObjectsTest {
  @Test
  void canonicalizesEvmAddressWithoutChangingItsIdentity() {
    EvmAddress address = EvmAddress.parse("0xAbCdEf0123456789AbCdEf0123456789aBcDeF01");

    assertEquals("0xabcdef0123456789abcdef0123456789abcdef01", address.canonical());
    assertThrows(IllegalArgumentException.class, () -> EvmAddress.parse("0x1234"));
  }

  @Test
  void preservesLargeAtomicAmountsPrecisely() {
    AtomicAmount amount = AtomicAmount.of(new BigInteger("1000000000000000000000000000000000000000"));

    assertEquals("1000000000000000000000000000000000000000", amount.value());
    assertTrue(amount.isPositive());
    assertFalse(new AtomicAmount("0").isPositive());
    assertThrows(IllegalArgumentException.class, () -> new AtomicAmount("1.01"));
    assertThrows(IllegalArgumentException.class, () -> new AtomicAmount("01"));
  }

  @Test
  void requestHashIsStableForTheSameCanonicalUtf8Payload() {
    String canonicalRequest =
        "{\"amountAtomic\":\"123456\",\"chainId\":\"31337\",\"recipient\":\"0xabc\"}";

    assertEquals(
        RequestHash.sha256OfCanonicalUtf8(canonicalRequest),
        RequestHash.sha256OfCanonicalUtf8(canonicalRequest));
    assertThrows(IllegalArgumentException.class, () -> new RequestHash("abc"));
  }

  @Test
  void constrainsIdempotencyKeysAndChainIds() {
    assertEquals("request-key-00001", new IdempotencyKey("request-key-00001").value());
    assertThrows(IllegalArgumentException.class, () -> new IdempotencyKey("too-short"));
    assertThrows(IllegalArgumentException.class, () -> new ChainId(0));
  }
}
