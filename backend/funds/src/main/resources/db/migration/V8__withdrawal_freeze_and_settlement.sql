-- Plan 19: local/testnet ERC20 withdrawal, frozen funds, settlement, and reconciliation links.

alter table ledger_journal
    drop constraint if exists ledger_journal_journal_type_check;
alter table ledger_journal
    drop constraint if exists ledger_journal_check;
alter table ledger_journal
    add constraint ledger_journal_type_check
        check (journal_type in (
            'DEPOSIT_CREDIT', 'DEPOSIT_REVERSAL', 'WITHDRAWAL_FREEZE',
            'WITHDRAWAL_RELEASE', 'WITHDRAWAL_SETTLEMENT', 'WITHDRAWAL_REORG_RESTORE'));
alter table ledger_journal
    add constraint ledger_journal_original_semantics_check
        check (
            (journal_type in ('DEPOSIT_REVERSAL', 'WITHDRAWAL_RELEASE',
                              'WITHDRAWAL_REORG_RESTORE')
                and original_journal_id is not null)
            or (journal_type not in ('DEPOSIT_REVERSAL', 'WITHDRAWAL_RELEASE',
                                     'WITHDRAWAL_REORG_RESTORE')
                and original_journal_id is null)
        );

create table withdrawal_balance_lock (
    merchant_id varchar(128) not null,
    asset_id uuid not null references asset_registry (id),
    primary key (merchant_id, asset_id)
);

create table erc20_withdrawal (
    id uuid primary key,
    merchant_id varchar(128) not null,
    idempotency_key varchar(128) not null,
    request_hash char(64) not null check (request_hash ~ '^[0-9a-f]{64}$'),
    asset_id uuid not null references asset_registry (id),
    chain_id bigint not null check (chain_id > 0),
    destination_address varchar(42) not null
        check (destination_address ~ '^0x[0-9a-f]{40}$'
               and destination_address <> '0x0000000000000000000000000000000000000000'),
    amount_atomic numeric(78, 0) not null check (amount_atomic > 0),
    status varchar(48) not null check (status in (
        'REQUESTED', 'FUNDS_FROZEN', 'SUBMISSION_PENDING', 'BROADCAST_UNKNOWN',
        'CONFIRMING', 'SETTLED', 'FAILED_RELEASED', 'RECONCILIATION_REQUIRED')),
    freeze_journal_id uuid references ledger_journal (id),
    release_journal_id uuid references ledger_journal (id),
    settlement_journal_id uuid references ledger_journal (id),
    reorg_journal_id uuid references ledger_journal (id),
    operation_id uuid references transaction_operation (id),
    tx_hash varchar(66) check (tx_hash is null or tx_hash ~ '^0x[0-9a-f]{64}$'),
    receipt_block_number numeric(78, 0) check (receipt_block_number is null or receipt_block_number >= 0),
    receipt_block_hash varchar(66)
        check (receipt_block_hash is null or receipt_block_hash ~ '^0x[0-9a-f]{64}$'),
    reconciliation_case_id uuid,
    failure_code varchar(128),
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    unique (merchant_id, idempotency_key),
    check ((receipt_block_number is null) = (receipt_block_hash is null)),
    check (
        (status = 'REQUESTED' and freeze_journal_id is null)
        or (status <> 'REQUESTED' and freeze_journal_id is not null)
    ),
    check ((status = 'FAILED_RELEASED') = (release_journal_id is not null)),
    check (status <> 'SETTLED' or settlement_journal_id is not null),
    check ((status = 'RECONCILIATION_REQUIRED') = (reconciliation_case_id is not null)),
    check (reorg_journal_id is null or settlement_journal_id is not null),
    check (
        status in ('REQUESTED', 'FUNDS_FROZEN', 'FAILED_RELEASED')
        or operation_id is not null
    ),
    check (
        status not in ('BROADCAST_UNKNOWN', 'CONFIRMING', 'SETTLED')
        or tx_hash is not null
    )
);

create index erc20_withdrawal_merchant_created_idx
    on erc20_withdrawal (merchant_id, created_at desc);
create index erc20_withdrawal_trackable_idx
    on erc20_withdrawal (updated_at)
    where status in ('SUBMISSION_PENDING', 'BROADCAST_UNKNOWN', 'CONFIRMING');
create index erc20_withdrawal_receipt_block_idx
    on erc20_withdrawal (chain_id, receipt_block_hash)
    where receipt_block_hash is not null;

create table withdrawal_timeline_event (
    id uuid primary key,
    withdrawal_id uuid not null references erc20_withdrawal (id),
    status varchar(48) not null,
    evidence varchar(512) not null check (length(evidence) between 1 and 512),
    occurred_at timestamp with time zone not null
);

create index withdrawal_timeline_withdrawal_idx
    on withdrawal_timeline_event (withdrawal_id, occurred_at, id);

alter table reconciliation_case alter column payment_id drop not null;
alter table reconciliation_case
    add column withdrawal_id uuid references erc20_withdrawal (id);
alter table reconciliation_case
    add constraint reconciliation_case_single_aggregate_check
        check ((payment_id is null) <> (withdrawal_id is null));
create unique index reconciliation_case_open_withdrawal_idx
    on reconciliation_case (withdrawal_id)
    where withdrawal_id is not null and status <> 'RESOLVED';

alter table erc20_withdrawal
    add constraint erc20_withdrawal_reconciliation_case_fk
        foreign key (reconciliation_case_id) references reconciliation_case (id);
