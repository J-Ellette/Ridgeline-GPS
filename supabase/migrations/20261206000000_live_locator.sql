-- Session 22: Live Locator.
--
-- A hiker's trip plan (free): route, trailhead, return time and what the trusted contact should do. The
-- contact opens it with a private link. If the hiker hasn't checked in by the return time plus their grace
-- period, the contact gets an email. A live track (Pro) adds the hiker's positions to the same page.
--
-- Everything about a plan is deleted 7 days after its return time. The contact's email address is never
-- shown on the shared page.

create extension if not exists pgcrypto with schema extensions;

-- --- Pro, checked on the server too -------------------------------------------------------------------

-- Who has Pro, until when. Written only with the service role: by hand for testers now, and by Play
-- Billing's purchase check (Session 27) later.
create table public.entitlements (
  user_id uuid primary key references auth.users on delete cascade,
  pro_until timestamptz not null,
  source text not null default 'manual' check (source in ('manual', 'play')),
  updated_at timestamptz not null default now()
);
alter table public.entitlements enable row level security;
-- Supabase grants every table to every API role by default: start from nothing, grant what's needed.
revoke all on public.entitlements from anon, authenticated;
grant select on public.entitlements to authenticated;
create policy "Users read their own entitlement" on public.entitlements
  for select to authenticated using ((select auth.uid()) = user_id);

-- Whether the signed-in user has Pro now. Only ever about themselves.
create function public.is_pro() returns boolean
  language sql stable security definer set search_path = ''
as $$
  select exists (select 1 from public.entitlements e where e.user_id = auth.uid() and e.pro_until > now());
$$;
revoke execute on function public.is_pro from public, anon;
grant execute on function public.is_pro to authenticated;

-- --- Trip plans ---------------------------------------------------------------------------------------

create type public.plan_status as enum ('planned', 'back', 'cancelled');

create table public.trip_plans (
  id uuid primary key default gen_random_uuid(),
  owner_id uuid not null default auth.uid() references auth.users on delete cascade,
  -- The private link's secret: 144 random bits, URL-safe.
  link_token text not null unique
    default translate(encode(extensions.gen_random_bytes(18), 'base64'), '+/', '-_'),
  hiker_name text not null check (char_length(hiker_name) between 1 and 80),
  title text not null check (char_length(title) between 1 and 120),
  trailhead_name text check (char_length(trailhead_name) <= 120),
  trailhead_lat double precision not null check (trailhead_lat between -90 and 90),
  trailhead_lon double precision not null check (trailhead_lon between -180 and 180),
  -- The planned line as [[lon, lat], ...], simplified on the phone.
  route jsonb check (route is null or (jsonb_typeof(route) = 'array' and jsonb_array_length(route) <= 5000)),
  -- The place's time zone, so emails give times as the hiker and contact read them there.
  time_zone text not null default 'UTC' check (char_length(time_zone) <= 64),
  starts_at timestamptz not null,
  return_by timestamptz not null,
  alert_after_minutes integer not null default 60 check (alert_after_minutes between 0 and 1440),
  contact_name text not null check (char_length(contact_name) between 1 and 80),
  contact_email text check (contact_email is null or (char_length(contact_email) <= 254 and contact_email ~* '^[^@\s]+@[^@\s]+\.[^@\s]+$')),
  instructions text check (char_length(instructions) <= 2000),
  live boolean not null default false,
  status public.plan_status not null default 'planned',
  back_at timestamptz,
  alert_queued_at timestamptz,
  created_at timestamptz not null default now(),
  check (return_by > starts_at),
  check (return_by < starts_at + interval '30 days')
);
create index trip_plans_owner on public.trip_plans (owner_id);
create index trip_plans_due on public.trip_plans (return_by) where status = 'planned' and alert_queued_at is null;

alter table public.trip_plans enable row level security;
create policy "Hikers read their own plans" on public.trip_plans
  for select to authenticated using ((select auth.uid()) = owner_id);
-- A live track needs Pro.
create policy "Hikers create their own plans" on public.trip_plans
  for insert to authenticated
  with check ((select auth.uid()) = owner_id and (not live or public.is_pro()));
-- Changes go through the functions below (check in, extend, cancel, live on or off), never directly.
revoke all on public.trip_plans from anon, authenticated;
grant select on public.trip_plans to authenticated;
grant insert (hiker_name, title, trailhead_name, trailhead_lat, trailhead_lon, route, time_zone, starts_at,
  return_by, alert_after_minutes, contact_name, contact_email, instructions, live) on public.trip_plans to authenticated;

-- --- Positions (the live track) -----------------------------------------------------------------------

create table public.positions (
  plan_id uuid not null references public.trip_plans on delete cascade,
  -- When the phone recorded the fix, which can be long before it reached us.
  recorded_at timestamptz not null,
  lat double precision not null check (lat between -90 and 90),
  lon double precision not null check (lon between -180 and 180),
  accuracy_m real check (accuracy_m >= 0),
  received_at timestamptz not null default now(),
  primary key (plan_id, recorded_at)
);
alter table public.positions enable row level security;
create policy "Hikers read their own positions" on public.positions
  for select to authenticated
  using (exists (select 1 from public.trip_plans p where p.id = plan_id and p.owner_id = (select auth.uid())));
-- Only to a live plan of their own that's still out, with Pro, and not from the future.
create policy "Hikers add positions to their live plans" on public.positions
  for insert to authenticated
  with check (
    recorded_at <= now() + interval '5 minutes'
    and exists (
      select 1 from public.trip_plans p
      where p.id = plan_id and p.owner_id = (select auth.uid()) and p.live and p.status = 'planned'
        and recorded_at >= p.starts_at - interval '1 day'
    )
    and public.is_pro()
  );
revoke all on public.positions from anon, authenticated;
grant select on public.positions to authenticated;
grant insert (plan_id, recorded_at, lat, lon, accuracy_m) on public.positions to authenticated;

-- --- Emails to the contact ----------------------------------------------------------------------------

create table public.outbox (
  id bigint generated always as identity primary key,
  plan_id uuid not null references public.trip_plans on delete cascade,
  kind text not null check (kind in ('overdue', 'back', 'extended', 'cancelled')),
  created_at timestamptz not null default now(),
  sent_at timestamptz,
  attempts integer not null default 0,
  last_error text
);
create index outbox_pending on public.outbox (created_at) where sent_at is null;
-- Only the service role (the sending function) touches it.
alter table public.outbox enable row level security;
revoke all on public.outbox from anon, authenticated;

-- --- What the hiker can do to a plan ------------------------------------------------------------------

-- "I'm back". If the contact was already alerted, they're told.
create function public.check_in(plan uuid) returns void
  language plpgsql security definer set search_path = ''
as $$
declare p public.trip_plans;
begin
  update public.trip_plans set status = 'back', back_at = now()
    where id = plan and owner_id = auth.uid() and status = 'planned'
    returning * into p;
  if p.id is null then raise exception 'No open plan %', plan using errcode = 'P0002'; end if;
  if p.alert_queued_at is not null and p.contact_email is not null then
    insert into public.outbox (plan_id, kind) values (p.id, 'back');
  end if;
end;
$$;

-- A later return time. If the contact was already alerted, they're told, and a new alert can follow.
create function public.extend_plan(plan uuid, new_return_by timestamptz) returns void
  language plpgsql security definer set search_path = ''
as $$
declare p public.trip_plans;
begin
  if new_return_by <= now() then raise exception 'The new return time has passed' using errcode = '22023'; end if;
  select * into p from public.trip_plans where id = plan and owner_id = auth.uid() and status = 'planned' for update;
  if p.id is null then raise exception 'No open plan %', plan using errcode = 'P0002'; end if;
  if new_return_by >= p.starts_at + interval '30 days' then raise exception 'Too far ahead' using errcode = '22023'; end if;
  update public.trip_plans set return_by = new_return_by, alert_queued_at = null where id = plan;
  if p.alert_queued_at is not null and p.contact_email is not null then
    insert into public.outbox (plan_id, kind) values (p.id, 'extended');
  end if;
end;
$$;

-- Ends the plan and its link. If the contact was already alerted, they're told.
create function public.cancel_plan(plan uuid) returns void
  language plpgsql security definer set search_path = ''
as $$
declare p public.trip_plans;
begin
  update public.trip_plans set status = 'cancelled'
    where id = plan and owner_id = auth.uid() and status = 'planned'
    returning * into p;
  if p.id is null then raise exception 'No open plan %', plan using errcode = 'P0002'; end if;
  if p.alert_queued_at is not null and p.contact_email is not null then
    insert into public.outbox (plan_id, kind) values (p.id, 'cancelled');
  end if;
end;
$$;

-- Live track on (Pro) or off.
create function public.set_live(plan uuid, on_ boolean) returns void
  language plpgsql security definer set search_path = ''
as $$
begin
  if on_ and not public.is_pro() then raise exception 'Live tracking needs Pro' using errcode = '42501'; end if;
  update public.trip_plans set live = on_ where id = plan and owner_id = auth.uid() and status = 'planned';
  if not found then raise exception 'No open plan %', plan using errcode = 'P0002'; end if;
end;
$$;

revoke execute on function public.check_in, public.extend_plan, public.cancel_plan, public.set_live from public, anon;
grant execute on function public.check_in, public.extend_plan, public.cancel_plan, public.set_live to authenticated;

-- --- The shared page ----------------------------------------------------------------------------------

-- What anyone with the link sees: the plan without the contact's email address, and the live track
-- recorded after [since] (all of it when null), newest 2,000 points at most. Null once the plan is
-- cancelled or 7 days past its return time.
create function public.shared_plan(token text, since timestamptz default null) returns jsonb
  language sql stable security definer set search_path = ''
as $$
  select jsonb_build_object(
    'title', p.title,
    'hiker', p.hiker_name,
    'trailhead', jsonb_build_object('name', p.trailhead_name, 'lat', p.trailhead_lat, 'lon', p.trailhead_lon),
    'route', p.route,
    'time_zone', p.time_zone,
    'starts_at', p.starts_at,
    'return_by', p.return_by,
    'alert_after_minutes', p.alert_after_minutes,
    'contact_name', p.contact_name,
    'instructions', p.instructions,
    'status', p.status,
    'back_at', p.back_at,
    'overdue_alert_sent', p.alert_queued_at is not null,
    'live', p.live,
    'positions', case when p.live then coalesce((
      select jsonb_agg(jsonb_build_array(floor(extract(epoch from x.recorded_at))::bigint, x.lat, x.lon, x.accuracy_m) order by x.recorded_at)
      from (
        select * from public.positions q
        where q.plan_id = p.id and (since is null or q.recorded_at > since)
        order by q.recorded_at desc limit 2000
      ) x
    ), '[]'::jsonb) else '[]'::jsonb end,
    'last_received_at', (select max(q.received_at) from public.positions q where q.plan_id = p.id),
    'now', now()
  )
  from public.trip_plans p
  where p.link_token = token and p.status <> 'cancelled' and now() < p.return_by + interval '7 days';
$$;
revoke execute on function public.shared_plan from public;
grant execute on function public.shared_plan to anon, authenticated;

-- --- Timers (run by pg_cron; see the next migration) --------------------------------------------------

-- Queues an overdue email for each plan past its return time plus grace, once.
create function public.queue_overdue_alerts() returns integer
  language plpgsql security definer set search_path = ''
as $$
declare n integer;
begin
  with due as (
    update public.trip_plans set alert_queued_at = now()
    where status = 'planned' and alert_queued_at is null and contact_email is not null
      and now() >= return_by + make_interval(mins => alert_after_minutes)
    returning id
  )
  insert into public.outbox (plan_id, kind) select id, 'overdue' from due;
  get diagnostics n = row_count;
  return n;
end;
$$;

-- Deletes plans (with their positions and emails) 7 days after their return time.
create function public.purge_old_plans() returns integer
  language plpgsql security definer set search_path = ''
as $$
declare n integer;
begin
  delete from public.trip_plans where now() >= return_by + interval '7 days';
  get diagnostics n = row_count;
  return n;
end;
$$;
revoke execute on function public.queue_overdue_alerts, public.purge_old_plans from public, anon, authenticated;
