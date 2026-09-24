alter table approval_request
    add column expires_at timestamp with time zone;

update approval_request
   set expires_at = created_at + interval '15 minutes'
 where expires_at is null;

alter table approval_request
    alter column expires_at set not null,
    add constraint approval_request_expiry_after_creation_check
        check (expires_at > created_at);

create index approval_request_pending_expiry_idx
    on approval_request (expires_at, id)
    where status = 'PENDING_APPROVAL';
