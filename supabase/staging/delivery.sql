-- Isolated staging only. The ledger is not a device receipt or a live-send switch.
create table if not exists guardian_private.warning_deliveries (
    user_id uuid not null references auth.users(id) on delete cascade,
    report_id text not null check (length(report_id) between 1 and 1024),
    deadline timestamptz not null,
    state text not null check (state in ('pending','sending','retry','accepted','failed','expired','cancelled')),
    attempts integer not null default 0 check (attempts >= 0),
    attempt_id uuid,
    next_attempt_at timestamptz not null default clock_timestamp(),
    lease_until timestamptz,
    last_status integer,
    last_outcome text check (last_outcome in ('accepted','retry','rejected','ambiguous','expired','cancelled')),
    place_ids uuid[] not null default '{}',
    provider_id text check (provider_id is null or length(provider_id) between 1 and 256),
    accepted_at timestamptz,
    primary key (user_id,report_id),
    check ((state='sending' and attempt_id is not null and lease_until is not null) or
           (state<>'sending' and attempt_id is null and lease_until is null)),
    check ((state='accepted' and accepted_at is not null and provider_id is not null) or
           (state<>'accepted' and accepted_at is null and provider_id is null))
);
alter table guardian_private.warning_deliveries add column if not exists place_ids uuid[] not null default '{}';
alter table guardian_private.warning_deliveries drop constraint if exists warning_deliveries_state_check;
alter table guardian_private.warning_deliveries add constraint warning_deliveries_state_check check (state in ('pending','sending','retry','accepted','failed','expired','cancelled'));
alter table guardian_private.warning_deliveries drop constraint if exists warning_deliveries_last_outcome_check;
alter table guardian_private.warning_deliveries add constraint warning_deliveries_last_outcome_check check (last_outcome in ('accepted','retry','rejected','ambiguous','expired','cancelled'));
alter table guardian_private.warning_deliveries enable row level security;
revoke all on guardian_private.warning_deliveries from public, anon, authenticated, service_role;
grant select,insert,update,delete on guardian_private.warning_deliveries to guardian_preview_stage;
drop policy if exists stage_delivery_read on guardian_private.warning_deliveries;
drop policy if exists stage_delivery_insert on guardian_private.warning_deliveries;
drop policy if exists stage_delivery_update on guardian_private.warning_deliveries;
drop policy if exists stage_delivery_delete on guardian_private.warning_deliveries;
create policy stage_delivery_read on guardian_private.warning_deliveries for select to guardian_preview_stage using (true);
create policy stage_delivery_insert on guardian_private.warning_deliveries for insert to guardian_preview_stage with check (state='pending' and attempts=0);
create policy stage_delivery_update on guardian_private.warning_deliveries for update to guardian_preview_stage using (true) with check (true);
create policy stage_delivery_delete on guardian_private.warning_deliveries for delete to guardian_preview_stage using (deadline<=clock_timestamp()-interval '1 day');
create index if not exists warning_delivery_due on guardian_private.warning_deliveries(next_attempt_at) where state in ('pending','retry','sending');

alter table guardian_private.warning_deliveries add column if not exists receipt_at timestamptz;
alter table guardian_private.warning_deliveries add column if not exists receipt_key uuid not null default gen_random_uuid();

-- Owner-scoped endpoint for a signed-in staging client; provider acceptance is not receipt.
create or replace function public.guardian_delivery_acknowledge(report text, receipt_key text) returns boolean
language plpgsql security definer set search_path = '' as $$
declare
  owner uuid := auth.uid();
begin
  if owner is null or report is null or length(report) not between 1 and 1024 or
     receipt_key is null or receipt_key !~ '^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$' then return false; end if;
  update guardian_private.warning_deliveries d set receipt_at=coalesce(d.receipt_at,clock_timestamp())
    where d.user_id=owner and d.report_id=report and d.receipt_key=guardian_delivery_acknowledge.receipt_key::uuid
      and d.state='accepted' and d.deadline>clock_timestamp();
  return found;
end;
$$;
revoke all on function public.guardian_delivery_acknowledge(text,text) from public, anon;
grant execute on function public.guardian_delivery_acknowledge(text,text) to authenticated;
