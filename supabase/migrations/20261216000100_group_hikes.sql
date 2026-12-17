-- Session X4: group hikes.
--
-- A leader with Pro starts a group hike from a route or trail; others (signed in, Pro or not) join with its
-- invite code. While each member records, their phone sends its newest position about once a minute and
-- reads everyone else's. Only the group's current members see the group, and only each member's latest
-- position is kept (no track). Ending the hike, by the leader or when its time runs out, stops it: the
-- positions are deleted then and the group a day later.
--
-- Nothing here is reachable except through the functions below, which check who's asking.

-- --- The group -----------------------------------------------------------------------------------------

create table public.group_hikes (
  id uuid primary key default gen_random_uuid(),
  leader_id uuid not null references auth.users on delete cascade,
  -- 8 characters with no look-alikes (no 0/O, 1/I/L), shown as ABCD-EFGH.
  invite_code text not null unique check (invite_code ~ '^[A-HJKMNP-Z2-9]{8}$'),
  title text not null check (char_length(title) between 1 and 120),
  -- The line as [[lon, lat], ...], simplified on the phone.
  route jsonb not null check (jsonb_typeof(route) = 'array' and jsonb_array_length(route) between 2 and 5000),
  trail_id text check (char_length(trail_id) <= 64),
  starts_at timestamptz not null default now(),
  ends_at timestamptz not null,
  ended_at timestamptz,
  regroup_lat double precision check (regroup_lat between -90 and 90),
  regroup_lon double precision check (regroup_lon between -180 and 180),
  regroup_name text check (char_length(regroup_name) <= 80),
  regroup_at timestamptz,
  created_at timestamptz not null default now(),
  check (ends_at > starts_at and ends_at <= starts_at + interval '3 days')
);
create index group_hikes_leader on public.group_hikes (leader_id);

create table public.group_members (
  group_id uuid not null references public.group_hikes on delete cascade,
  user_id uuid not null references auth.users on delete cascade,
  display_name text not null check (char_length(display_name) between 1 and 50),
  joined_at timestamptz not null default now(),
  left_at timestamptz,
  -- Taken out by the leader: can't join this group again.
  removed boolean not null default false,
  primary key (group_id, user_id)
);
create index group_members_user on public.group_members (user_id);

-- Each member's newest position only.
create table public.group_positions (
  group_id uuid not null references public.group_hikes on delete cascade,
  user_id uuid not null references auth.users on delete cascade,
  recorded_at timestamptz not null,
  lat double precision not null check (lat between -90 and 90),
  lon double precision not null check (lon between -180 and 180),
  accuracy_m real check (accuracy_m >= 0),
  received_at timestamptz not null default now(),
  primary key (group_id, user_id)
);

alter table public.group_hikes enable row level security;
alter table public.group_members enable row level security;
alter table public.group_positions enable row level security;
revoke all on public.group_hikes, public.group_members, public.group_positions from anon, authenticated;

-- --- Helpers --------------------------------------------------------------------------------------------

-- Open: not ended by the leader and its time not run out.
create function public.group_open(g public.group_hikes) returns boolean
  language sql stable set search_path = ''
as $$ select g.ended_at is null and now() < g.ends_at $$;

-- The open group the signed-in user is in now, if any.
create function public.group_current() returns uuid
  language sql stable security definer set search_path = ''
as $$
  select h.id from public.group_members m join public.group_hikes h on h.id = m.group_id
  where m.user_id = auth.uid() and m.left_at is null and public.group_open(h)
  order by m.joined_at desc limit 1;
$$;

create function public.group_new_code() returns text
  language plpgsql volatile set search_path = ''
as $$
declare
  letters constant text := 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
  bytes bytea;
  code text;
begin
  loop
    -- 122 random bits from a v4 UUID; 8 of its bytes pick the letters.
    bytes := uuid_send(gen_random_uuid());
    code := '';
    for i in 0..7 loop
      code := code || substr(letters, 1 + get_byte(bytes, i + 8) % 31, 1);
    end loop;
    exit when not exists (select 1 from public.group_hikes where invite_code = code);
  end loop;
  return code;
end;
$$;

revoke execute on function public.group_open, public.group_current, public.group_new_code from public, anon, authenticated;

-- --- What a member can do --------------------------------------------------------------------------------

-- Starts a group hike (Pro) lasting [hours] from now, the starter its leader. Returns its id.
create function public.group_start(title text, route jsonb, trail_id text, hours integer, display_name text) returns uuid
  language plpgsql security definer set search_path = ''
as $$
declare id uuid;
begin
  if auth.uid() is null then raise sqlstate 'PT401' using message = 'signed_out'; end if;
  if not public.is_pro() then raise sqlstate 'PT403' using message = 'pro'; end if;
  if public.group_current() is not null then raise sqlstate 'PT409' using message = 'busy'; end if;
  if hours is null or hours < 1 or hours > 72 then raise sqlstate 'PT400' using message = 'hours'; end if;
  insert into public.group_hikes (leader_id, invite_code, title, route, trail_id, ends_at)
    values (auth.uid(), public.group_new_code(), trim(title), route, trail_id, now() + make_interval(hours => hours))
    returning group_hikes.id into id;
  insert into public.group_members (group_id, user_id, display_name) values (id, auth.uid(), trim(display_name));
  return id;
exception when check_violation or not_null_violation then
  raise sqlstate 'PT400' using message = 'group';
end;
$$;

-- Joins the open group with this invite code (dashes, spaces and case don't matter). Returns its id.
create function public.group_join(code text, display_name text) returns uuid
  language plpgsql security definer set search_path = ''
as $$
declare
  h public.group_hikes;
  m public.group_members;
  current_group uuid := public.group_current();
begin
  if auth.uid() is null then raise sqlstate 'PT401' using message = 'signed_out'; end if;
  select * into h from public.group_hikes
    where invite_code = upper(regexp_replace(coalesce(code, ''), '[^A-Za-z0-9]', '', 'g'));
  if h.id is null or not public.group_open(h) then raise sqlstate 'PT404' using message = 'gone'; end if;
  if current_group = h.id then return h.id; end if;
  if current_group is not null then raise sqlstate 'PT409' using message = 'busy'; end if;
  select * into m from public.group_members where group_id = h.id and user_id = auth.uid();
  if m.removed then raise sqlstate 'PT403' using message = 'removed'; end if;
  if (select count(*) from public.group_members where group_id = h.id and left_at is null) >= 20 then
    raise sqlstate 'PT409' using message = 'full';
  end if;
  insert into public.group_members (group_id, user_id, display_name) values (h.id, auth.uid(), trim(display_name))
    on conflict (group_id, user_id) do update set display_name = excluded.display_name, joined_at = now(), left_at = null;
  return h.id;
exception when check_violation or not_null_violation then
  raise sqlstate 'PT400' using message = 'name';
end;
$$;

-- Leaves the group; the member's position goes with them. The leader leaving ends it for everyone.
create function public.group_leave(grp uuid) returns void
  language plpgsql security definer set search_path = ''
as $$
begin
  if exists (select 1 from public.group_hikes where id = grp and leader_id = auth.uid()) then
    perform public.group_end(grp);
    return;
  end if;
  update public.group_members set left_at = now() where group_id = grp and user_id = auth.uid() and left_at is null;
  delete from public.group_positions where group_id = grp and user_id = auth.uid();
end;
$$;

-- The leader ends the hike: sharing stops and every position is deleted.
create function public.group_end(grp uuid) returns void
  language plpgsql security definer set search_path = ''
as $$
begin
  update public.group_hikes set ended_at = coalesce(ended_at, now()) where id = grp and leader_id = auth.uid();
  if not found then raise sqlstate 'PT403' using message = 'leader'; end if;
  delete from public.group_positions where group_id = grp;
end;
$$;

-- The leader takes someone out of the group (they can't rejoin it).
create function public.group_remove(grp uuid, member uuid) returns void
  language plpgsql security definer set search_path = ''
as $$
begin
  if not exists (select 1 from public.group_hikes where id = grp and leader_id = auth.uid()) or member = auth.uid() then
    raise sqlstate 'PT403' using message = 'leader';
  end if;
  update public.group_members set left_at = coalesce(left_at, now()), removed = true where group_id = grp and user_id = member;
  delete from public.group_positions where group_id = grp and user_id = member;
end;
$$;

-- The leader drops a regroup point (null [lat] clears it).
create function public.group_regroup(grp uuid, lat double precision, lon double precision, name text) returns void
  language plpgsql security definer set search_path = ''
as $$
begin
  update public.group_hikes h set
      regroup_lat = lat, regroup_lon = case when lat is null then null else lon end,
      regroup_name = case when lat is null then null else nullif(trim(name), '') end,
      regroup_at = case when lat is null then null else now() end
    where h.id = grp and h.leader_id = auth.uid() and public.group_open(h);
  if not found then raise sqlstate 'PT403' using message = 'leader'; end if;
exception when check_violation or not_null_violation then
  raise sqlstate 'PT400' using message = 'place';
end;
$$;

-- A member's newest position, while the group is open. An older one than kept is ignored.
create function public.group_position(grp uuid, recorded_at timestamptz, lat double precision, lon double precision, accuracy_m real)
  returns void
  language plpgsql security definer set search_path = ''
as $$
declare h public.group_hikes;
begin
  select g.* into h from public.group_hikes g join public.group_members m on m.group_id = g.id
    where g.id = grp and m.user_id = auth.uid() and m.left_at is null;
  if h.id is null or not public.group_open(h) then raise sqlstate 'PT404' using message = 'gone'; end if;
  if recorded_at > now() + interval '5 minutes' or recorded_at < h.starts_at - interval '1 hour' then
    raise sqlstate 'PT400' using message = 'time';
  end if;
  insert into public.group_positions as p (group_id, user_id, recorded_at, lat, lon, accuracy_m)
    values (grp, auth.uid(), recorded_at, lat, lon, accuracy_m)
    on conflict (group_id, user_id) do update
      set recorded_at = excluded.recorded_at, lat = excluded.lat, lon = excluded.lon,
          accuracy_m = excluded.accuracy_m, received_at = now()
      where p.recorded_at < excluded.recorded_at;
exception when check_violation then
  raise sqlstate 'PT400' using message = 'place';
end;
$$;

-- What a member sees: the group, who's in it and each one's newest position with its time. Null for anyone
-- who isn't a current member. Once the hike has ended: the group and members, no positions.
create function public.group_state(grp uuid) returns jsonb
  language sql stable security definer set search_path = ''
as $$
  select jsonb_build_object(
    'id', h.id,
    'invite_code', h.invite_code,
    'title', h.title,
    'route', h.route,
    'trail_id', h.trail_id,
    'leader', h.leader_id,
    'me', auth.uid(),
    'starts_at', h.starts_at,
    'ends_at', h.ends_at,
    'ended_at', coalesce(h.ended_at, case when now() >= h.ends_at then h.ends_at end),
    'regroup', case when h.regroup_lat is null then null else
      jsonb_build_object('lat', h.regroup_lat, 'lon', h.regroup_lon, 'name', h.regroup_name, 'at', h.regroup_at) end,
    'members', coalesce((
      select jsonb_agg(jsonb_build_object(
          'id', m.user_id,
          'name', m.display_name,
          'joined_at', m.joined_at,
          'position', case when p.user_id is null or not public.group_open(h) then null else
            jsonb_build_object('lat', p.lat, 'lon', p.lon, 'accuracy_m', p.accuracy_m, 'recorded_at', p.recorded_at) end
        ) order by m.joined_at)
      from public.group_members m
      left join public.group_positions p on p.group_id = m.group_id and p.user_id = m.user_id
      where m.group_id = h.id and m.left_at is null
    ), '[]'::jsonb),
    'now', now()
  )
  from public.group_hikes h
  where h.id = grp
    and exists (select 1 from public.group_members m where m.group_id = h.id and m.user_id = auth.uid() and m.left_at is null);
$$;

-- The open group the signed-in user is in (after a reinstall, or on a second phone), or null.
create function public.group_mine() returns uuid
  language sql stable security definer set search_path = ''
as $$ select public.group_current() $$;

revoke execute on function public.group_start, public.group_join, public.group_leave, public.group_end, public.group_remove,
  public.group_regroup, public.group_position, public.group_state, public.group_mine from public, anon;
grant execute on function public.group_start, public.group_join, public.group_leave, public.group_end, public.group_remove,
  public.group_regroup, public.group_position, public.group_state, public.group_mine to authenticated;

-- --- Clean-up ------------------------------------------------------------------------------------------

-- Positions go as soon as a hike's time runs out; the group and its member list a day after it ends.
create function public.purge_group_hikes() returns void
  language sql security definer set search_path = ''
as $$
  delete from public.group_positions p using public.group_hikes h
    where h.id = p.group_id and (h.ended_at is not null or h.ends_at <= now());
  delete from public.group_hikes h where coalesce(h.ended_at, h.ends_at) < now() - interval '1 day';
$$;
revoke all on function public.purge_group_hikes from public, anon, authenticated;
select cron.schedule('ridgeline-purge-group-hikes', '*/15 * * * *', $$ select public.purge_group_hikes(); $$);
