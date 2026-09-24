-- Chain-transaction evidence columns required by the lifecycle adapter (plan 04).
-- V1 kept the minimal submission columns; this migration adds receipt/failure evidence and
-- enforces the in-memory store invariant of one active transaction per payment.

alter table chain_transaction
    add column merchant_id varchar(128),
    add column block_number numeric(78, 0),
    add column block_hash varchar(66),
    add column failure_code varchar(64),
    add column submitted_at timestamp with time zone,
    add column updated_at timestamp with time zone;

update chain_transaction
   set merchant_id = payment_intent.merchant_id
  from payment_intent
 where payment_intent.id = chain_transaction.payment_id;

update chain_transaction
   set submitted_at = created_at
 where submitted_at is null;

update chain_transaction
   set updated_at = created_at
 where updated_at is null;

alter table chain_transaction
    alter column merchant_id set not null,
    alter column submitted_at set not null,
    alter column updated_at set not null;

create unique index chain_transaction_one_active_per_payment_idx
    on chain_transaction (payment_id);

create index chain_transaction_merchant_status_idx
    on chain_transaction (merchant_id, status);
