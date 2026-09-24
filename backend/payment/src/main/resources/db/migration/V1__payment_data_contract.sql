-- SentinelPay MVP data contract. All timestamps are UTC timestamptz values.

create table payment_intent (
    id uuid primary key,
    merchant_id varchar(128) not null,
    idempotency_key varchar(128) not null,
    request_hash char(64) not null,
    chain_id bigint not null check (chain_id > 0),
    token_address varchar(42) not null,
    token_decimals smallint not null check (token_decimals between 0 and 255),
    amount_atomic numeric(78, 0) not null check (amount_atomic >= 0),
    recipient_address varchar(42) not null,
    status varchar(48) not null,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    unique (merchant_id, idempotency_key)
);

create index payment_intent_merchant_created_idx on payment_intent (merchant_id, created_at desc);
create index payment_intent_status_idx on payment_intent (status);

create table chain_transaction (
    id uuid primary key,
    payment_id uuid not null references payment_intent (id),
    chain_id bigint not null check (chain_id > 0),
    tx_hash varchar(66) not null,
    signer_address varchar(42) not null,
    nonce numeric(78, 0) not null check (nonce >= 0),
    status varchar(48) not null,
    created_at timestamp with time zone not null,
    unique (chain_id, tx_hash),
    unique (chain_id, signer_address, nonce, tx_hash)
);

create index chain_transaction_payment_idx on chain_transaction (payment_id);

create table payment_timeline_event (
    id uuid primary key,
    payment_id uuid not null references payment_intent (id),
    type varchar(80) not null,
    occurred_at timestamp with time zone not null,
    actor_type varchar(48) not null,
    evidence_ref varchar(512),
    payload_version integer not null check (payload_version > 0),
    payload jsonb not null
);

create index payment_timeline_event_payment_order_idx
    on payment_timeline_event (payment_id, occurred_at, id);

create table chain_event (
    id uuid primary key,
    chain_id bigint not null check (chain_id > 0),
    tx_hash varchar(66) not null,
    log_index numeric(78, 0) not null check (log_index >= 0),
    block_number numeric(78, 0) not null check (block_number >= 0),
    block_hash varchar(66) not null,
    event_type varchar(120) not null,
    payload_version integer not null check (payload_version > 0),
    payload jsonb not null,
    unique (chain_id, tx_hash, log_index)
);

create table outbox_event (
    id uuid primary key,
    aggregate_type varchar(80) not null,
    aggregate_id uuid not null,
    event_type varchar(160) not null,
    schema_version integer not null check (schema_version > 0),
    payload jsonb not null,
    created_at timestamp with time zone not null,
    published_at timestamp with time zone
);

create index outbox_event_unpublished_idx on outbox_event (published_at, created_at);

create table approval_request (
    id uuid primary key,
    merchant_id varchar(128) not null,
    target_type varchar(80) not null,
    target_id uuid not null,
    action_type varchar(80) not null,
    status varchar(48) not null,
    requested_by varchar(128) not null,
    created_at timestamp with time zone not null
);

create index approval_request_merchant_status_created_idx
    on approval_request (merchant_id, status, created_at desc);
