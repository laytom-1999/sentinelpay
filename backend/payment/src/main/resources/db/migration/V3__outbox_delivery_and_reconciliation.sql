-- Outbox delivery ledger and reconciliation evidence. Outbox rows themselves live in V1.

create table processed_event (
    event_id uuid primary key,
    outcome varchar(48) not null,
    processed_at timestamp with time zone not null default current_timestamp
);

create index processed_event_outcome_idx on processed_event (outcome);

create table reconciliation_case (
    id uuid primary key,
    payment_id uuid not null references payment_intent (id),
    merchant_id varchar(128) not null,
    reason varchar(64) not null,
    status varchar(32) not null,
    evidence varchar(512) not null,
    opened_by varchar(128) not null,
    opened_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);

create index reconciliation_case_merchant_status_idx
    on reconciliation_case (merchant_id, status, opened_at desc);

-- At most one non-resolved case per payment: opening a duplicate case must fail, not stack.
create unique index reconciliation_case_open_payment_idx
    on reconciliation_case (payment_id)
    where status <> 'RESOLVED';

create table reconciliation_action (
    id uuid primary key,
    case_id uuid not null references reconciliation_case (id),
    action varchar(32) not null,
    operator_id varchar(128) not null,
    note varchar(512),
    occurred_at timestamp with time zone not null
);

create index reconciliation_action_case_order_idx
    on reconciliation_action (case_id, occurred_at, id);
