-- Session W2: trip report pages with photos (Pro), at share.ridgelinegps.com/h/<id>.
--
-- The report itself (the line, numbers, timeline and up to 10 photos) is stored in the `ridgeline-reports` R2
-- bucket by the share Worker, under reports/<id>/. This table is the index: whose it is, whether it's hidden,
-- and what's left to delete. A page stays up until its owner deletes it (from the app, or by deleting the
-- account, which cascades here). Deleting a row leaves its id in trip_report_purges, and the Worker deletes
-- the files within the hour; until then the page already answers "not found", because the Worker asks
-- trip_report_visible first.
--
-- Anyone can report a problem with a page. The Worker passes a hash of the reporter's address (never the
-- address); three different reporters hide the page until the owner of the service looks at it, and each
-- report queues an email to support (send-alerts sends it).
--
-- The Worker's own calls (flags and purges) carry a key that only it and the vault know, so they can be
-- granted to anon without anyone else being able to make them. The owner sets it once (supabase/README.md):
--   select vault.create_secret('<random>', 'ridgeline_reports_worker_key');
-- and the same value as the Worker secret REPORTS_KEY.

create table public.trip_reports (
  id text primary key check (id ~ '^[A-Za-z0-9_-]{16}$'),
  user_id uuid not null default auth.uid() references auth.users on delete cascade,
  title text not null check (char_length(title) between 1 and 120),
  -- Which hike it came from, so the app can list a hike's pages on any of the owner's phones.
  hike_started_at timestamptz,
  photo_count integer not null default 0 check (photo_count between 0 and 10),
  bytes bigint not null default 0 check (bytes between 0 and 31457280),
  created_at timestamptz not null default now(),
  flags integer not null default 0,
  hidden boolean not null default false
);
create index trip_reports_user on public.trip_reports (user_id, created_at desc);

alter table public.trip_reports enable row level security;
revoke all on public.trip_reports from anon, authenticated;
grant select (id, title, hike_started_at, photo_count, bytes, created_at, hidden), delete on public.trip_reports to authenticated;
create policy "Users read their own trip reports" on public.trip_reports
  for select to authenticated using ((select auth.uid()) = user_id);
create policy "Users delete their own trip reports" on public.trip_reports
  for delete to authenticated using ((select auth.uid()) = user_id);

-- Ids whose files are still in R2. Filled by the trigger below, emptied by the Worker.
create table public.trip_report_purges (
  id text primary key,
  queued_at timestamptz not null default now()
);
alter table public.trip_report_purges enable row level security;
revoke all on public.trip_report_purges from anon, authenticated;

create function public.trip_reports_queue_purge() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  insert into public.trip_report_purges (id) values (old.id) on conflict (id) do nothing;
  return old;
end;
$$;
create trigger trip_reports_queue_purge after delete on public.trip_reports
  for each row execute function public.trip_reports_queue_purge();

create table public.trip_report_flags (
  report_id text not null references public.trip_reports on delete cascade,
  -- SHA-256 of the reporter's address and the Worker's key: tells reporters apart without keeping who.
  reporter text not null check (reporter ~ '^[0-9a-f]{64}$'),
  reason text not null check (reason in ('wrong', 'offensive', 'spam', 'private')),
  flagged_at timestamptz not null default now(),
  claimed_until timestamptz,
  emailed_at timestamptz,
  primary key (report_id, reporter)
);
create index trip_report_flags_reporter on public.trip_report_flags (reporter, flagged_at);
create index trip_report_flags_unsent on public.trip_report_flags (flagged_at) where emailed_at is null;
alter table public.trip_report_flags enable row level security;
revoke all on public.trip_report_flags from anon, authenticated;

-- --- The owner's side ------------------------------------------------------------------------------------

-- Called by the Worker with the hiker's own token, before it stores anything. Pro only; 20 a day and 500 in
-- all, so a lost phone or a bug can't fill the bucket.
create function public.create_trip_report(
  report_id text, title text, hike_started_at timestamptz, photo_count integer, bytes bigint
) returns text
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := auth.uid();
begin
  if me is null then raise sqlstate '42501' using message = 'Sign in first'; end if;
  if not exists (select 1 from public.entitlements e where e.user_id = me and e.pro_until > now()) then
    raise sqlstate '42501' using message = 'Trip report pages need Pro';
  end if;
  if (select count(*) from public.trip_reports r where r.user_id = me and r.created_at > now() - interval '1 day') >= 20 then
    raise sqlstate '54000' using message = 'Too many trip reports today';
  end if;
  if (select count(*) from public.trip_reports r where r.user_id = me) >= 500 then
    raise sqlstate '54000' using message = 'Too many trip reports';
  end if;
  insert into public.trip_reports (id, user_id, title, hike_started_at, photo_count, bytes)
  values (report_id, me, left(btrim(title), 120), hike_started_at, photo_count, bytes);
  return report_id;
end;
$$;
revoke all on function public.create_trip_report from public, anon;
grant execute on function public.create_trip_report to authenticated;

-- --- The public page's side ------------------------------------------------------------------------------

-- Is there a page to show? Nothing else about the report, and nothing about whose it is.
create function public.trip_report_visible(report_id text) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from public.trip_reports r where r.id = report_id and not r.hidden);
$$;
revoke all on function public.trip_report_visible from public;
grant execute on function public.trip_report_visible to anon, authenticated;

-- --- The Worker's side (keyed) ---------------------------------------------------------------------------

create function public.trip_reports_worker_key_ok(worker_key text) returns boolean
language sql stable security definer set search_path = '' as $$
  select coalesce(worker_key is not null and char_length(worker_key) >= 32 and worker_key = (
    select s.decrypted_secret from vault.decrypted_secrets s where s.name = 'ridgeline_reports_worker_key' limit 1
  ), false);
$$;
revoke all on function public.trip_reports_worker_key_ok from public, anon, authenticated;

-- A problem reported on a page. Returns true once the page is hidden. One flag per reporter per page, and
-- at most 20 a day from one reporter (more are ignored, quietly).
create function public.flag_trip_report(worker_key text, report_id text, reporter text, reason text) returns boolean
language plpgsql security definer set search_path = '' as $$
declare
  added integer;
  now_hidden boolean;
begin
  if not public.trip_reports_worker_key_ok(worker_key) then raise sqlstate '42501' using message = 'Not allowed'; end if;
  if reason not in ('wrong', 'offensive', 'spam', 'private') then raise sqlstate '22023' using message = 'Unknown reason'; end if;
  if reporter !~ '^[0-9a-f]{64}$' then raise sqlstate '22023' using message = 'Bad reporter'; end if;
  if not exists (select 1 from public.trip_reports r where r.id = report_id) then
    raise sqlstate 'P0002' using message = 'No such report';
  end if;
  if (select count(*) from public.trip_report_flags f where f.reporter = flag_trip_report.reporter
      and f.flagged_at > now() - interval '1 day') >= 20 then
    return false;
  end if;
  insert into public.trip_report_flags (report_id, reporter, reason) values (report_id, reporter, reason)
  on conflict do nothing;
  get diagnostics added = row_count;
  if added > 0 then
    update public.trip_reports r set flags = r.flags + 1, hidden = r.hidden or r.flags + 1 >= 3 where r.id = report_id;
  end if;
  select r.hidden into now_hidden from public.trip_reports r where r.id = report_id;
  return coalesce(now_hidden, false);
end;
$$;
revoke all on function public.flag_trip_report from public;
grant execute on function public.flag_trip_report to anon, authenticated;

-- Up to [max_items] ids whose files the Worker should delete from R2.
create function public.trip_report_purges_due(worker_key text, max_items integer default 100) returns setof text
language plpgsql security definer set search_path = '' as $$
begin
  if not public.trip_reports_worker_key_ok(worker_key) then raise sqlstate '42501' using message = 'Not allowed'; end if;
  return query select p.id from public.trip_report_purges p order by p.queued_at limit least(max_items, 500);
end;
$$;

-- The Worker deleted these ids' files.
create function public.trip_report_purged(worker_key text, ids text[]) returns void
language plpgsql security definer set search_path = '' as $$
begin
  if not public.trip_reports_worker_key_ok(worker_key) then raise sqlstate '42501' using message = 'Not allowed'; end if;
  delete from public.trip_report_purges p where p.id = any(ids);
end;
$$;
revoke all on function public.trip_report_purges_due, public.trip_report_purged from public;
grant execute on function public.trip_report_purges_due, public.trip_report_purged to anon, authenticated;

-- --- Emails to support (send-alerts) ---------------------------------------------------------------------

-- Claims up to [max_items] flags not yet emailed, for two minutes, with what support needs to look.
create function public.claim_flag_emails(max_items integer default 20)
  returns table (report_id text, reporter_short text, reason text, flagged_at timestamptz, title text, flags integer, hidden boolean)
  language sql security definer set search_path = ''
as $$
  with claimed as (
    update public.trip_report_flags f set claimed_until = now() + interval '2 minutes'
    where (f.report_id, f.reporter) in (
      select g.report_id, g.reporter from public.trip_report_flags g
      where g.emailed_at is null and (g.claimed_until is null or g.claimed_until < now())
      order by g.flagged_at limit max_items
      for update skip locked
    )
    returning f.*
  )
  select c.report_id, left(c.reporter, 8), c.reason, c.flagged_at, r.title, r.flags, r.hidden
  from claimed c join public.trip_reports r on r.id = c.report_id;
$$;

create function public.done_flag_email(report_id text, reporter_short text) returns void
language sql security definer set search_path = '' as $$
  update public.trip_report_flags f set emailed_at = now()
  where f.report_id = done_flag_email.report_id and left(f.reporter, 8) = reporter_short;
$$;
revoke all on function public.claim_flag_emails, public.done_flag_email from public, anon, authenticated;
grant execute on function public.claim_flag_emails, public.done_flag_email to service_role;
