-- Durable outbox claims and ordering cursors used by the Redpanda delivery workers.

alter table outbox_event
    add column claimed_at timestamp with time zone,
    add column payload_canonical text;

update outbox_event
   set payload_canonical = payload::text;

alter table outbox_event
    alter column payload_canonical set not null;

create index outbox_event_claimable_idx
    on outbox_event (created_at, id)
    where published_at is null;

create table event_order_cursor (
    aggregate_id uuid primary key,
    newest_occurred_at timestamp with time zone not null
);

create table event_delivery_audit (
    id bigint generated always as identity primary key,
    event_id uuid not null,
    outcome varchar(48) not null,
    occurred_at timestamp with time zone not null default current_timestamp
);

create index event_delivery_audit_outcome_idx
    on event_delivery_audit (outcome, occurred_at);
