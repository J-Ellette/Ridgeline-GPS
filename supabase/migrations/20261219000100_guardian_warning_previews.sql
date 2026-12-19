-- X8G rehearsal only. A row records work for the private matcher, never device delivery.
-- Keep an owner/report key until the original warning can no longer enter the queue.
create table guardian_private.warning_previews (
    user_id uuid not null references auth.users(id) on delete cascade,
    report_id text not null check (length(report_id) between 1 and 1024),
    deadline timestamptz not null,
    place_ids uuid[] not null,
    reviewed_at timestamptz,
    primary key (user_id, report_id),
    check ((reviewed_at is null and cardinality(place_ids) > 0) or
           (reviewed_at is not null and cardinality(place_ids) = 0))
);
alter table guardian_private.warning_previews enable row level security;
revoke all on guardian_private.warning_previews from public, anon, authenticated, service_role;
create index warning_preview_expiry on guardian_private.warning_previews(deadline);
