-- Session W4: your account on the web, the Free sync limit, and "When Pro ends" for synced things.
--
-- The limit (owner, Dec 8 and Dec 10): a Free account syncs 100 finished hikes and 100 routes; Pro has no
-- limit. Places, saved trails and collections aren't limited. With more than that on the account (Pro ended),
-- the first 100 of each that were saved keep syncing. The rest are paused: they stay here unchanged for a
-- year after Pro ended and then go; they sync again if Pro comes back, or as room is made. Deleting one always
-- works. A paused thing is still its owner's to read: the rule is about syncing, so writes are refused here and
-- the app leaves paused ones alone. Phones are never told to delete anything because of the limit: a row removed
-- here leaves no tombstone.

-- --- What lists and the limit need of each thing ---------------------------------------------------------

-- When it was first saved to the account, which a later edit doesn't change (updated_at does).
alter table public.sync_items add column saved_at timestamptz not null default clock_timestamp();
-- Without the triggers: touching updated_at would make every phone read everything again.
alter table public.sync_items disable trigger user;
update public.sync_items set saved_at = updated_at;
alter table public.sync_items enable trigger user;

-- A hike or route without its big parts (a hike's track is a few hundred KB), so the website can list years of
-- hikes at once. A hike's `line`, its track simplified by the app for Your map, stays in.
alter table public.sync_items add column summary jsonb generated always as (
  case kind
    when 'recording' then payload - array['track', 'markers', 'story']
    when 'route' then payload - array['geometry', 'waypoints', 'stages']
  end
) stored;

create index sync_items_saved on public.sync_items (user_id, kind, saved_at, uid) where not deleted;

-- --- The limit -------------------------------------------------------------------------------------------

create function public.sync_free_limit() returns integer
language sql immutable set search_path = '' as $$ select 100; $$;

create function public.has_pro(member uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from public.entitlements e where e.user_id = member and e.pro_until > now());
$$;
revoke all on function public.has_pro from public, anon, authenticated;

-- The hikes and routes past the first 100 saved, whether or not the member has Pro.
create function public.sync_items_past_limit(member uuid) returns table (kind text, uid text)
language sql stable security definer set search_path = '' as $$
  select r.kind, r.uid from (
    select s.kind, s.uid, row_number() over (partition by s.kind order by s.saved_at, s.uid) as n
    from public.sync_items s
    where s.user_id = member and s.kind in ('route', 'recording') and not s.deleted
  ) r where r.n > public.sync_free_limit();
$$;
revoke all on function public.sync_items_past_limit from public, anon, authenticated;

-- On a Free account: a new hike or route with no room left, or a change to a paused one, is skipped. Skipped, not
-- an error, so the rest of what the phone sent with it is saved; the reply lists only what was.
create function public.sync_items_limit() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
  arriving boolean;
begin
  if new.kind not in ('route', 'recording') or new.deleted then return new; end if;
  if tg_op = 'INSERT' then
    -- Already here: this insert becomes an update (on conflict), which is checked as one.
    if exists (select 1 from public.sync_items s where s.user_id = new.user_id and s.kind = new.kind and s.uid = new.uid) then
      return new;
    end if;
    arriving := true;
  else
    arriving := old.deleted;
    -- Back after being deleted: it counts as saved now.
    if arriving then new.saved_at := clock_timestamp(); end if;
  end if;
  if public.has_pro(new.user_id) then return new; end if;
  if arriving then
    -- One at a time per member, so two phones can't both take the last place.
    perform pg_advisory_xact_lock(hashtext('sync_items:' || new.user_id::text));
    if (select count(*) from public.sync_items s where s.user_id = new.user_id and s.kind = new.kind and not s.deleted) >= public.sync_free_limit() then
      return null;
    end if;
  elsif exists (select 1 from public.sync_items_past_limit(new.user_id) p where p.kind = new.kind and p.uid = new.uid) then
    return null;
  end if;
  return new;
end;
$$;
create trigger sync_items_limit before insert or update on public.sync_items
  for each row execute function public.sync_items_limit();

-- What only some phones can add, the trail's name and the places a hike passed (both from downloaded states),
-- isn't lost when a phone without that state's file sends the same thing.
create function public.sync_items_keep_details() returns trigger
language plpgsql set search_path = '' as $$
declare
  part text := case new.kind when 'trail' then 'info' when 'recording' then 'story' end;
begin
  if part is not null and not new.deleted and not old.deleted and old.payload ? part and not new.payload ? part then
    new.payload := new.payload || jsonb_build_object(part, old.payload -> part);
  end if;
  return new;
end;
$$;
create trigger sync_items_keep_details before update on public.sync_items
  for each row execute function public.sync_items_keep_details();

-- What the app needs to sync within the limit: whether there is one, what's used, and what's paused.
create function public.sync_allowance() returns jsonb
language sql stable security definer set search_path = '' as $$
  select jsonb_build_object(
    'pro', public.has_pro(auth.uid()),
    'limit', public.sync_free_limit(),
    'routes', (select count(*) from public.sync_items s where s.user_id = auth.uid() and s.kind = 'route' and not s.deleted),
    'recordings', (select count(*) from public.sync_items s where s.user_id = auth.uid() and s.kind = 'recording' and not s.deleted),
    'paused', case when public.has_pro(auth.uid()) then '[]'::jsonb else coalesce(
      (select jsonb_agg(jsonb_build_object('kind', p.kind, 'uid', p.uid)) from public.sync_items_past_limit(auth.uid()) p), '[]'::jsonb) end
  );
$$;
revoke all on function public.sync_allowance from public, anon;
grant execute on function public.sync_allowance to authenticated;

-- --- When Pro ends ---------------------------------------------------------------------------------------

-- Daily: a year after Pro ended, hikes and routes past the Free limit go. No tombstones: phones keep theirs.
create function public.purge_lapsed_sync_items() returns integer
language plpgsql security definer set search_path = '' as $$
declare
  gone integer;
begin
  delete from public.sync_items s
  using public.entitlements e
  where e.user_id = s.user_id and e.pro_until < now() - interval '365 days'
    and s.kind in ('route', 'recording') and not s.deleted
    and exists (select 1 from public.sync_items_past_limit(s.user_id) p where p.kind = s.kind and p.uid = s.uid);
  get diagnostics gone = row_count;
  return gone;
end;
$$;
revoke all on function public.purge_lapsed_sync_items from public, anon, authenticated;

select cron.schedule('ridgeline-purge-lapsed-sync', '53 3 * * *', $$ select public.purge_lapsed_sync_items(); $$);

-- --- The account page (ridgelinegps.com/account) ---------------------------------------------------------

-- What every member sees, Free or Pro: the plan, totals over the synced hikes (all time, and this year where
-- they are) and the Done list. Profile, hikes, photos and the rest are read from their tables, own rows only.
create function public.web_account(tz text default 'UTC') returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  me uuid := auth.uid();
  zone text := case when exists (select 1 from pg_catalog.pg_timezone_names z where z.name = tz) then tz else 'UTC' end;
  this_year integer := extract(year from now() at time zone zone);
  until timestamptz;
begin
  if me is null then raise sqlstate '42501' using message = 'Sign in first'; end if;
  select e.pro_until into until from public.entitlements e where e.user_id = me;
  return jsonb_build_object(
    'plan', case when until = 'infinity' then 'lifetime' when until > now() then 'pro' else 'free' end,
    'pro_until', case when isfinite(until) then to_jsonb(until) end,
    'year', this_year,
    'totals', (
      select jsonb_object_agg(t.label, jsonb_build_object('hikes', t.hikes, 'distance', t.distance, 'climb', t.climb, 'moving', t.moving))
      from (
        select w.label, count(h.uid) as hikes, coalesce(sum((h.summary ->> 'distance')::double precision), 0) as distance,
          coalesce(sum((h.summary ->> 'ascent')::double precision), 0) as climb,
          coalesce(sum((h.summary ->> 'moving')::double precision), 0) as moving
        from (values ('all'), ('year')) w(label)
        left join public.sync_items h on h.user_id = me and h.kind = 'recording' and not h.deleted
          and (w.label = 'all' or extract(year from to_timestamp((h.summary ->> 'started')::double precision / 1000) at time zone zone) = this_year)
        group by w.label
      ) t
    ),
    'done', coalesce((
      select jsonb_agg(jsonb_build_object('trail', d.uid, 'info', d.payload -> 'info', 'at', d.payload -> 'lists' -> 'DONE')
        order by (d.payload -> 'lists' ->> 'DONE')::double precision desc)
      from public.sync_items d
      where d.user_id = me and d.kind = 'trail' and not d.deleted and d.payload -> 'lists' ? 'DONE'
    ), '[]'::jsonb),
    'synced', exists (select 1 from public.sync_items s where s.user_id = me)
  );
end;
$$;
revoke all on function public.web_account from public, anon;
grant execute on function public.web_account to authenticated;
