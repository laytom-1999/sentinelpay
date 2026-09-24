package io.sentinelpay.app.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import io.sentinelpay.chain.gateway.PreparedTransaction;
import io.sentinelpay.chain.gateway.SignedTransaction;
import io.sentinelpay.chain.gateway.TransactionCall;
import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.chain.transaction.InMemoryTransactionRuntimeStore;
import io.sentinelpay.chain.transaction.TransactionAttempt;
import io.sentinelpay.chain.transaction.TransactionOperation;
import io.sentinelpay.chain.transaction.TransactionOperationType;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import java.math.BigInteger;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InstrumentedTransactionRuntimeStoreTest {
  @Test
  void recordsNonceAttemptUnknownAndReplacementSignals() {
    SimpleMeterRegistry meters = new SimpleMeterRegistry();
    InstrumentedTransactionRuntimeStore store =
        new InstrumentedTransactionRuntimeStore(
            new InMemoryTransactionRuntimeStore(),
            meters,
            new OperationalObservation(ObservationRegistry.NOOP));
    Instant now = Instant.parse("2026-08-10T00:00:00Z");
    ChainId chainId = new ChainId(31_337);
    EvmAddress signer = EvmAddress.parse("0x1111111111111111111111111111111111111111");
    TransactionOperation operation =
        store.createOrGetOperation(
            TransactionOperation.create(
                "TEST",
                UUID.randomUUID(),
                new MerchantId("demo-merchant"),
                TransactionOperationType.ERC20_TRANSFER,
                new TransactionCall(
                    chainId,
                    signer,
                    EvmAddress.parse("0x2222222222222222222222222222222222222222"),
                    BigInteger.ZERO,
                    "0x1234"),
                now));
    var reservation =
        store.reserveNonce(operation.id(), chainId, signer, BigInteger.valueOf(7), now);
    store.reserveNonce(operation.id(), chainId, signer, BigInteger.valueOf(99), now);
    PreparedTransaction prepared =
        PreparedTransaction.create(
            operation.call(),
            reservation.nonce(),
            BigInteger.valueOf(100_000),
            BigInteger.ONE,
            BigInteger.TEN);
    TransactionAttempt first =
        store.createAttempt(
            TransactionAttempt.prepared(operation.id(), 1, reservation, prepared, null, now));
    TransactionHash hash =
        new TransactionHash(
            "0xaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
    TransactionAttempt signed =
        first.signed(new SignedTransaction(prepared, "0x1234", hash), now.plusSeconds(1));
    store.saveAttempt(signed);
    store.saveAttempt(signed.unknown("RPC_TIMEOUT", now.plusSeconds(2)));
    store.createAttempt(
        TransactionAttempt.prepared(
            operation.id(), 2, reservation, prepared, first.id(), now.plusSeconds(3)));

    assertEquals(
        1.0,
        meters
            .get(InstrumentedTransactionRuntimeStore.NONCE_RESERVATION_METRIC)
            .tag("result", "allocated")
            .counter()
            .count());
    assertEquals(
        1.0,
        meters
            .get(InstrumentedTransactionRuntimeStore.NONCE_RESERVATION_METRIC)
            .tag("result", "reused")
            .counter()
            .count());
    assertEquals(
        1.0,
        meters.get(InstrumentedTransactionRuntimeStore.UNKNOWN_BROADCAST_METRIC).counter().count());
    assertEquals(
        1.0,
        meters.get(InstrumentedTransactionRuntimeStore.REPLACEMENT_METRIC).counter().count());
  }
}
