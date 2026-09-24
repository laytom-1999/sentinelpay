-- Plan 17: durable operation/attempt evidence and cross-process signer nonce ownership.

create table transaction_operation (
    id uuid primary key,
    aggregate_type varchar(64) not null,
    aggregate_id uuid not null,
    merchant_id varchar(128) not null,
    operation_type varchar(64) not null,
    chain_id bigint not null check (chain_id > 0),
    signer_address varchar(42) not null,
    target_address varchar(42) not null,
    value_wei numeric(78, 0) not null check (value_wei >= 0),
    calldata text not null,
    intent_hash varchar(66) not null,
    status varchar(48) not null,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    unique (aggregate_type, aggregate_id, operation_type)
);

create index transaction_operation_merchant_updated_idx
    on transaction_operation (merchant_id, updated_at desc);

create table signer_nonce_state (
    chain_id bigint not null check (chain_id > 0),
    signer_address varchar(42) not null,
    next_nonce numeric(78, 0) not null check (next_nonce >= 0),
    updated_at timestamp with time zone not null,
    primary key (chain_id, signer_address)
);

create table nonce_reservation (
    id uuid primary key,
    operation_id uuid not null references transaction_operation (id),
    chain_id bigint not null check (chain_id > 0),
    signer_address varchar(42) not null,
    nonce numeric(78, 0) not null check (nonce >= 0),
    created_at timestamp with time zone not null,
    unique (operation_id),
    unique (chain_id, signer_address, nonce)
);

create table transaction_attempt (
    id uuid primary key,
    operation_id uuid not null references transaction_operation (id),
    sequence integer not null check (sequence > 0),
    nonce_reservation_id uuid not null references nonce_reservation (id),
    nonce numeric(78, 0) not null check (nonce >= 0),
    status varchar(48) not null,
    unsigned_payload_hash varchar(66) not null,
    raw_transaction text,
    signed_payload_hash varchar(66),
    tx_hash varchar(66),
    gas_limit numeric(78, 0) not null check (gas_limit > 0),
    max_priority_fee_per_gas numeric(78, 0) not null check (max_priority_fee_per_gas >= 0),
    max_fee_per_gas numeric(78, 0) not null check (max_fee_per_gas > 0),
    replaces_attempt_id uuid references transaction_attempt (id),
    provider_host varchar(255),
    failure_code varchar(128),
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    unique (operation_id, sequence)
);

create unique index transaction_attempt_tx_hash_idx
    on transaction_attempt (tx_hash)
    where tx_hash is not null;

create index transaction_attempt_operation_status_idx
    on transaction_attempt (operation_id, status, sequence desc);
