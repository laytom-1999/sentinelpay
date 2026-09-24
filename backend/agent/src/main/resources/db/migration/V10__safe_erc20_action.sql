create table safe_action_budget (
    merchant_id varchar(128) not null,
    token_address varchar(42) not null,
    policy_version varchar(120) not null,
    reserved_amount_atomic numeric(78, 0) not null check (reserved_amount_atomic >= 0),
    primary key (merchant_id, token_address, policy_version)
);

create table safe_erc20_action (
    id uuid primary key,
    merchant_id varchar(128) not null,
    idempotency_key varchar(128) not null,
    request_hash char(64) not null,
    token_address varchar(42) not null,
    amount_atomic numeric(78, 0) not null check (amount_atomic > 0),
    policy_version varchar(120) not null,
    status varchar(40) not null check (
        status in ('BUILDING', 'PENDING_APPROVAL', 'APPROVED', 'EXECUTING', 'EXECUTED',
                   'REJECTED', 'EXPIRED', 'FAILED')),
    approval_payload_hash char(64),
    execution_token uuid,
    execution_lease_until timestamp with time zone,
    action_json jsonb not null,
    version bigint not null check (version >= 0),
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    unique (merchant_id, idempotency_key)
);

create index safe_erc20_action_merchant_created_idx
    on safe_erc20_action (merchant_id, created_at desc);

create index safe_erc20_action_status_lease_idx
    on safe_erc20_action (status, execution_lease_until);
