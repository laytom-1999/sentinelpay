package io.sentinelpay.funds;

import io.sentinelpay.chain.indexer.ChainEventKey;
import io.sentinelpay.chain.indexer.Erc20TransferEvent;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** Merchant-scoped deposit evidence. Ledger history is linked, never embedded or overwritten. */
public record Deposit(
    UUID id,
    MerchantId merchantId,
    String walletReference,
    UUID assetId,
    ChainEventKey eventKey,
    EvmAddress sender,
    EvmAddress recipient,
    AtomicAmount amount,
    BigInteger blockNumber,
    String blockHash,
    DepositStatus status,
    UUID creditJournalId,
    UUID reversalJournalId,
    Instant detectedAt,
    Instant updatedAt) {
  private static final String HASH_PATTERN = "(?i)^0x[0-9a-f]{64}$";

  public Deposit {
    Objects.requireNonNull(id, "Deposit ID must not be null");
    Objects.requireNonNull(merchantId, "Merchant ID must not be null");
    Objects.requireNonNull(walletReference, "Wallet reference must not be null");
    Objects.requireNonNull(assetId, "Asset ID must not be null");
    Objects.requireNonNull(eventKey, "Event key must not be null");
    Objects.requireNonNull(sender, "Sender must not be null");
    Objects.requireNonNull(recipient, "Recipient must not be null");
    Objects.requireNonNull(amount, "Amount must not be null");
    Objects.requireNonNull(blockNumber, "Block number must not be null");
    Objects.requireNonNull(blockHash, "Block hash must not be null");
    Objects.requireNonNull(status, "Deposit status must not be null");
    Objects.requireNonNull(detectedAt, "Detection time must not be null");
    Objects.requireNonNull(updatedAt, "Update time must not be null");
    if (!amount.isPositive()) {
      throw new IllegalArgumentException("Deposit amount must be positive");
    }
    if (blockNumber.signum() < 0 || !blockHash.matches(HASH_PATTERN)) {
      throw new IllegalArgumentException("Deposit block evidence is invalid");
    }
    if (updatedAt.isBefore(detectedAt)) {
      throw new IllegalArgumentException("Deposit update cannot precede detection");
    }
    blockHash = blockHash.toLowerCase(Locale.ROOT);
    validateJournalLinks(status, creditJournalId, reversalJournalId);
  }

  public static Deposit detected(
      Asset asset,
      DepositAddress address,
      Erc20TransferEvent event,
      Instant detectedAt) {
    Objects.requireNonNull(asset, "Asset must not be null");
    Objects.requireNonNull(address, "Deposit address must not be null");
    Objects.requireNonNull(event, "Transfer event must not be null");
    if (!asset.chainId().equals(event.key().chainId())
        || !asset.tokenAddress().equals(event.tokenAddress())
        || !address.chainId().equals(event.key().chainId())
        || !address.address().equals(event.recipient())) {
      throw new IllegalArgumentException("Transfer evidence does not match the asset/address registry");
    }
    String businessKey = businessKey(event.key());
    return new Deposit(
        UUID.nameUUIDFromBytes(businessKey.getBytes(StandardCharsets.UTF_8)),
        address.merchantId(),
        address.walletReference(),
        asset.id(),
        event.key(),
        event.sender(),
        event.recipient(),
        AtomicAmount.of(event.amount()),
        event.blockNumber(),
        event.blockHash(),
        DepositStatus.DETECTED,
        null,
        null,
        detectedAt,
        detectedAt);
  }

  public String businessKey() {
    return businessKey(eventKey);
  }

  public Deposit confirming(Instant at) {
    if (status != DepositStatus.DETECTED) {
      return this;
    }
    return with(DepositStatus.CONFIRMING, null, null, at);
  }

  public Deposit credited(UUID journalId, Instant at) {
    if (status != DepositStatus.DETECTED && status != DepositStatus.CONFIRMING) {
      throw new IllegalStateException("Only a pending deposit can be credited");
    }
    return with(DepositStatus.CREDITED, journalId, null, at);
  }

  public Deposit reversed(UUID journalId, Instant at) {
    if (status != DepositStatus.CREDITED) {
      throw new IllegalStateException("Only a credited deposit can be reversed with a journal");
    }
    return with(DepositStatus.REVERSED, creditJournalId, journalId, at);
  }

  public Deposit orphanedBeforeCredit(Instant at) {
    if (status != DepositStatus.DETECTED && status != DepositStatus.CONFIRMING) {
      throw new IllegalStateException("Only a pending deposit can be orphaned without reversal");
    }
    return with(DepositStatus.REVERSED, null, null, at);
  }

  public Deposit reconciliationRequired(Instant at) {
    if (status == DepositStatus.REVERSED) {
      return this;
    }
    return with(DepositStatus.RECONCILIATION_REQUIRED, creditJournalId, reversalJournalId, at);
  }

  private Deposit with(
      DepositStatus next, UUID nextCreditJournalId, UUID nextReversalJournalId, Instant at) {
    return new Deposit(
        id,
        merchantId,
        walletReference,
        assetId,
        eventKey,
        sender,
        recipient,
        amount,
        blockNumber,
        blockHash,
        next,
        nextCreditJournalId,
        nextReversalJournalId,
        detectedAt,
        at);
  }

  private static String businessKey(ChainEventKey key) {
    return "deposit:"
        + key.chainId().value()
        + ":"
        + key.transactionHash().value()
        + ":"
        + key.logIndex();
  }

  private static void validateJournalLinks(
      DepositStatus status, UUID creditJournalId, UUID reversalJournalId) {
    if ((status == DepositStatus.CREDITED || reversalJournalId != null) && creditJournalId == null) {
      throw new IllegalArgumentException("Credited/reversed deposit must reference its credit journal");
    }
    if (status != DepositStatus.REVERSED && reversalJournalId != null) {
      throw new IllegalArgumentException("Only a reversed deposit may reference a reversal journal");
    }
  }
}
