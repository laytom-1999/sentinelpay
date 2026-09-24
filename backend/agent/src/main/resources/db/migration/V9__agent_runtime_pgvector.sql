create extension if not exists vector;

create table agent_knowledge_chunk (
    id varchar(240) primary key,
    document_id varchar(240) not null,
    source varchar(500) not null,
    merchant_id varchar(128),
    content text not null,
    embedding vector(256) not null,
    indexed_at timestamp with time zone not null
);

create index agent_knowledge_chunk_merchant_document_idx
    on agent_knowledge_chunk (merchant_id, document_id);

create index agent_knowledge_chunk_embedding_hnsw_idx
    on agent_knowledge_chunk using hnsw (embedding vector_cosine_ops);

create table agent_audit_log (
    id uuid primary key,
    conversation_id varchar(240) not null,
    merchant_id varchar(128) not null,
    actor_id varchar(128) not null,
    provider_name varchar(120) not null,
    model_name varchar(240) not null,
    prompt_version varchar(120) not null,
    question_digest varchar(240) not null,
    tool_calls jsonb not null,
    retrieval_references jsonb not null,
    outcome varchar(80) not null,
    duration_ms bigint not null check (duration_ms >= 0),
    estimated_tokens bigint not null check (estimated_tokens >= 0),
    prompt_tokens integer,
    completion_tokens integer,
    total_tokens integer,
    trace_id varchar(128) not null,
    occurred_at timestamp with time zone not null
);

create index agent_audit_log_merchant_occurred_idx
    on agent_audit_log (merchant_id, occurred_at desc);

alter table approval_request
    add column reason text not null default 'Legacy approval request',
    add column decided_at timestamp with time zone,
    add column decided_by varchar(128),
    add column decision_note text;

alter table approval_request alter column reason drop default;

create unique index approval_request_one_pending_target_idx
    on approval_request (target_type, target_id, action_type)
    where status = 'PENDING_APPROVAL';
