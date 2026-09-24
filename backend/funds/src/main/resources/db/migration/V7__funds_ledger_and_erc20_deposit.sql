-- Plan 18: allow-listed ERC20 deposits and an append-only, balanced sub-ledger.

create table asset_registry (
    id uuid primary key,
    chain_id bigint not null check (chain_id > 0),
    token_address varchar(42) not null check (token_address ~ '^0x[0-9a-f]{40}$'),
    decimals smallint not null check (decimals between 0 and 255),
    symbol varchar(32) not null check (symbol ~ '^[A-Za-z0-9][A-Za-z0-9._-]{0,31}$'),
    enabled boolean not null,
    unique (chain_id, token_address)
);

create table deposit_address_registry (
    id uuid primary key,
    merchant_id varchar(128) not null,
    wallet_reference varchar(128) not null,
    chain_id bigint not null check (chain_id > 0),
    address varchar(42) not null check (address ~ '^0x[0-9a-f]{40}$'),
    active boolean not null,
    unique (chain_id, address)
);

create index deposit_address_merchant_idx
    on deposit_address_registry (merchant_id, chain_id);

create table ledger_journal (
    id uuid primary key,
    merchant_id varchar(128) not null,
    asset_id uuid not null references asset_registry (id),
    journal_type varchar(48) not null
        check (journal_type in ('DEPOSIT_CREDIT', 'DEPOSIT_REVERSAL')),
    business_key varchar(255) not null unique,
    original_journal_id uuid references ledger_journal (id),
    created_at timestamp with time zone not null,
    unique (id, asset_id),
    unique (id, asset_id, merchant_id),
    check (
        (journal_type = 'DEPOSIT_REVERSAL' and original_journal_id is not null)
        or (journal_type <> 'DEPOSIT_REVERSAL' and original_journal_id is null)
    )
);

create unique index ledger_single_reversal_idx
    on ledger_journal (original_journal_id)
    where original_journal_id is not null;

create index ledger_journal_merchant_created_idx
    on ledger_journal (merchant_id, created_at desc);

create table ledger_entry (
    id uuid primary key,
    journal_id uuid not null,
    asset_id uuid not null,
    account_type varchar(48) not null
        check (account_type in ('ASSET_CLEARING', 'MERCHANT_AVAILABLE', 'MERCHANT_FROZEN')),
    merchant_id varchar(128),
    direction varchar(8) not null check (direction in ('DEBIT', 'CREDIT')),
    amount_atomic numeric(78, 0) not null check (amount_atomic > 0),
    created_at timestamp with time zone not null,
    foreign key (journal_id, asset_id) references ledger_journal (id, asset_id),
    foreign key (journal_id, asset_id, merchant_id)
        references ledger_journal (id, asset_id, merchant_id),
    check (
        (account_type = 'ASSET_CLEARING' and merchant_id is null)
        or (account_type <> 'ASSET_CLEARING' and merchant_id is not null)
    )
);

create index ledger_entry_merchant_asset_account_idx
    on ledger_entry (merchant_id, asset_id, account_type);

create function assert_balanced_ledger_journal() returns trigger language plpgsql as $$
declare
    checked_journal_id uuid := coalesce(new.journal_id, old.journal_id);
    debit_total numeric(78, 0);
    credit_total numeric(78, 0);
    entry_count bigint;
begin
    select count(*),
           coalesce(sum(amount_atomic) filter (where direction = 'DEBIT'), 0),
           coalesce(sum(amount_atomic) filter (where direction = 'CREDIT'), 0)
      into entry_count, debit_total, credit_total
      from ledger_entry
     where journal_id = checked_journal_id;
    if entry_count < 2 or debit_total <= 0 or debit_total <> credit_total then
        raise exception 'ledger journal % is not balanced', checked_journal_id;
    end if;
    return null;
end;
$$;

create constraint trigger ledger_journal_balance_trigger
after insert or update or delete on ledger_entry
deferrable initially deferred
for each row execute function assert_balanced_ledger_journal();

create table erc20_deposit (
    id uuid primary key,
    business_key varchar(255) not null unique,
    merchant_id varchar(128) not null,
    wallet_reference varchar(128) not null,
    asset_id uuid not null references asset_registry (id),
    chain_id bigint not null check (chain_id > 0),
    tx_hash varchar(66) not null check (tx_hash ~ '^0x[0-9a-f]{64}$'),
    log_index numeric(78, 0) not null check (log_index >= 0),
    sender_address varchar(42) not null check (sender_address ~ '^0x[0-9a-f]{40}$'),
    recipient_address varchar(42) not null check (recipient_address ~ '^0x[0-9a-f]{40}$'),
    amount_atomic numeric(78, 0) not null check (amount_atomic > 0),
    block_number numeric(78, 0) not null check (block_number >= 0),
    block_hash varchar(66) not null check (block_hash ~ '^0x[0-9a-f]{64}$'),
    status varchar(48) not null
        check (status in ('DETECTED', 'CONFIRMING', 'CREDITED', 'REVERSED',
                          'RECONCILIATION_REQUIRED')),
    credit_journal_id uuid references ledger_journal (id),
    reversal_journal_id uuid references ledger_journal (id),
    detected_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    unique (chain_id, tx_hash, log_index),
    check (
        (status in ('DETECTED', 'CONFIRMING')
            and credit_journal_id is null and reversal_journal_id is null)
        or (status = 'CREDITED'
            and credit_journal_id is not null and reversal_journal_id is null)
        or (status = 'REVERSED'
            and ((credit_journal_id is null and reversal_journal_id is null)
                 or (credit_journal_id is not null and reversal_journal_id is not null)))
        or status = 'RECONCILIATION_REQUIRED'
    )
);

create index erc20_deposit_merchant_detected_idx
    on erc20_deposit (merchant_id, detected_at desc);

create index erc20_deposit_pending_finality_idx
    on erc20_deposit (chain_id, block_number)
    where status in ('DETECTED', 'CONFIRMING');

create index erc20_deposit_block_hash_idx
    on erc20_deposit (chain_id, block_hash);
