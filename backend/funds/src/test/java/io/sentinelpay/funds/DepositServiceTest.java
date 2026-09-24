package io.sentinelpay.funds;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.chain.indexer.BlockHeader;
import io.sentinelpay.chain.indexer.ChainEventKey;
import io.sentinelpay.chain.indexer.Erc20TransferEvent;
import io.sentinelpay.chain.indexer.ReorgResolution;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.payment.InMemoryOutboxStore;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DepositServiceTest {
  private static final ChainId CHAIN_ID = new ChainId(31_337);
  private static final EvmAddress TOKEN = address("11");
  private static final EvmAddress RECIPIENT = address("33");
  private static final MerchantId MERCHANT = new MerchantId("merchant-a");
  private static final Instant NOW = Instant.parse("2026-08-11T01:00:00Z");

  private final InMemoryAssetRegistry assets = new InMemoryAssetRegistry();
  private final InMemoryDepositAddressRegistry addresses =
      new InMemoryDepositAddressRegistry();
  private final InMemoryFundsStore store = new InMemoryFundsStore();
  private final InMemoryOutboxStore outbox = new InMemoryOutboxStore();
  private DepositService service;
  private Asset asset;

  @BeforeEach
  void setUp() {
    asset = Asset.enabled(CHAIN_ID, TOKEN, 6, "USDC-A");
    assets.register(asset);
    addresses.register(
        DepositAddress.active(MERCHANT, "wallet-main", CHAIN_ID, RECIPIENT));
    service =
        new DepositService(
            assets,
            addresses,
            store,
            new OutboxFundsEventRecorder(outbox),
            io.sentinelpay.payment.TransactionRunner.direct(),
            Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @Test
  void finalityCreditsOnceWithBalancedAppendOnlyEvidenceAndLargeIntegerPrecision() {
    BigInteger amount = BigInteger.TEN.pow(60).add(BigInteger.valueOf(123));
    Deposit deposit = service.detect(transfer("01", hash("10"), amount)).orElseThrow();
    service.markConfirming(deposit.id());

    assertEquals("0", store.balance(MERCHANT, asset.id()).available().value());
    assertEquals(0, service.creditFinalized(CHAIN_ID, BigInteger.valueOf(11), 3));
    assertEquals("0", store.balance(MERCHANT, asset.id()).available().value());

    assertEquals(1, service.creditFinalized(CHAIN_ID, BigInteger.valueOf(12), 3));
    assertEquals(0, service.creditFinalized(CHAIN_ID, BigInteger.valueOf(20), 3));
    Deposit credited = store.findDeposit(deposit.id()).orElseThrow();
    LedgerJournal journal = store.findJournal(credited.creditJournalId()).orElseThrow();

    assertEquals(DepositStatus.CREDITED, credited.status());
    assertEquals(amount, journal.debitTotal());
    assertEquals(journal.debitTotal(), journal.creditTotal());
    assertEquals(amount.toString(), store.balance(MERCHANT, asset.id()).available().value());
    assertEquals("0", store.balance(MERCHANT, asset.id()).frozen().value());
    assertEquals(3, outbox.snapshot().size());
  }

  @Test
  void duplicateObservationAndWorkerRestartNeverDoubleCredit() {
    Erc20TransferEvent transfer = transfer("02", hash("10"), BigInteger.valueOf(500));
    Deposit first = service.detect(transfer).orElseThrow();
    Deposit duplicate = service.detect(transfer).orElseThrow();
    service.markConfirming(first.id());

    DepositService restarted =
        new DepositService(
            assets,
            addresses,
            store,
            new OutboxFundsEventRecorder(outbox),
            io.sentinelpay.payment.TransactionRunner.direct(),
            Clock.fixed(NOW, ZoneOffset.UTC));
    assertEquals(first.id(), duplicate.id());
    assertEquals(1, restarted.creditFinalized(CHAIN_ID, BigInteger.TEN, 1));
    assertEquals(0, restarted.creditFinalized(CHAIN_ID, BigInteger.TEN, 1));
    assertEquals(1, store.findJournalsByMerchant(MERCHANT).size());
    assertEquals("500", store.balance(MERCHANT, asset.id()).available().value());
  }

  @Test
  void creditedReorgPostsReversalAndKeepsOriginalJournal() {
    Deposit deposit =
        service.detect(transfer("03", hash("10"), BigInteger.valueOf(700))).orElseThrow();
    service.markConfirming(deposit.id());
    service.creditFinalized(CHAIN_ID, BigInteger.TEN, 1);
    UUID originalJournalId = store.findDeposit(deposit.id()).orElseThrow().creditJournalId();

    BlockHeader ancestor =
        new BlockHeader(CHAIN_ID, BigInteger.valueOf(9), hash("09"), hash("08"));
    BlockHeader orphaned =
        new BlockHeader(CHAIN_ID, BigInteger.TEN, hash("10"), ancestor.hash());
    ReorgResolution reorg =
        new ReorgResolution(
            CHAIN_ID, ancestor, List.of(orphaned), BigInteger.TEN);

    assertEquals(1, service.handleReorg(reorg));
    assertEquals(0, service.handleReorg(reorg));
    Deposit reversed = store.findDeposit(deposit.id()).orElseThrow();

    assertEquals(DepositStatus.REVERSED, reversed.status());
    assertEquals(originalJournalId, reversed.creditJournalId());
    assertNotNull(reversed.reversalJournalId());
    assertNotNull(store.findJournal(originalJournalId).orElse(null));
    assertEquals(
        originalJournalId,
        store.findJournal(reversed.reversalJournalId()).orElseThrow().originalJournalId());
    assertEquals(2, store.findJournalsByMerchant(MERCHANT).size());
    assertEquals("0", store.balance(MERCHANT, asset.id()).available().value());
  }

  @Test
  void preFinalityReorgNeverCreatesLedgerEntries() {
    Deposit deposit =
        service.detect(transfer("04", hash("10"), BigInteger.valueOf(100))).orElseThrow();
    service.markConfirming(deposit.id());
    BlockHeader ancestor =
        new BlockHeader(CHAIN_ID, BigInteger.valueOf(9), hash("09"), hash("08"));
    service.handleReorg(
        new ReorgResolution(
            CHAIN_ID,
            ancestor,
            List.of(new BlockHeader(CHAIN_ID, BigInteger.TEN, hash("10"), ancestor.hash())),
            BigInteger.TEN));

    Deposit reversed = store.findDeposit(deposit.id()).orElseThrow();
    assertEquals(DepositStatus.REVERSED, reversed.status());
    assertNull(reversed.creditJournalId());
    assertTrue(store.findJournalsByMerchant(MERCHANT).isEmpty());
  }

  @Test
  void unregisteredTokenOrRecipientIsInvisibleAndRegistryMetadataCannotDrift() {
    assertTrue(
        service
            .detect(
                new Erc20TransferEvent(
                    key("05"),
                    BigInteger.TEN,
                    hash("10"),
                    address("99"),
                    address("22"),
                    RECIPIENT,
                    BigInteger.ONE))
            .isEmpty());
    assertTrue(
        service
            .detect(
                new Erc20TransferEvent(
                    key("06"),
                    BigInteger.TEN,
                    hash("10"),
                    TOKEN,
                    address("22"),
                    address("88"),
                    BigInteger.ONE))
            .isEmpty());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            assets.register(
                new Asset(asset.id(), CHAIN_ID, TOKEN, 18, "DRIFT", true)));
  }

  private static Erc20TransferEvent transfer(
      String transactionOctet, String blockHash, BigInteger amount) {
    return new Erc20TransferEvent(
        key(transactionOctet),
        BigInteger.TEN,
        blockHash,
        TOKEN,
        address("22"),
        RECIPIENT,
        amount);
  }

  private static ChainEventKey key(String transactionOctet) {
    return new ChainEventKey(
        CHAIN_ID, new TransactionHash(hash(transactionOctet)), BigInteger.ZERO);
  }

  private static EvmAddress address(String octet) {
    return EvmAddress.parse("0x" + octet.repeat(20));
  }

  private static String hash(String octet) {
    return "0x" + octet.repeat(32);
  }
}
