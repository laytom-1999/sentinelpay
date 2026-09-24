package io.sentinelpay.chain.nonce;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class PendingNonceAllocatorTest {

  private static final ChainId CHAIN_ID = new ChainId(31_337);
  private static final EvmAddress SIGNER =
      EvmAddress.parse("0x3333333333333333333333333333333333333333");

  @Test
  void assignsUniqueSequentialNoncesForConcurrentRequestsInOneScope() {
    PendingNonceAllocator allocator = new PendingNonceAllocator();

    List<BigInteger> assigned =
        IntStream.range(0, 100)
            .parallel()
            .mapToObj(ignored -> allocator.allocate(CHAIN_ID, SIGNER, scope -> BigInteger.valueOf(7)))
            .sorted()
            .toList();

    assertEquals(IntStream.range(7, 107).mapToObj(BigInteger::valueOf).toList(), assigned);
  }

  @Test
  void keepsNonceAllocationIndependentPerSignerAndChain() {
    PendingNonceAllocator allocator = new PendingNonceAllocator();
    EvmAddress anotherSigner = EvmAddress.parse("0x4444444444444444444444444444444444444444");

    assertEquals(BigInteger.TEN, allocator.allocate(CHAIN_ID, SIGNER, scope -> BigInteger.TEN));
    assertEquals(
        BigInteger.TEN, allocator.allocate(CHAIN_ID, anotherSigner, scope -> BigInteger.TEN));
    assertEquals(
        BigInteger.TEN, allocator.allocate(new ChainId(84532), SIGNER, scope -> BigInteger.TEN));
  }
}
