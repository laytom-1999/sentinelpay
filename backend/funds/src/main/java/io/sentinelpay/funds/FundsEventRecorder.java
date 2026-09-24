package io.sentinelpay.funds;

import io.sentinelpay.domain.event.OutboxEventType;
import java.time.Instant;

/** Appends tenant-scoped deposit and ledger messages inside the funds transaction. */
public interface FundsEventRecorder {
  void recordDeposit(Deposit deposit, OutboxEventType eventType, Instant occurredAt);

  void recordJournal(
      Deposit deposit, LedgerJournal journal, OutboxEventType eventType, Instant occurredAt);

  void recordWithdrawal(
      Withdrawal withdrawal, OutboxEventType eventType, Instant occurredAt);

  void recordJournal(
      Withdrawal withdrawal,
      LedgerJournal journal,
      OutboxEventType eventType,
      Instant occurredAt);

  static FundsEventRecorder noop() {
    return new FundsEventRecorder() {
      @Override
      public void recordDeposit(
          Deposit deposit, OutboxEventType eventType, Instant occurredAt) {}

      @Override
      public void recordJournal(
          Deposit deposit,
          LedgerJournal journal,
          OutboxEventType eventType,
          Instant occurredAt) {}

      @Override
      public void recordWithdrawal(
          Withdrawal withdrawal, OutboxEventType eventType, Instant occurredAt) {}

      @Override
      public void recordJournal(
          Withdrawal withdrawal,
          LedgerJournal journal,
          OutboxEventType eventType,
          Instant occurredAt) {}
    };
  }
}
