-- Session W5B: messages between members (ridgelinegps.com/messages).
--
-- Off until a member turns them on, which takes a birth date showing they're 18 or over. The date is checked and never
-- stored: community_members.adult says only that it was. A first message to someone new is a request: one message, until
-- they accept or answer. Ignoring and blocking are silent: whoever wrote sees nothing different, or the same "isn't
-- taking messages" as when the other has them turned off.
--
-- A conversation has members in rows of their own, each with where they've read to, so a group (planned, not
-- scheduled) is another kind with more rows. What's only true of two people is marked "direct".
--
-- As on the board, tables are closed, members are known by community_members.id, and refusals are PT4xx with a word.
-- Staff can't read conversations. A report carries a copy of the latest messages, and that copy is all staff see.

alter table public.community_members
  add column adult boolean not null default false,
  add column messages_on boolean not null default false check (adult or not messages_on),
  add column message_emails boolean not null default false;

create table public.community_conversations (
  id uuid primary key default gen_random_uuid(),
  kind text not null default 'direct' check (kind in ('direct')),
  -- Direct: both accounts, in order, so two people have one conversation however it starts. Null once one is deleted.
  pair text unique,
  created_at timestamptz not null default now(),
  active_at timestamptz not null default now()
);

create table public.community_conversation_members (
  conversation_id uuid not null references public.community_conversations on delete cascade,
  user_id uuid not null references auth.users on delete cascade,
  -- active: writes freely. asked: sent a request and waits. request: has one to answer. ignored: chose not to.
  state text not null check (state in ('active', 'asked', 'request', 'ignored')),
  read_to bigint not null default 0,
  -- Deleted for this member, up to here.
  cleared_to bigint not null default 0,
  emailed_to bigint not null default 0,
  primary key (conversation_id, user_id)
);
create index community_conversation_members_user on public.community_conversation_members (user_id);

create table public.community_messages (
  id bigint generated always as identity primary key,
  conversation_id uuid not null references public.community_conversations on delete cascade,
  sender uuid not null references auth.users on delete cascade,
  body text not null check (char_length(body) between 1 and 2000),
  sent_at timestamptz not null default now()
);
create index community_messages_conversation on public.community_messages (conversation_id, id);
create index community_messages_sender on public.community_messages (sender);

-- A deleted account's id doesn't stay behind in the other's conversation.
create function public.community_member_left() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  update public.community_conversations c set pair = null where c.id = old.conversation_id and c.pair is not null;
  return null;
end;
$$;
create trigger community_member_left after delete on public.community_conversation_members
  for each row execute function public.community_member_left();

-- A conversation that was reported: [{them, body, at}], as the reporter saw it. Goes 90 days after staff decide.
alter table public.community_reports add column messages jsonb;

alter table public.community_conversations enable row level security;
alter table public.community_conversation_members enable row level security;
alter table public.community_messages enable row level security;
revoke all on public.community_conversations, public.community_conversation_members, public.community_messages from anon, authenticated;

-- --- Small parts -----------------------------------------------------------------------------------------

-- Would a message from [me] reach [them]? No if either has messages off, is banned, or blocked the other.
create function public.community_reaches(me uuid, them uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select me <> them
    and (select count(*) from public.community_members m where m.user_id in (me, them) and m.messages_on and m.banned_at is null) = 2
    and not exists (select 1 from public.community_blocks b
      where (b.blocker = me and b.blocked = them) or (b.blocker = them and b.blocked = me));
$$;

-- Conversations with something new for [member].
create function public.community_unread(member uuid) returns integer
language sql stable security definer set search_path = '' as $$
  select count(*)::integer from public.community_conversation_members c
  where c.user_id = member and c.state in ('active', 'request')
    and exists (select 1 from public.community_messages x
      where x.conversation_id = c.conversation_id and x.id > greatest(c.read_to, c.cleared_to) and x.sender <> member)
    and not exists (select 1 from public.community_conversation_members o join public.community_blocks b on b.blocked = o.user_id
      where o.conversation_id = c.conversation_id and b.blocker = member);
$$;

-- As in Session W5A, and "messages" when the viewer could write to them.
create or replace function public.community_author(author uuid, viewer uuid) returns jsonb
language sql stable security definer set search_path = '' as $$
  select jsonb_strip_nulls(jsonb_build_object(
    'name', public.community_name(author),
    'staff', case when m.staff then true end,
    'id', case when not m.staff then m.id end,
    'public', case when m.profile_public and m.banned_at is null and not m.staff then true end,
    'banned', case when m.banned_at is not null and public.community_is_staff(viewer) then true end,
    'blocked', case when exists (select 1 from public.community_blocks b where b.blocker = viewer and b.blocked = author) then true end,
    'messages', case when not m.staff and public.community_reaches(viewer, author) then true end
  )) from public.community_members m where m.user_id = author;
$$;

-- As in Session W5A, with the messages settings and how many conversations have something new.
create or replace function public.community_me() returns jsonb
language sql stable security definer set search_path = '' as $$
  select jsonb_build_object(
    'id', m.id, 'shown_as', public.community_name(u.id), 'named', public.community_name(u.id) <> 'Member',
    'public', coalesce(m.profile_public, false), 'stats', coalesce(m.stats, '{}'), 'reply_emails', coalesce(m.reply_emails, false),
    'staff', coalesce(m.staff, false), 'banned', m.banned_at is not null,
    'adult', coalesce(m.adult, false), 'messages_on', coalesce(m.messages_on, false), 'message_emails', coalesce(m.message_emails, false),
    'unread', public.community_unread(u.id),
    'blocked', coalesce((
      select jsonb_agg(jsonb_build_object('id', x.id, 'name', public.community_name(x.user_id)) order by b.blocked_at)
      from public.community_blocks b join public.community_members x on x.user_id = b.blocked where b.blocker = u.id
    ), '[]'::jsonb))
  from (select auth.uid() as id) u left join public.community_members m on m.user_id = u.id
  where u.id is not null;
$$;

-- Writes a message from [me], who is in the conversation, if it may go.
create function public.community_deliver(me uuid, conversation uuid, body text) returns bigint
language plpgsql security definer set search_path = '' as $$
declare
  mine text;
  them uuid;
  made bigint;
begin
  -- One at a time in a conversation, so a request can't be followed by a second message sent at once.
  perform 1 from public.community_conversations c where c.id = conversation for update;
  select c.state into mine from public.community_conversation_members c where c.conversation_id = conversation and c.user_id = me;
  if mine is null then raise sqlstate 'PT404' using message = 'gone'; end if;
  select c.user_id into them from public.community_conversation_members c where c.conversation_id = conversation and c.user_id <> me;
  if them is null or not public.community_reaches(me, them) then raise sqlstate 'PT409' using message = 'closed'; end if;
  if mine = 'asked' then raise sqlstate 'PT409' using message = 'waiting'; end if;
  perform public.community_take(me, 'message', 300);
  insert into public.community_messages (conversation_id, sender, body)
  values (conversation, me, public.community_clean(community_deliver.body)) returning id into made;
  -- Answering a request accepts it.
  if mine in ('request', 'ignored') then
    update public.community_conversation_members c set state = 'active' where c.conversation_id = conversation;
  end if;
  update public.community_conversation_members c set read_to = made where c.conversation_id = conversation and c.user_id = me;
  update public.community_conversations c set active_at = now() where c.id = conversation;
  return made;
exception when check_violation then
  raise sqlstate 'PT400' using message = 'message';
end;
$$;

-- The member, if they may write: not banned, and with messages on.
create function public.community_messenger() returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := public.community_writer();
begin
  if not exists (select 1 from public.community_members m where m.user_id = me and m.messages_on) then
    raise sqlstate 'PT409' using message = 'off';
  end if;
  return me;
end;
$$;
revoke all on function public.community_reaches, public.community_unread, public.community_deliver, public.community_messenger,
  public.community_member_left
  from public, anon, authenticated;

-- --- Settings --------------------------------------------------------------------------------------------

-- Null leaves a setting as it is. Turning messages on the first time needs [birth]; under 18, the answer simply comes
-- back with adult still false. Two dates a day may be tried, so a typing mistake isn't the end of it.
create function public.community_messages_save(turn_on boolean default null, birth date default null, emails boolean default null) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := public.community_join();
begin
  if turn_on then
    perform public.community_writer();
    if public.community_name(me) = 'Member' then raise sqlstate 'PT409' using message = 'name'; end if;
    if not exists (select 1 from public.community_members m where m.user_id = me and m.adult) then
      if birth is null or birth > current_date or birth < current_date - interval '120 years' then
        raise sqlstate 'PT400' using message = 'birth';
      end if;
      perform pg_advisory_xact_lock(hashtext('community:' || me::text));
      if (select count(*) from public.community_actions a where a.user_id = me and a.action = 'age' and a.at > now() - interval '1 day') >= 2 then
        raise sqlstate 'PT429' using message = 'limit';
      end if;
      insert into public.community_actions (user_id, action) values (me, 'age');
      if birth > current_date - interval '18 years' then return public.community_me(); end if;
    end if;
  end if;
  update public.community_members m set
    adult = m.adult or coalesce(turn_on, false),
    messages_on = coalesce(turn_on, m.messages_on),
    message_emails = coalesce(emails, m.message_emails)
  where m.user_id = me;
  return public.community_me();
end;
$$;

-- --- Reading ---------------------------------------------------------------------------------------------

-- The member's conversations, latest first; not ignored or deleted ones, nor with someone they blocked.
create function public.community_conversations() returns jsonb
language sql stable security definer set search_path = '' as $$
  select coalesce(jsonb_agg(jsonb_build_object(
    'id', q.id, 'state', q.state, 'with', coalesce(public.community_author(q.them, auth.uid()), '{"name": "Former member"}'::jsonb),
    'last', jsonb_build_object('text', left(q.body, 120), 'mine', q.sender = auth.uid(), 'at', q.sent_at),
    'unread', q.unread) order by q.last desc), '[]'::jsonb)
  from (
    select c.id, me.state, o.user_id as them, l.id as last, l.body, l.sender, l.sent_at,
      (me.state in ('active', 'request') and exists (select 1 from public.community_messages x
        where x.conversation_id = c.id and x.id > greatest(me.read_to, me.cleared_to) and x.sender <> me.user_id)) as unread
    from public.community_conversation_members me
      join public.community_conversations c on c.id = me.conversation_id
      left join public.community_conversation_members o on o.conversation_id = c.id and o.user_id <> me.user_id
      join lateral (select * from public.community_messages x where x.conversation_id = c.id and x.id > me.cleared_to order by x.id desc limit 1) l on true
    where me.user_id = auth.uid() and me.state <> 'ignored'
      and not exists (select 1 from public.community_blocks b where b.blocker = me.user_id and b.blocked = o.user_id)
    order by l.id desc limit 200
  ) q;
$$;

-- One of the member's conversations with its latest 50 messages, or the 50 before message [before]; null if it isn't theirs.
create function public.community_conversation(conversation uuid, before bigint default null) returns jsonb
language sql stable security definer set search_path = '' as $$
  select jsonb_build_object(
    'id', me.conversation_id, 'state', me.state,
    'with', coalesce(public.community_author(o.user_id, me.user_id), '{"name": "Former member"}'::jsonb),
    'open', coalesce(public.community_reaches(me.user_id, o.user_id), false),
    'messages', coalesce((
      select jsonb_agg(jsonb_build_object('id', x.id, 'body', x.body, 'mine', x.sender = me.user_id, 'at', x.sent_at) order by x.id)
      from (select * from public.community_messages y where y.conversation_id = me.conversation_id and y.id > me.cleared_to
        and (before is null or y.id < before) order by y.id desc limit 50) x
    ), '[]'::jsonb),
    'more', (select count(*) > 50 from (select 1 from public.community_messages y where y.conversation_id = me.conversation_id
      and y.id > me.cleared_to and (before is null or y.id < before) limit 51) z))
  from public.community_conversation_members me
    left join public.community_conversation_members o on o.conversation_id = me.conversation_id and o.user_id <> me.user_id
  where me.conversation_id = conversation and me.user_id = auth.uid();
$$;

-- Before writing to a member: their name and the conversation there already is; null if a message wouldn't reach them.
create function public.community_find(member_id text) returns jsonb
language sql stable security definer set search_path = '' as $$
  select jsonb_build_object('name', public.community_name(m.user_id), 'conversation', (select c.id from public.community_conversations c
      where c.pair = least(auth.uid(), m.user_id) || ':' || greatest(auth.uid(), m.user_id)
        and exists (select 1 from public.community_messages x join public.community_conversation_members me
          on me.conversation_id = x.conversation_id and me.user_id = auth.uid()
          where x.conversation_id = c.id and x.id > me.cleared_to and me.state <> 'ignored')))
  from public.community_members m
  where m.id = member_id and not m.staff and public.community_reaches(auth.uid(), m.user_id);
$$;

create function public.community_read(conversation uuid, message bigint) returns void
language sql security definer set search_path = '' as $$
  update public.community_conversation_members c set read_to = greatest(c.read_to,
    (select max(x.id) from public.community_messages x where x.conversation_id = conversation and x.id <= message))
  where c.conversation_id = conversation and c.user_id = auth.uid();
$$;

-- --- Writing ---------------------------------------------------------------------------------------------

-- To a member by their id: goes on with the conversation there is, or sends a request. Returns the conversation.
create function public.community_write_to(member_id text, body text) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := public.community_messenger();
  them uuid;
  key text;
  found_one uuid;
begin
  select m.user_id into them from public.community_members m where m.id = member_id and not m.staff;
  if them is null or not public.community_reaches(me, them) then raise sqlstate 'PT409' using message = 'closed'; end if;
  key := least(me, them) || ':' || greatest(me, them);
  perform pg_advisory_xact_lock(hashtext('conversation:' || key));
  select c.id into found_one from public.community_conversations c where c.pair = key;
  if found_one is null then
    perform public.community_take(me, 'request', 10);
    insert into public.community_conversations (pair) values (key) returning id into found_one;
    insert into public.community_conversation_members (conversation_id, user_id, state) values (found_one, me, 'active'), (found_one, them, 'request');
    perform public.community_deliver(me, found_one, body);
    update public.community_conversation_members c set state = 'asked' where c.conversation_id = found_one and c.user_id = me;
  else
    perform public.community_deliver(me, found_one, body);
  end if;
  return found_one;
end;
$$;

create function public.community_send(conversation uuid, body text) returns bigint
language plpgsql security definer set search_path = '' as $$
begin
  return public.community_deliver(public.community_messenger(), conversation, body);
end;
$$;

-- A request: accept it, or ignore it, which whoever sent it isn't told.
create function public.community_answer(conversation uuid, accept boolean) returns void
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := public.community_messenger();
begin
  perform 1 from public.community_conversations c where c.id = conversation for update;
  update public.community_conversation_members c set state = case when accept then 'active' else 'ignored' end
  where c.conversation_id = conversation and c.user_id = me and c.state = 'request';
  if not found then raise sqlstate 'PT404' using message = 'gone'; end if;
  if accept then
    update public.community_conversation_members c set state = 'active' where c.conversation_id = conversation and c.state = 'asked';
  end if;
end;
$$;

-- The member's own message, for everyone in the conversation.
create function public.community_message_delete(message bigint) returns void
language plpgsql security definer set search_path = '' as $$
begin
  delete from public.community_messages x where x.id = message and x.sender = auth.uid();
  if not found then raise sqlstate 'PT404' using message = 'gone'; end if;
end;
$$;

-- The conversation so far, for this member only. What everyone in it has deleted goes for good with the daily clean-up.
create function public.community_conversation_delete(conversation uuid) returns void
language sql security definer set search_path = '' as $$
  update public.community_conversation_members c set cleared_to = coalesce(
    (select max(x.id) from public.community_messages x where x.conversation_id = conversation), c.cleared_to)
  where c.conversation_id = conversation and c.user_id = auth.uid();
$$;

-- Reports whoever else is in the conversation, with a copy of the latest 30 messages the reporter can see.
create function public.community_report_conversation(conversation uuid, reason text, note text default '') returns void
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := public.community_writer();
  them uuid;
  seen jsonb;
begin
  if coalesce(community_report_conversation.reason, '') not in ('offensive', 'spam', 'private', 'unsafe', 'other') then
    raise sqlstate 'PT400' using message = 'reason';
  end if;
  select o.user_id, (
    select jsonb_agg(jsonb_build_object('them', x.sender <> me, 'body', x.body, 'at', x.sent_at) order by x.id)
    from (select * from public.community_messages y where y.conversation_id = conversation and y.id > c.cleared_to order by y.id desc limit 30) x
  ) into them, seen
  from public.community_conversation_members c
    join public.community_conversation_members o on o.conversation_id = c.conversation_id and o.user_id <> c.user_id
  where c.conversation_id = conversation and c.user_id = me;
  if them is null or seen is null then raise sqlstate 'PT404' using message = 'gone'; end if;
  perform public.community_take(me, 'report', 20);
  -- Reported before: this takes its place, to be looked at again.
  insert into public.community_reports as r (reporter, member, reason, note, messages)
  values (me, them, community_report_conversation.reason, left(public.community_clean(community_report_conversation.note), 300), seen)
  on conflict (reporter, post_id, reply_id, member) do update set reason = excluded.reason, note = excluded.note,
    messages = excluded.messages, reported_at = now(), resolved_at = null, claimed_until = null, emailed_at = null;
end;
$$;

-- Staff: the messages sent with undecided reports about a member.
create function public.community_reported_messages(member_id text) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
begin
  if not public.community_is_staff(auth.uid()) then raise sqlstate '42501' using message = 'Staff only'; end if;
  return (select coalesce(jsonb_agg(r.messages order by r.reported_at), '[]'::jsonb)
    from public.community_reports r join public.community_members m on m.user_id = r.member
    where m.id = member_id and r.resolved_at is null and r.messages is not null);
end;
$$;

revoke all on function public.community_messages_save, public.community_conversations, public.community_conversation,
  public.community_find, public.community_read, public.community_write_to, public.community_send, public.community_answer,
  public.community_message_delete, public.community_conversation_delete, public.community_report_conversation,
  public.community_reported_messages from public, anon;
grant execute on function public.community_messages_save, public.community_conversations, public.community_conversation,
  public.community_find, public.community_read, public.community_write_to, public.community_send, public.community_answer,
  public.community_message_delete, public.community_conversation_delete, public.community_report_conversation,
  public.community_reported_messages to authenticated;

-- --- Emails ----------------------------------------------------------------------------------------------

-- What's left today of community_daily_emails(), which replies and messages share. Each email about messages is an
-- entry in community_actions, written when it's claimed, so one that fails counts too.
create function public.community_email_room() returns integer
language sql stable security definer set search_path = '' as $$
  select greatest(0, public.community_daily_emails()
    - (select count(*) from (select distinct n.user_id, n.post_id, n.emailed_at from public.community_notices n where n.emailed_at > now() - interval '1 day') sent)
    - (select count(*) from public.community_actions a where a.action = 'message_email' and a.at > now() - interval '1 day'))::integer;
$$;

-- One email for each member with messages they haven't seen after 5 minutes: at most one an hour and three a day. It
-- says how many conversations, never from whom or what.
create function public.claim_community_message_emails(max_emails integer default 10)
  returns table (member uuid, email text, conversations integer, requests integer, up_to bigint, stop_token uuid)
language plpgsql security definer set search_path = '' as $$
begin
  return query
  with fresh as (
    select c.user_id, count(*)::integer as n, (count(*) filter (where c.state = 'request'))::integer as asks, max(l.last) as last
    from public.community_conversation_members c
      join public.community_members m on m.user_id = c.user_id and m.messages_on and m.message_emails and m.banned_at is null
      join lateral (select max(x.id) as last from public.community_messages x where x.conversation_id = c.conversation_id
        and x.sender <> c.user_id and x.id > greatest(c.read_to, c.cleared_to, c.emailed_to) and x.sent_at < now() - interval '5 minutes') l on l.last is not null
    where c.state in ('active', 'request')
      and not exists (select 1 from public.community_conversation_members o join public.community_blocks b on b.blocked = o.user_id
        where o.conversation_id = c.conversation_id and b.blocker = c.user_id)
      and not exists (select 1 from public.community_actions a where a.user_id = c.user_id and a.action = 'message_email' and a.at > now() - interval '1 hour')
      and (select count(*) from public.community_actions a where a.user_id = c.user_id and a.action = 'message_email' and a.at > now() - interval '1 day') < 3
    group by c.user_id order by max(l.last) limit least(max_emails, public.community_email_room())
  ), logged as (
    insert into public.community_actions (user_id, action) select f.user_id, 'message_email' from fresh f returning 1
  )
  select f.user_id, u.email::text, f.n, f.asks, f.last, m.stop_token
  from fresh f join auth.users u on u.id = f.user_id join public.community_members m on m.user_id = f.user_id
  where u.email is not null;
end;
$$;
create function public.done_community_message_email(member uuid, up_to bigint) returns void
language sql security definer set search_path = '' as $$
  update public.community_conversation_members c set emailed_to = greatest(c.emailed_to, up_to) where c.user_id = member;
$$;

-- As in Session W5A, with the day's room shared with messages.
create or replace function public.claim_community_notices(max_emails integer default 10)
  returns table (ids bigint[], email text, post_id bigint, title text, status text, replies integer, stop_token uuid)
language plpgsql security definer set search_path = '' as $$
begin
  delete from public.community_notices n where n.emailed_at is null and (n.claimed_until is null or n.claimed_until < now()) and (
    n.attempts >= 3
    or not exists (select 1 from public.community_members m where m.user_id = n.user_id and m.reply_emails)
    or exists (select 1 from public.community_posts p where p.id = n.post_id and p.hidden)
    or exists (select 1 from public.community_replies r where r.id = n.reply_id and r.hidden));
  return query
  with due as (
    select n.user_id, n.post_id from public.community_notices n
    where n.emailed_at is null and (n.claimed_until is null or n.claimed_until < now())
      and not exists (select 1 from public.community_notices s
        where s.user_id = n.user_id and s.post_id = n.post_id and s.emailed_at > now() - interval '1 hour')
    group by n.user_id, n.post_id order by min(n.created_at) limit least(max_emails, public.community_email_room())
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

-- The link in an email stops both kinds.
create or replace function public.community_stop_emails(token uuid) returns boolean
language sql security definer set search_path = '' as $$
  with stopped as (update public.community_members m set reply_emails = false, message_emails = false where m.stop_token = token returning 1)
  select exists (select 1 from stopped);
$$;
revoke all on function public.community_email_room, public.claim_community_message_emails, public.done_community_message_email
  from public, anon, authenticated;
grant execute on function public.claim_community_message_emails, public.done_community_message_email to service_role;

-- --- Clean-up --------------------------------------------------------------------------------------------

-- As in Session W5A, and messages everyone left in the conversation has deleted. A conversation of two stays, empty, so
-- that deleting it doesn't let someone send a second request.
create or replace function public.purge_community() returns void
language sql security definer set search_path = '' as $$
  delete from public.community_photos p where p.post_id is null and p.reply_id is null and p.created_at < now() - interval '1 day';
  delete from public.community_actions a where a.at < now() - interval '1 day';
  delete from public.community_notices n where n.emailed_at < now() - interval '7 days';
  delete from public.community_messages x where not exists (
    select 1 from public.community_conversation_members c where c.conversation_id = x.conversation_id and c.cleared_to < x.id);
  delete from public.community_conversations c where not exists (select 1 from public.community_messages x where x.conversation_id = c.id)
    and (select count(*) from public.community_conversation_members m where m.conversation_id = c.id) < 2;
  update public.community_reports r set messages = null where r.messages is not null and r.resolved_at < now() - interval '90 days';
$$;
