package io.sentinelpay.funds;

import io.sentinelpay.domain.event.AggregateReference;
import io.sentinelpay.domain.event.EventEnvelope;
import io.sentinelpay.domain.event.OutboxEventType;
import io.sentinelpay.payment.CanonicalJsonWriter;
import io.sentinelpay.payment.OutboxRecord;
import io.sentinelpay.payment.OutboxStore;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Writes canonical, tenant-scoped funds events through the shared transactional outbox. */
public final class OutboxFundsEventRecorder implements FundsEventRecorder {
  private static final String TRACE_MARKER = "outbox";

  private final OutboxStore outbox;

  public OutboxFundsEventRecorder(OutboxStore outbox) {
    this.outbox = Objects.requireNonNull(outbox, "Outbox store must not be null");
  }

  @Override
  public void recordDeposit(
      Deposit deposit, OutboxEventType eventType, Instant occurredAt) {
    Map<String, Object> payload = depositPayload(deposit);
    append(
        "deposit",
        deposit.id(),
        deposit.merchantId().value(),
        eventType,
        occurredAt,
        payload);
  }

  @Override
  public void recordJournal(
      Deposit deposit,
      LedgerJournal journal,
      OutboxEventType eventType,
      Instant occurredAt) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("journalId", journal.id().toString());
    payload.put("depositId", deposit.id().toString());
    payload.put("merchantId", deposit.merchantId().value());
    payload.put("assetId", journal.assetId().toString());
    payload.put("journalType", journal.type().name());
    payload.put("businessKey", journal.businessKey());
    if (journal.originalJournalId() != null) {
      payload.put("originalJournalId", journal.originalJournalId().toString());
    }
    payload.put("debitTotalAtomic", journal.debitTotal().toString());
    payload.put("creditTotalAtomic", journal.creditTotal().toString());
    append(
        "ledger_journal",
        journal.id(),
        deposit.merchantId().value(),
        eventType,
        occurredAt,
        payload);
  }

  @Override
  public void recordWithdrawal(
      Withdrawal withdrawal, OutboxEventType eventType, Instant occurredAt) {
    Map<String, Object> payload = withdrawalPayload(withdrawal);
    append(
        "withdrawal",
        withdrawal.id(),
        withdrawal.merchantId().value(),
        eventType,
        occurredAt,
        payload);
  }

  @Override
  public void recordJournal(
      Withdrawal withdrawal,
      LedgerJournal journal,
      OutboxEventType eventType,
      Instant occurredAt) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("journalId", journal.id().toString());
    payload.put("withdrawalId", withdrawal.id().toString());
    payload.put("merchantId", withdrawal.merchantId().value());
    payload.put("assetId", journal.assetId().toString());
    payload.put("journalType", journal.type().name());
    payload.put("businessKey", journal.businessKey());
    if (journal.originalJournalId() != null) {
      payload.put("originalJournalId", journal.originalJournalId().toString());
    }
    payload.put("debitTotalAtomic", journal.debitTotal().toString());
    payload.put("creditTotalAtomic", journal.creditTotal().toString());
    append(
        "ledger_journal",
        journal.id(),
        withdrawal.merchantId().value(),
        eventType,
        occurredAt,
        payload);
  }

  private void append(
      String aggregateType,
      UUID aggregateId,
      String merchantId,
      OutboxEventType eventType,
      Instant occurredAt,
      Map<String, Object> payload) {
    Objects.requireNonNull(eventType, "Event type must not be null");
    Objects.requireNonNull(occurredAt, "Occurrence time must not be null");
    EventEnvelope envelope =
        new EventEnvelope(
            UUID.randomUUID(),
            eventType.wireName(),
            1,
            occurredAt,
            new AggregateReference(aggregateType, aggregateId),
            merchantId,
            TRACE_MARKER,
            payload);
    outbox.append(
        new OutboxRecord(
            envelope.eventId(),
            aggregateType,
            aggregateId,
            eventType,
            envelope.schemaVersion(),
            CanonicalJsonWriter.write(envelope.payload()),
            occurredAt,
            null));
  }

  private static Map<String, Object> depositPayload(Deposit deposit) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("depositId", deposit.id().toString());
    payload.put("merchantId", deposit.merchantId().value());
    payload.put("walletReference", deposit.walletReference());
    payload.put("assetId", deposit.assetId().toString());
    payload.put("chainId", deposit.eventKey().chainId().value());
    payload.put("transactionHash", deposit.eventKey().transactionHash().value());
    payload.put("logIndex", deposit.eventKey().logIndex().toString());
    payload.put("amountAtomic", deposit.amount().value());
    payload.put("status", deposit.status().name());
    if (deposit.creditJournalId() != null) {
      payload.put("creditJournalId", deposit.creditJournalId().toString());
    }
    if (deposit.reversalJournalId() != null) {
      payload.put("reversalJournalId", deposit.reversalJournalId().toString());
    }
    return payload;
  }

  private static Map<String, Object> withdrawalPayload(Withdrawal withdrawal) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("withdrawalId", withdrawal.id().toString());
    payload.put("merchantId", withdrawal.merchantId().value());
    payload.put("assetId", withdrawal.assetId().toString());
    payload.put("chainId", withdrawal.chainId().value());
    payload.put("destination", withdrawal.destination().canonical());
    payload.put("amountAtomic", withdrawal.amount().value());
    payload.put("status", withdrawal.status().name());
    putUuid(payload, "freezeJournalId", withdrawal.freezeJournalId());
    putUuid(payload, "releaseJournalId", withdrawal.releaseJournalId());
    putUuid(payload, "settlementJournalId", withdrawal.settlementJournalId());
    putUuid(payload, "reorgJournalId", withdrawal.reorgJournalId());
    putUuid(payload, "operationId", withdrawal.operationId());
    putUuid(payload, "reconciliationCaseId", withdrawal.reconciliationCaseId());
    if (withdrawal.transactionHash() != null) {
      payload.put("transactionHash", withdrawal.transactionHash().value());
    }
    if (withdrawal.failureCode() != null) {
      payload.put("failureCode", withdrawal.failureCode());
    }
    return payload;
  }

  private static void putUuid(Map<String, Object> payload, String key, UUID value) {
    if (value != null) {
      payload.put(key, value.toString());
    }
  }
}
