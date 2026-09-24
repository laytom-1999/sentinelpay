-- Restart-safe chain-indexing evidence. Existing V1 chain_event rows are canonical by default.

alter table chain_event
    add column canonical boolean not null default true;

create index chain_event_chain_canonical_block_idx
    on chain_event (chain_id, canonical, block_number, log_index);

create table chain_block (
    chain_id bigint not null check (chain_id > 0),
    block_number numeric(78, 0) not null check (block_number >= 0),
    block_hash varchar(66) not null,
    parent_hash varchar(66) not null,
    canonical boolean not null,
    observed_at timestamp with time zone not null default current_timestamp,
    primary key (chain_id, block_number, block_hash)
);

create unique index chain_block_one_canonical_height_idx
    on chain_block (chain_id, block_number)
    where canonical;

create index chain_block_chain_hash_idx
    on chain_block (chain_id, block_hash);

create table block_cursor (
    chain_id bigint primary key check (chain_id > 0),
    next_block numeric(78, 0) not null check (next_block >= 0),
    last_processed_block_number numeric(78, 0),
    last_block_hash varchar(66),
    last_parent_hash varchar(66),
    updated_at timestamp with time zone not null default current_timestamp,
    check (
        (next_block = 0
            and last_processed_block_number is null
            and last_block_hash is null
            and last_parent_hash is null)
        or
        (next_block = last_processed_block_number + 1
            and last_block_hash is not null
            and last_parent_hash is not null)
    )
);
