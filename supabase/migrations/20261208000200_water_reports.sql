-- Session 23F: community water reports, "flowing", "low" or "dry", at springs and taps.
--
-- A signed-in hiker reports what they saw at a water source, with an optional note. A report made from a
-- Water dry field marker after a hike keeps the marker's time (observed_at), not the time it was sent.
-- Anyone (signed in or not) reads reports from the last 30 days through water_reports_in_area(), which never
-- returns who sent one. Signed-in hikers can flag a report; 3 flags hide it, as with hazards. Reports are
-- deleted 60 days after they were seen (daily), and with their account.

create table public.water_reports (
  -- Made on the phone, so a report taken offline keeps its ID when it's sent later.
  id uuid primary key,
  user_id uuid not null default auth.uid() references auth.users on delete cascade,
  -- The mapped source (an OpenStreetMap ID from the trail files), when the report is about one.
  poi_id text check (poi_id is null or char_length(poi_id) <= 32),
  lat double precision not null check (lat between -90 and 90),
  lon double precision not null check (lon between -180 and 180),
  status text not null check (status in ('flowing', 'low', 'dry')),
  note text not null default '' check (char_length(note) <= 300),
  observed_at timestamptz not null,
  reported_at timestamptz not null default now(),
  flags integer not null default 0,
  hidden boolean not null default false,
  -- Seen within the last 30 days, and not in the future (a few minutes' clock slack).
  constraint water_reports_seen check (observed_at <= reported_at + interval '10 minutes' and observed_at > reported_at - interval '30 days')
);
create index water_reports_where on public.water_reports (lat, lon) where not hidden;
create index water_reports_observed on public.water_reports (observed_at);
create index water_reports_user on public.water_reports (user_id, reported_at);

alter table public.water_reports enable row level security;
revoke all on public.water_reports from anon, authenticated;
grant select, delete on public.water_reports to authenticated;
grant insert (id, poi_id, lat, lon, status, note, observed_at) on public.water_reports to authenticated;
create policy "Users read their own water reports" on public.water_reports
  for select to authenticated using ((select auth.uid()) = user_id);
create policy "Users report water as themselves" on public.water_reports
  for insert to authenticated with check ((select auth.uid()) = user_id);
create policy "Users take down their own water reports" on public.water_reports
  for delete to authenticated using ((select auth.uid()) = user_id);

-- At most 30 reports a day per account (a long day passes a lot of water). PT429 answers HTTP 429.
create function public.limit_water_reports() returns trigger
  language plpgsql set search_path = '' as $$
begin
  if (select count(*) from public.water_reports
      where user_id = new.user_id and reported_at > now() - interval '1 day') >= 30 then
    raise sqlstate 'PT429' using message = 'Too many water reports today';
  end if;
  new.reported_at := now();
  return new;
end;
$$;
create trigger limit_water_reports before insert on public.water_reports
  for each row execute function public.limit_water_reports();

-- --- Reading -------------------------------------------------------------------------------------------

-- Reports seen in the last 30 days in a box (at most 500, newest seen first), with whether each is the caller's.
create function public.water_reports_in_area(south double precision, west double precision, north double precision, east double precision)
returns table (
  id uuid, poi_id text, lat double precision, lon double precision, status text, note text,
  observed_at timestamptz, reported_at timestamptz, mine boolean
)
language sql stable security definer set search_path = '' as $$
  select w.id, w.poi_id, w.lat, w.lon, w.status, w.note, w.observed_at, w.reported_at, w.user_id = auth.uid()
  from public.water_reports w
  where not w.hidden and w.observed_at > now() - interval '30 days'
    and w.lat between south and north and w.lon between west and east
    and north - south <= 5 and east - west <= 5
  order by w.observed_at desc
  limit 500;
$$;
revoke all on function public.water_reports_in_area from public;
grant execute on function public.water_reports_in_area to anon, authenticated;

-- --- Flagging ------------------------------------------------------------------------------------------

create table public.water_report_flags (
  report_id uuid not null references public.water_reports on delete cascade,
  user_id uuid not null references auth.users on delete cascade,
  reason text not null check (reason in ('wrong', 'offensive', 'spam', 'private')),
  flagged_at timestamptz not null default now(),
  primary key (report_id, user_id)
);
create index water_report_flags_user on public.water_report_flags (user_id);
alter table public.water_report_flags enable row level security;
revoke all on public.water_report_flags from anon, authenticated;

-- Hidden at once after 3 flags; flagged reports can be looked at in the SQL editor (README).
create function public.flag_water_report(report uuid, reason text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := auth.uid();
begin
  if me is null then raise sqlstate '42501' using message = 'Sign in first'; end if;
  if reason not in ('wrong', 'offensive', 'spam', 'private') then raise sqlstate '22023' using message = 'Unknown reason'; end if;
  if not exists (select 1 from public.water_reports w where w.id = report) then
    raise sqlstate 'P0002' using message = 'No such report';
  end if;
  insert into public.water_report_flags (report_id, user_id, reason) values (report, me, reason)
  on conflict (report_id, user_id) do update set reason = excluded.reason, flagged_at = now();
  update public.water_reports w set flags = (select count(*) from public.water_report_flags f where f.report_id = report)
  where w.id = report;
  update public.water_reports w set hidden = true where w.id = report and w.flags >= 3;
end;
$$;
revoke all on function public.flag_water_report from public, anon;
grant execute on function public.flag_water_report to authenticated;

-- --- Clean-up ------------------------------------------------------------------------------------------

create function public.purge_old_water_reports() returns integer
language sql security definer set search_path = '' as $$
  with gone as (delete from public.water_reports where observed_at < now() - interval '60 days' returning 1)
  select count(*)::integer from gone;
$$;
revoke all on function public.purge_old_water_reports from public, anon, authenticated;
select cron.schedule('ridgeline-purge-water-reports', '41 3 * * *', $$ select public.purge_old_water_reports(); $$);
