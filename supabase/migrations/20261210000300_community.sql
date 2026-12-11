-- Session W5A: public profiles and the community board (ridgelinegps.com/community).
--
-- Anyone reads the board; members sign in to post, vote and reply. A member's name shows with what they post; the
-- rest of their profile (picture, bio, the totals they choose) shows only if they turn a public profile on.
--
-- Members are known here by community_members.id, a random code, and never by their account's id: hazard photos are
-- public under the account's id while a hazard report promises not to say who sent it, so showing that id on the
-- board would tie the two together. No function below returns it, or an email address, except to send-alerts.
--
-- The tables are closed; everything goes through these functions. Their refusals carry a word for the page:
-- PT4xx makes PostgREST answer with that HTTP status, and the message is the word ("banned", "limit", ...).
--
-- Us: community_members.staff, set by hand in the SQL editor (supabase/README.md). What staff post shows as
-- "Ridgeline GPS", and staff can hide, lock, merge, set a status and ban.

create table public.community_members (
  user_id uuid primary key references auth.users on delete cascade,
  id text not null unique default substr(md5(gen_random_uuid()::text || gen_random_uuid()::text), 1, 12) check (id ~ '^[0-9a-f]{12}$'),
  profile_public boolean not null default false,
  -- Which totals the public profile shows: numbers only, never a trail or a place.
  stats text[] not null default '{}' check (stats <@ array['hikes', 'distance', 'climb', 'moving', 'done']),
  reply_emails boolean not null default false,
  -- In the "stop these emails" link, so it works without signing in.
  stop_token uuid not null unique default gen_random_uuid(),
  staff boolean not null default false,
  banned_at timestamptz,
  joined_at timestamptz not null default now()
);

create table public.community_posts (
  id bigint generated always as identity primary key,
  user_id uuid not null references auth.users on delete cascade,
  kind text not null check (kind in ('idea', 'bug', 'question')),
  title text not null check (char_length(title) between 5 and 120),
  body text not null check (char_length(body) between 1 and 5000),
  app_version text check (char_length(app_version) <= 60),
  status text check (status in ('planned', 'in_progress', 'done', 'not_planned')),
  votes integer not null default 0,
  hidden boolean not null default false,
  locked boolean not null default false,
  merged_into bigint references public.community_posts on delete set null check (merged_into <> id),
  created_at timestamptz not null default now(),
  active_at timestamptz not null default now(),
  claimed_until timestamptz,
  emailed_at timestamptz
);
create index community_posts_user on public.community_posts (user_id);
create index community_posts_merged on public.community_posts (merged_into) where merged_into is not null;
create index community_posts_unsent on public.community_posts (id) where emailed_at is null;

create table public.community_replies (
  id bigint generated always as identity primary key,
  post_id bigint not null references public.community_posts on delete cascade,
  user_id uuid not null references auth.users on delete cascade,
  body text not null check (char_length(body) between 1 and 3000),
  hidden boolean not null default false,
  created_at timestamptz not null default now()
);
create index community_replies_post on public.community_replies (post_id, id);
create index community_replies_user on public.community_replies (user_id);

create table public.community_votes (
  post_id bigint not null references public.community_posts on delete cascade,
  user_id uuid not null references auth.users on delete cascade,
  primary key (post_id, user_id)
);
create index community_votes_user on public.community_votes (user_id);

-- Files are in the share Worker's REPORTS bucket, under board/<id>.jpg. A photo is sent first, then named by the
-- post or reply it belongs to; one that never is goes after a day.
create table public.community_photos (
  id uuid primary key,
  user_id uuid not null references auth.users on delete cascade,
  post_id bigint references public.community_posts on delete cascade,
  reply_id bigint references public.community_replies on delete cascade,
  position smallint not null default 0,
  bytes integer not null check (bytes between 1 and 3145728),
  stored boolean not null default false,
  created_at timestamptz not null default now(),
  check (post_id is null or reply_id is null)
);
create index community_photos_post on public.community_photos (post_id);
create index community_photos_reply on public.community_photos (reply_id);
create index community_photos_user on public.community_photos (user_id);

-- Deleted photos whose files are still there. The Worker empties it hourly.
create table public.community_photo_purges (
  id uuid primary key,
  queued_at timestamptz not null default now()
);

-- A problem reported with a post, a reply or a member.
create table public.community_reports (
  id bigint generated always as identity primary key,
  reporter uuid not null references auth.users on delete cascade,
  post_id bigint references public.community_posts on delete cascade,
  reply_id bigint references public.community_replies on delete cascade,
  member uuid references auth.users on delete cascade,
  reason text not null check (reason in ('offensive', 'spam', 'private', 'unsafe', 'other')),
  note text not null default '' check (char_length(note) <= 300),
  reported_at timestamptz not null default now(),
  -- Set when staff decide; only undecided reports count toward hiding.
  resolved_at timestamptz,
  claimed_until timestamptz,
  emailed_at timestamptz,
  check (num_nonnulls(post_id, reply_id, member) = 1),
  unique nulls not distinct (reporter, post_id, reply_id, member)
);
create index community_reports_post on public.community_reports (post_id);
create index community_reports_reply on public.community_reports (reply_id);
create index community_reports_member on public.community_reports (member);

create table public.community_blocks (
  blocker uuid not null references auth.users on delete cascade,
  blocked uuid not null references auth.users on delete cascade,
  blocked_at timestamptz not null default now(),
  primary key (blocker, blocked),
  check (blocker <> blocked)
);
create index community_blocks_blocked on public.community_blocks (blocked);

-- What each member did in the last day, for the limits: kept apart from the posts, so deleting one doesn't make room.
create table public.community_actions (
  user_id uuid not null references auth.users on delete cascade,
  action text not null,
  at timestamptz not null default now()
);
create index community_actions_user on public.community_actions (user_id, action, at);

-- Replies and status changes to email to a post's author.
create table public.community_notices (
  id bigint generated always as identity primary key,
  user_id uuid not null references auth.users on delete cascade,
  post_id bigint not null references public.community_posts on delete cascade,
  -- Null for a status change.
  reply_id bigint references public.community_replies on delete cascade,
  created_at timestamptz not null default now(),
  claimed_until timestamptz,
  attempts integer not null default 0,
  emailed_at timestamptz
);
create index community_notices_post on public.community_notices (post_id, user_id);
create index community_notices_reply on public.community_notices (reply_id);
create index community_notices_user on public.community_notices (user_id);

alter table public.community_members enable row level security;
alter table public.community_posts enable row level security;
alter table public.community_replies enable row level security;
alter table public.community_votes enable row level security;
alter table public.community_photos enable row level security;
alter table public.community_photo_purges enable row level security;
alter table public.community_reports enable row level security;
alter table public.community_blocks enable row level security;
alter table public.community_actions enable row level security;
alter table public.community_notices enable row level security;
revoke all on public.community_members, public.community_posts, public.community_replies, public.community_votes,
  public.community_photos, public.community_photo_purges, public.community_reports, public.community_blocks,
  public.community_actions, public.community_notices from anon, authenticated;

-- --- Keeping count and cleaning up -----------------------------------------------------------------------

create function public.community_count_votes() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if tg_op = 'INSERT' then
    update public.community_posts p set votes = p.votes + 1 where p.id = new.post_id;
  else
    update public.community_posts p set votes = p.votes - 1 where p.id = old.post_id;
  end if;
  return null;
end;
$$;
create trigger community_count_votes after insert or delete on public.community_votes
  for each row execute function public.community_count_votes();

create function public.community_queue_purge() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  insert into public.community_photo_purges (id) values (old.id) on conflict do nothing;
  return null;
end;
$$;
create trigger community_queue_purge after delete on public.community_photos
  for each row execute function public.community_queue_purge();

-- --- Small parts -----------------------------------------------------------------------------------------

create function public.community_is_staff(member uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from public.community_members m where m.user_id = member and m.staff);
$$;

-- Text as it's kept: no control characters, or characters that reorder or hide text; line ends as \n.
create function public.community_clean(words text) returns text
language sql immutable set search_path = '' as $$
  select btrim(regexp_replace(replace(coalesce(words, ''), E'\r\n', E'\n'),
    E'[\\x01-\\x08\\x0b-\\x1f\\x7f​‎‏‪-‮⁦-⁩﻿]', '', 'g'), E' \n\t');
$$;

-- The name others see. The profile's display name is written straight from the app, so it's checked here, when it's
-- shown: an empty one, or one that could pass for us, is "Member".
create function public.community_name(member uuid) returns text
language sql stable security definer set search_path = '' as $$
  select case when public.community_is_staff(member) then 'Ridgeline GPS' else coalesce((
    select n.name from (
      select regexp_replace(public.community_clean(p.display_name), '\s+', ' ', 'g') as name
      from public.profiles p where p.user_id = member
    ) n
    where n.name <> '' and regexp_replace(lower(n.name), '[^a-z]', '', 'g') not like '%ridgeline%'
  ), 'Member') end;
$$;

create function public.community_author(author uuid, viewer uuid) returns jsonb
language sql stable security definer set search_path = '' as $$
  select jsonb_strip_nulls(jsonb_build_object(
    'name', public.community_name(author),
    'staff', case when m.staff then true end,
    'id', case when not m.staff then m.id end,
    'public', case when m.profile_public and m.banned_at is null and not m.staff then true end,
    'banned', case when m.banned_at is not null and public.community_is_staff(viewer) then true end,
    'blocked', case when exists (select 1 from public.community_blocks b where b.blocker = viewer and b.blocked = author) then true end
  )) from public.community_members m where m.user_id = author;
$$;

-- The signed-in member, with a row of their own from now on.
create function public.community_join() returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := auth.uid();
begin
  if me is null then raise sqlstate '42501' using message = 'Sign in first'; end if;
  insert into public.community_members (user_id) values (me) on conflict (user_id) do nothing;
  return me;
end;
$$;

-- The same, for anything others see: not while banned.
create function public.community_writer() returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := public.community_join();
begin
  if exists (select 1 from public.community_members m where m.user_id = me and m.banned_at is not null) then
    raise sqlstate 'PT403' using message = 'banned';
  end if;
  return me;
end;
$$;

-- Counts one [action] against [per_day]. Staff have no limits.
create function public.community_take(me uuid, action text, per_day integer) returns void
language plpgsql security definer set search_path = '' as $$
begin
  if public.community_is_staff(me) then return; end if;
  perform pg_advisory_xact_lock(hashtext('community:' || me::text));
  if (select count(*) from public.community_actions a
      where a.user_id = me and a.action = community_take.action and a.at > now() - interval '1 day') >= per_day then
    raise sqlstate 'PT429' using message = 'limit';
  end if;
  insert into public.community_actions (user_id, action) values (me, community_take.action);
end;
$$;

-- Gives up to 4 of the member's own sent photos to a post or a reply.
create function public.community_attach(me uuid, photos uuid[], post bigint, reply bigint) returns void
language plpgsql security definer set search_path = '' as $$
declare
  given integer;
begin
  if coalesce(cardinality(photos), 0) = 0 then return; end if;
  if cardinality(photos) > 4 then raise sqlstate 'PT400' using message = 'photos'; end if;
  update public.community_photos p set post_id = post, reply_id = reply, position = array_position(photos, p.id)
  where p.id = any (photos) and p.user_id = me and p.stored and p.post_id is null and p.reply_id is null;
  get diagnostics given = row_count;
  if given <> cardinality(photos) then raise sqlstate 'PT400' using message = 'photos'; end if;
end;
$$;

create function public.community_photo_ids(post bigint, reply bigint) returns jsonb
language sql stable security definer set search_path = '' as $$
  select coalesce(jsonb_agg(p.id order by p.position), '[]'::jsonb) from public.community_photos p
  where p.post_id = post or p.reply_id = reply;
$$;

revoke all on function public.community_count_votes, public.community_queue_purge, public.community_is_staff,
  public.community_clean, public.community_name, public.community_author, public.community_join,
  public.community_writer, public.community_take, public.community_attach, public.community_photo_ids
  from public, anon, authenticated;

-- --- Reading: open to anyone -----------------------------------------------------------------------------

-- Twenty posts at a time. Hidden and merged ones aren't listed, nor those of members the reader blocked.
create function public.community_list(
  kind text default null, status text default null, sort text default 'active', search text default null,
  mine boolean default false, skip integer default 0
) returns jsonb
language sql stable security definer set search_path = '' as $$
  with me as (
    select auth.uid() as id, greatest(least(skip, 10000), 0) as start,
      '%' || replace(replace(replace(left(btrim(search), 80), '\', '\\'), '%', '\%'), '_', '\_') || '%' as words
  ),
  found as (
    select p.*, row_number() over (order by case when sort = 'votes' then p.votes end desc nulls last,
      case when sort = 'new' then p.created_at else p.active_at end desc, p.id desc) as n
    from public.community_posts p, me
    where not p.hidden and p.merged_into is null
      and (community_list.kind is null or p.kind = community_list.kind)
      and (community_list.status is null or p.status = community_list.status)
      and (coalesce(btrim(search), '') = '' or p.title ilike me.words or p.body ilike me.words)
      and (not mine or p.user_id = me.id)
      and not exists (select 1 from public.community_blocks b where b.blocker = me.id and b.blocked = p.user_id)
  )
  select jsonb_build_object(
    'posts', coalesce((
      select jsonb_agg(jsonb_build_object(
        'id', f.id, 'kind', f.kind, 'title', f.title, 'excerpt', left(f.body, 200), 'status', f.status, 'votes', f.votes,
        'locked', f.locked, 'created_at', f.created_at, 'author', public.community_author(f.user_id, me.id),
        'replies', (select count(*) from public.community_replies r where r.post_id = f.id and not r.hidden),
        'voted', exists (select 1 from public.community_votes v where v.post_id = f.id and v.user_id = me.id)
      ) order by f.n) from found f where f.n > me.start and f.n <= me.start + 20
    ), '[]'::jsonb),
    'more', (select count(*) from found) > me.start + 20)
  from me;
$$;

-- One post with its replies; null if there's none to show. Its author and staff still see a hidden one.
create function public.community_post(post bigint) returns jsonb
language sql stable security definer set search_path = '' as $$
  with me as (select auth.uid() as id, public.community_is_staff(auth.uid()) as staff)
  select jsonb_build_object(
    'id', p.id, 'kind', p.kind, 'title', p.title, 'body', p.body, 'app_version', p.app_version, 'status', p.status,
    'votes', p.votes, 'locked', p.locked, 'hidden', p.hidden, 'created_at', p.created_at,
    'merged_into', (select jsonb_build_object('id', t.id, 'title', t.title) from public.community_posts t where t.id = p.merged_into and not t.hidden),
    'author', public.community_author(p.user_id, me.id), 'mine', coalesce(p.user_id = me.id, false),
    'voted', exists (select 1 from public.community_votes v where v.post_id = p.id and v.user_id = me.id),
    'photos', public.community_photo_ids(p.id, null),
    'replies', coalesce((
      select jsonb_agg(jsonb_build_object('id', r.id, 'body', r.body, 'hidden', r.hidden, 'created_at', r.created_at,
        'author', public.community_author(r.user_id, me.id), 'mine', coalesce(r.user_id = me.id, false),
        'photos', public.community_photo_ids(null, r.id)) order by r.id)
      from (select * from public.community_replies x where x.post_id = p.id
        and (not x.hidden or me.staff or x.user_id = me.id) order by x.id limit 500) r
    ), '[]'::jsonb))
  from public.community_posts p, me
  where p.id = post and (not p.hidden or me.staff or p.user_id = me.id);
$$;

-- A member's public profile; null unless they turned it on.
create function public.community_profile(member_id text) returns jsonb
language sql stable security definer set search_path = '' as $$
  select jsonb_build_object(
    'id', m.id, 'name', public.community_name(m.user_id), 'bio', public.community_clean(p.bio),
    -- Changes with the picture, so a browser doesn't keep the old one.
    'picture', case when p.avatar_path is not null then extract(epoch from p.updated_at)::bigint end,
    'mine', coalesce(m.user_id = auth.uid(), false),
    'blocked', exists (select 1 from public.community_blocks b where b.blocker = auth.uid() and b.blocked = m.user_id),
    'stats', (
      select coalesce(jsonb_object_agg(s.name, s.value), '{}'::jsonb) from (
        select unnest(array['hikes', 'distance', 'climb', 'moving']) as name,
          unnest(array[count(*)::double precision, coalesce(sum((h.summary ->> 'distance')::double precision), 0),
            coalesce(sum((h.summary ->> 'ascent')::double precision), 0), coalesce(sum((h.summary ->> 'moving')::double precision), 0)]) as value
        from public.sync_items h where h.user_id = m.user_id and h.kind = 'recording' and not h.deleted
        union all
        select 'done', count(*) from public.sync_items d
        where d.user_id = m.user_id and d.kind = 'trail' and not d.deleted and d.payload -> 'lists' ? 'DONE'
      ) s where s.name = any (m.stats)
    ),
    'posts', coalesce((
      select jsonb_agg(jsonb_build_object('id', x.id, 'kind', x.kind, 'title', x.title, 'created_at', x.created_at) order by x.id desc)
      from (select * from public.community_posts c where c.user_id = m.user_id and not c.hidden order by c.id desc limit 10) x
    ), '[]'::jsonb))
  from public.community_members m left join public.profiles p on p.user_id = m.user_id
  where m.id = member_id and m.profile_public and m.banned_at is null and not m.staff;
$$;

-- May this photo be shown to whoever asks?
create function public.community_photo_visible(photo uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from public.community_photos f
    left join public.community_replies r on r.id = f.reply_id
    join public.community_posts p on p.id = coalesce(f.post_id, r.post_id)
    where f.id = photo and f.stored and (
      (not p.hidden and not coalesce(r.hidden, false)) or f.user_id = auth.uid() or public.community_is_staff(auth.uid()))
  );
$$;

-- The link in an email: stops them without signing in.
create function public.community_stop_emails(token uuid) returns boolean
language sql security definer set search_path = '' as $$
  with stopped as (update public.community_members m set reply_emails = false where m.stop_token = token returning 1)
  select exists (select 1 from stopped);
$$;

revoke all on function public.community_list, public.community_post, public.community_profile,
  public.community_photo_visible, public.community_stop_emails from public;
grant execute on function public.community_list, public.community_post, public.community_profile,
  public.community_photo_visible, public.community_stop_emails to anon, authenticated;

-- --- The member's own settings ---------------------------------------------------------------------------

create function public.community_me() returns jsonb
language sql stable security definer set search_path = '' as $$
  select jsonb_build_object(
    'id', m.id, 'shown_as', public.community_name(u.id), 'named', public.community_name(u.id) <> 'Member',
    'public', coalesce(m.profile_public, false), 'stats', coalesce(m.stats, '{}'), 'reply_emails', coalesce(m.reply_emails, false),
    'staff', coalesce(m.staff, false), 'banned', m.banned_at is not null,
    'blocked', coalesce((
      select jsonb_agg(jsonb_build_object('id', x.id, 'name', public.community_name(x.user_id)) order by b.blocked_at)
      from public.community_blocks b join public.community_members x on x.user_id = b.blocked where b.blocker = u.id
    ), '[]'::jsonb))
  from (select auth.uid() as id) u left join public.community_members m on m.user_id = u.id
  where u.id is not null;
$$;

-- Null leaves a setting as it is. The name, bio and picture are the profile's own (profiles, Session 22B).
create function public.community_save(make_public boolean default null, show_stats text[] default null, email_replies boolean default null)
returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := public.community_join();
begin
  if make_public and public.community_name(me) = 'Member' then raise sqlstate 'PT409' using message = 'name'; end if;
  if not coalesce(show_stats <@ array['hikes', 'distance', 'climb', 'moving', 'done'], true) then
    raise sqlstate 'PT400' using message = 'stats';
  end if;
  update public.community_members m set
    profile_public = coalesce(make_public, m.profile_public),
    stats = coalesce(show_stats, m.stats),
    reply_emails = coalesce(email_replies, m.reply_emails)
  where m.user_id = me;
  return public.community_me();
end;
$$;

create function public.community_block(member_id text, blocked boolean) returns void
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := public.community_join();
  them uuid;
begin
  select m.user_id into them from public.community_members m where m.id = member_id and not m.staff;
  if them is null or them = me then raise sqlstate 'PT404' using message = 'gone'; end if;
  if community_block.blocked then
    insert into public.community_blocks values (me, them) on conflict do nothing;
  else
    delete from public.community_blocks b where b.blocker = me and b.blocked = them;
  end if;
end;
$$;

-- --- Posting ---------------------------------------------------------------------------------------------

create function public.community_create(kind text, title text, body text, app_version text default null, photos uuid[] default '{}')
returns bigint
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := public.community_writer();
  made bigint;
begin
  if public.community_name(me) = 'Member' then raise sqlstate 'PT409' using message = 'name'; end if;
  perform public.community_take(me, 'post', 5);
  insert into public.community_posts (user_id, kind, title, body, app_version, emailed_at)
  values (me, community_create.kind, regexp_replace(public.community_clean(community_create.title), '\s+', ' ', 'g'),
    public.community_clean(community_create.body), nullif(public.community_clean(community_create.app_version), ''),
    -- Our own posts aren't news to us.
    case when public.community_is_staff(me) then '-infinity'::timestamptz end)
  returning id into made;
  perform public.community_attach(me, photos, made, null);
  insert into public.community_votes (post_id, user_id) values (made, me);
  return made;
exception when check_violation or not_null_violation then
  raise sqlstate 'PT400' using message = 'text';
end;
$$;

create function public.community_reply(post bigint, body text, photos uuid[] default '{}') returns bigint
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := public.community_writer();
  target public.community_posts;
  made bigint;
begin
  if public.community_name(me) = 'Member' then raise sqlstate 'PT409' using message = 'name'; end if;
  select * into target from public.community_posts p where p.id = post;
  if target.id is null or (target.hidden and not public.community_is_staff(me)) then
    raise sqlstate 'PT404' using message = 'gone';
  end if;
  if target.locked and not public.community_is_staff(me) then raise sqlstate 'PT423' using message = 'locked'; end if;
  perform public.community_take(me, 'reply', 30);
  insert into public.community_replies (post_id, user_id, body)
  values (post, me, public.community_clean(community_reply.body)) returning id into made;
  perform public.community_attach(me, photos, null, made);
  update public.community_posts p set active_at = now() where p.id = post;
  insert into public.community_notices (user_id, post_id, reply_id)
  select target.user_id, target.id, made where target.user_id <> me
    and exists (select 1 from public.community_members m where m.user_id = target.user_id and m.reply_emails)
    and not exists (select 1 from public.community_blocks b where b.blocker = target.user_id and b.blocked = me);
  return made;
exception when check_violation then
  raise sqlstate 'PT400' using message = 'text';
end;
$$;

-- Returns the votes now.
create function public.community_vote(post bigint, vote boolean) returns integer
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := public.community_writer();
  total integer;
begin
  if not exists (select 1 from public.community_posts p where p.id = post and not p.hidden and p.merged_into is null) then
    raise sqlstate 'PT404' using message = 'gone';
  end if;
  if vote then
    perform public.community_take(me, 'vote', 100);
    insert into public.community_votes (post_id, user_id) values (post, me) on conflict do nothing;
  else
    delete from public.community_votes v where v.post_id = post and v.user_id = me;
  end if;
  select p.votes into total from public.community_posts p where p.id = post;
  return total;
end;
$$;

-- The author's own, or anyone's by staff. Give one of the two. A post goes with its replies.
create function public.community_delete(post bigint default null, reply bigint default null) returns void
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := public.community_join();
  staff boolean := public.community_is_staff(me);
begin
  if reply is not null then
    delete from public.community_replies r where r.id = reply and (r.user_id = me or staff);
  else
    delete from public.community_posts p where p.id = post and (p.user_id = me or staff);
  end if;
  if not found then raise sqlstate 'PT404' using message = 'gone'; end if;
end;
$$;

-- Three members' reports hide a post or a reply until staff look; a member is only looked at.
create function public.community_report(
  reason text, post bigint default null, reply bigint default null, member_id text default null, note text default ''
) returns void
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := public.community_writer();
  them uuid;
begin
  if num_nonnulls(post, reply, member_id) <> 1
    or coalesce(community_report.reason, '') not in ('offensive', 'spam', 'private', 'unsafe', 'other') then
    raise sqlstate 'PT400' using message = 'reason';
  end if;
  if post is not null then
    select p.user_id into them from public.community_posts p where p.id = post and not p.hidden;
  elsif reply is not null then
    select r.user_id into them from public.community_replies r where r.id = reply and not r.hidden;
  else
    select m.user_id into them from public.community_members m where m.id = member_id;
  end if;
  if them is null or them = me then raise sqlstate 'PT404' using message = 'gone'; end if;
  perform public.community_take(me, 'report', 20);
  insert into public.community_reports (reporter, post_id, reply_id, member, reason, note)
  values (me, post, reply, case when member_id is not null then them end, community_report.reason,
    left(public.community_clean(community_report.note), 300))
  on conflict do nothing;
  if public.community_is_staff(them) then return; end if;
  if post is not null and (select count(*) from public.community_reports r where r.post_id = post and r.resolved_at is null) >= 3 then
    update public.community_posts p set hidden = true where p.id = post;
  elsif reply is not null and (select count(*) from public.community_reports r where r.reply_id = reply and r.resolved_at is null) >= 3 then
    update public.community_replies r set hidden = true where r.id = reply;
  end if;
end;
$$;

-- The share Worker, as the member, around writing the file.
create function public.community_photo_reserve(photo uuid, bytes integer) returns void
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := public.community_writer();
begin
  perform public.community_take(me, 'photo', 40);
  insert into public.community_photos (id, user_id, bytes) values (photo, me, community_photo_reserve.bytes);
exception when unique_violation or check_violation then
  raise sqlstate 'PT400' using message = 'photos';
end;
$$;

create function public.community_photo_stored(photo uuid) returns boolean
language sql security definer set search_path = '' as $$
  with done as (update public.community_photos p set stored = true where p.id = photo and p.user_id = auth.uid() returning 1)
  select exists (select 1 from done);
$$;

revoke all on function public.community_me, public.community_save, public.community_block, public.community_create,
  public.community_reply, public.community_vote, public.community_delete, public.community_report,
  public.community_photo_reserve, public.community_photo_stored from public, anon;
grant execute on function public.community_me, public.community_save, public.community_block, public.community_create,
  public.community_reply, public.community_vote, public.community_delete, public.community_report,
  public.community_photo_reserve, public.community_photo_stored to authenticated;

-- --- Staff -----------------------------------------------------------------------------------------------

-- hide, show: a post or a reply, which also decides its reports. lock, unlock, status, merge: a post. ban, unban,
-- dismiss (its reports are decided): a member; ban with the value 'hide' also hides everything they posted.
create function public.community_moderate(
  action text, post bigint default null, reply bigint default null, member_id text default null, value text default null
) returns void
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := auth.uid();
  them uuid;
  target bigint;
  was text;
  author uuid;
begin
  if not public.community_is_staff(me) then raise sqlstate '42501' using message = 'Staff only'; end if;
  if action in ('hide', 'show') and reply is not null then
    update public.community_replies r set hidden = (action = 'hide') where r.id = reply;
    if not found then raise sqlstate 'PT404' using message = 'gone'; end if;
    update public.community_reports r set resolved_at = now() where r.reply_id = reply and r.resolved_at is null;
  elsif action in ('hide', 'show', 'lock', 'unlock', 'status', 'merge') then
    select p.status, p.user_id into was, author from public.community_posts p where p.id = post for update;
    if not found then raise sqlstate 'PT404' using message = 'gone'; end if;
    if action in ('hide', 'show') then
      update public.community_posts p set hidden = (action = 'hide') where p.id = post;
      update public.community_reports r set resolved_at = now() where r.post_id = post and r.resolved_at is null;
    elsif action in ('lock', 'unlock') then
      update public.community_posts p set locked = (action = 'lock') where p.id = post;
    elsif action = 'status' then
      update public.community_posts p set status = nullif(value, '') where p.id = post;
      if nullif(value, '') is not null and nullif(value, '') is distinct from was then
        update public.community_posts p set active_at = now() where p.id = post;
        insert into public.community_notices (user_id, post_id)
        select author, post where author <> me
          and exists (select 1 from public.community_members m where m.user_id = author and m.reply_emails);
      end if;
    else
      -- Into the post named, or the one that was itself merged into. Votes count there; the discussion stays here to read.
      select coalesce(p.merged_into, p.id) into target from public.community_posts p
      where p.id = case when value ~ '^\d{1,15}$' then value::bigint end;
      if target is null or target = post then raise sqlstate 'PT400' using message = 'merge'; end if;
      insert into public.community_votes (post_id, user_id)
      select target, v.user_id from public.community_votes v where v.post_id = post on conflict do nothing;
      update public.community_posts p set merged_into = target, locked = true where p.id = post;
      update public.community_posts p set merged_into = target where p.merged_into = post;
    end if;
  elsif action in ('ban', 'unban', 'dismiss') then
    select m.user_id into them from public.community_members m where m.id = member_id and not m.staff;
    if them is null then raise sqlstate 'PT404' using message = 'gone'; end if;
    if action <> 'dismiss' then
      update public.community_members m set banned_at = case when action = 'ban' then now() end where m.user_id = them;
    end if;
    if action = 'ban' and value = 'hide' then
      update public.community_posts p set hidden = true where p.user_id = them;
      update public.community_replies r set hidden = true where r.user_id = them;
      update public.community_reports r set resolved_at = now() where r.resolved_at is null and (
        r.post_id in (select p.id from public.community_posts p where p.user_id = them)
        or r.reply_id in (select y.id from public.community_replies y where y.user_id = them));
    end if;
    update public.community_reports r set resolved_at = now() where r.member = them and r.resolved_at is null;
  else
    raise sqlstate 'PT400' using message = 'action';
  end if;
exception when check_violation then
  raise sqlstate 'PT400' using message = 'status';
end;
$$;

-- What's waiting for a decision, most reported first, and who is banned.
create function public.community_queue() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
begin
  if not public.community_is_staff(auth.uid()) then raise sqlstate '42501' using message = 'Staff only'; end if;
  return jsonb_build_object(
    'reports', coalesce((
      select jsonb_agg(jsonb_strip_nulls(jsonb_build_object(
        'post', coalesce(q.post_id, y.post_id), 'reply', q.reply_id, 'member', case when q.member is not null then true end,
        'text', coalesce(p.title, left(y.body, 200)), 'hidden', coalesce(p.hidden, y.hidden),
        'author', public.community_author(coalesce(q.member, p.user_id, y.user_id), auth.uid()), 'said', q.said
      )) order by q.n desc, q.newest desc)
      from (
        select r.post_id, r.reply_id, r.member, count(*) as n, max(r.reported_at) as newest,
          jsonb_agg(jsonb_build_object('reason', r.reason, 'note', r.note, 'at', r.reported_at) order by r.reported_at) as said
        from public.community_reports r where r.resolved_at is null
        group by r.post_id, r.reply_id, r.member
      ) q left join public.community_posts p on p.id = q.post_id left join public.community_replies y on y.id = q.reply_id
    ), '[]'::jsonb),
    'banned', coalesce((
      select jsonb_agg(public.community_author(m.user_id, auth.uid()) order by m.banned_at desc)
      from public.community_members m where m.banned_at is not null
    ), '[]'::jsonb));
end;
$$;
revoke all on function public.community_moderate, public.community_queue from public, anon;
grant execute on function public.community_moderate, public.community_queue to authenticated;

-- --- The share Worker's side (keyed, as for trip reports) ------------------------------------------------

create function public.community_photo_purges_due(worker_key text, max_items integer default 500) returns setof uuid
language plpgsql security definer set search_path = '' as $$
begin
  if not public.trip_reports_worker_key_ok(worker_key) then raise sqlstate '42501' using message = 'Not allowed'; end if;
  return query select p.id from public.community_photo_purges p order by p.queued_at limit least(max_items, 1000);
end;
$$;
create function public.community_photos_purged(worker_key text, ids uuid[]) returns void
language plpgsql security definer set search_path = '' as $$
begin
  if not public.trip_reports_worker_key_ok(worker_key) then raise sqlstate '42501' using message = 'Not allowed'; end if;
  delete from public.community_photo_purges p where p.id = any (ids);
end;
$$;
revoke all on function public.community_photo_purges_due, public.community_photos_purged from public;
grant execute on function public.community_photo_purges_due, public.community_photos_purged to anon, authenticated;

-- --- Emails and pictures (Edge Functions, service role) --------------------------------------------------

-- The board shares Resend's daily allowance with overdue alerts and sign-in codes, so it takes a small part of it:
-- one email to us an hour, and this many to members a day. What's left over waits for the next day.
create function public.community_daily_emails() returns integer
language sql immutable set search_path = '' as $$ select 40; $$;

-- Everything new for support, for one email. Nothing within an hour of the last one.
create function public.claim_community_support(max_items integer default 50) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  posts jsonb;
  reports jsonb;
begin
  if exists (select 1 from public.community_posts p where p.emailed_at > now() - interval '1 hour')
    or exists (select 1 from public.community_reports r where r.emailed_at > now() - interval '1 hour') then
    return null;
  end if;
  with claimed as (
    update public.community_posts p set claimed_until = now() + interval '2 minutes'
    where p.id in (
      select x.id from public.community_posts x
      where x.emailed_at is null and (x.claimed_until is null or x.claimed_until < now())
      order by x.id limit max_items for update skip locked)
    returning p.*
  )
  select jsonb_agg(jsonb_build_object('id', c.id, 'kind', c.kind, 'title', c.title, 'body', left(c.body, 500),
    'app_version', c.app_version, 'author', public.community_name(c.user_id)) order by c.id) into posts from claimed c;
  with claimed as (
    update public.community_reports r set claimed_until = now() + interval '2 minutes'
    where r.id in (
      select x.id from public.community_reports x
      where x.emailed_at is null and (x.claimed_until is null or x.claimed_until < now())
      order by x.id limit max_items for update skip locked)
    returning r.*
  )
  select jsonb_agg(jsonb_build_object('id', c.id, 'reason', c.reason, 'note', c.note,
    'about', case when c.post_id is not null then 'post' when c.reply_id is not null then 'reply' else 'member' end,
    'text', coalesce(p.title, left(y.body, 200), public.community_name(c.member)),
    'hidden', coalesce(p.hidden, y.hidden, false)) order by c.id) into reports
  from claimed c left join public.community_posts p on p.id = c.post_id left join public.community_replies y on y.id = c.reply_id;
  if posts is null and reports is null then return null; end if;
  return jsonb_build_object('posts', coalesce(posts, '[]'::jsonb), 'reports', coalesce(reports, '[]'::jsonb));
end;
$$;
create function public.done_community_support(posts bigint[], reports bigint[]) returns void
language sql security definer set search_path = '' as $$
  update public.community_posts p set emailed_at = now() where p.id = any (posts);
  update public.community_reports r set emailed_at = now() where r.id = any (reports);
$$;

-- One email for each member and post with something new: at most one an hour for the same post, three tries, and only
-- while the member still wants them and the reply still shows.
create function public.claim_community_notices(max_emails integer default 10)
  returns table (ids bigint[], email text, post_id bigint, title text, status text, replies integer, stop_token uuid)
language plpgsql security definer set search_path = '' as $$
declare
  room integer;
begin
  delete from public.community_notices n where n.emailed_at is null and (n.claimed_until is null or n.claimed_until < now()) and (
    n.attempts >= 3
    or not exists (select 1 from public.community_members m where m.user_id = n.user_id and m.reply_emails)
    or exists (select 1 from public.community_posts p where p.id = n.post_id and p.hidden)
    or exists (select 1 from public.community_replies r where r.id = n.reply_id and r.hidden));
  select public.community_daily_emails() - count(*) into room
  from (select distinct n.user_id, n.post_id, n.emailed_at from public.community_notices n where n.emailed_at > now() - interval '1 day') sent;
  return query
  with due as (
    select n.user_id, n.post_id from public.community_notices n
    where n.emailed_at is null and (n.claimed_until is null or n.claimed_until < now())
      and not exists (select 1 from public.community_notices s
        where s.user_id = n.user_id and s.post_id = n.post_id and s.emailed_at > now() - interval '1 hour')
    group by n.user_id, n.post_id order by min(n.created_at) limit greatest(least(max_emails, room), 0)
  ), claimed as (
    update public.community_notices n set claimed_until = now() + interval '2 minutes', attempts = n.attempts + 1
    from due d where n.user_id = d.user_id and n.post_id = d.post_id and n.emailed_at is null
    returning n.*
  )
  select array_agg(c.id order by c.id), u.email::text, p.id, p.title,
    case when bool_or(c.reply_id is null) then p.status end, count(c.reply_id)::integer, m.stop_token
  from claimed c join public.community_posts p on p.id = c.post_id join auth.users u on u.id = c.user_id
    join public.community_members m on m.user_id = c.user_id
  where u.email is not null
  group by c.user_id, u.email, p.id, m.stop_token;
end;
$$;
create function public.done_community_notices(ids bigint[]) returns void
language sql security definer set search_path = '' as $$
  update public.community_notices n set emailed_at = now() where n.id = any (ids);
$$;

-- Where a public profile's picture is; null if there's none to show.
create function public.community_picture_path(member_id text) returns text
language sql stable security definer set search_path = '' as $$
  select p.avatar_path from public.community_members m join public.profiles p on p.user_id = m.user_id
  where m.id = member_id and m.profile_public and m.banned_at is null and not m.staff;
$$;
revoke all on function public.community_daily_emails, public.claim_community_support, public.done_community_support,
  public.claim_community_notices, public.done_community_notices, public.community_picture_path from public, anon, authenticated;
grant execute on function public.claim_community_support, public.done_community_support, public.claim_community_notices,
  public.done_community_notices, public.community_picture_path to service_role;

-- --- Clean-up --------------------------------------------------------------------------------------------

create function public.purge_community() returns void
language sql security definer set search_path = '' as $$
  delete from public.community_photos p where p.post_id is null and p.reply_id is null and p.created_at < now() - interval '1 day';
  delete from public.community_actions a where a.at < now() - interval '1 day';
  delete from public.community_notices n where n.emailed_at < now() - interval '7 days';
$$;
revoke all on function public.purge_community from public, anon, authenticated;
select cron.schedule('ridgeline-purge-community', '7 4 * * *', $$ select public.purge_community(); $$);
