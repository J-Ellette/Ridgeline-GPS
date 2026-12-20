-- Security fixes from the December 20 review of GitHub's code scanning alerts.
--
-- 1. Profile pictures. avatar_path only had to start with the owner's id, so "<own id>/../<other id>/avatar.jpg"
--    passed, and the member-picture function (which reads storage with the service key) would follow it to another
--    account's private picture. The app and the website only ever store "<owner id>/avatar.jpg", so that is now the
--    one path allowed, and the lookup checks it again.
-- 2. Trip plans. Any account could make any number of plans with any contact address and a return time already
--    past, and each one queued an overdue email within five minutes: a way to flood someone's inbox and to hold up
--    real alerts behind the fakes. A new plan must now end in the future (plans are only made online, just before a
--    hike), and an account may make 10 plans a day and have 3 waiting at once.

-- --- 1. Profile pictures ----------------------------------------------------------------------------------

update public.profiles set avatar_path = null
where avatar_path is not null and avatar_path <> user_id::text || '/avatar.jpg';
-- The old rule uses two columns, so Postgres named it profiles_check.
alter table public.profiles drop constraint if exists profiles_check;
alter table public.profiles drop constraint if exists profiles_avatar_path_check;
alter table public.profiles add constraint profiles_avatar_path_check
  check (avatar_path is null or avatar_path = user_id::text || '/avatar.jpg');

create or replace function public.community_picture_path(member_id text) returns text
language sql stable security definer set search_path = '' as $$
  select p.user_id::text || '/avatar.jpg' from public.community_members m join public.profiles p on p.user_id = m.user_id
  where m.id = member_id and m.profile_public and m.banned_at is null and not m.staff
    and p.avatar_path = p.user_id::text || '/avatar.jpg';
$$;
revoke all on function public.community_picture_path from public, anon, authenticated;
grant execute on function public.community_picture_path to service_role;

-- --- 2. Trip plans ----------------------------------------------------------------------------------------

-- PT429 makes PostgREST answer HTTP 429, which the app shows as "too many tries".
create function public.limit_trip_plans() returns trigger
  language plpgsql set search_path = '' as $$
begin
  if new.return_by <= now() then
    raise sqlstate '23514' using message = 'The return time has already passed';
  end if;
  -- One account's plans are counted one insert at a time, so two at once can't both slip under the limit.
  perform pg_advisory_xact_lock(hashtextextended('trip_plans:' || new.owner_id::text, 0));
  if (select count(*) from public.trip_plans
      where owner_id = new.owner_id and created_at > now() - interval '1 day') >= 10 then
    raise sqlstate 'PT429' using message = 'Too many trip plans today';
  end if;
  -- Waiting: not checked in or cancelled, and not yet past its alert time.
  if (select count(*) from public.trip_plans
      where owner_id = new.owner_id and status = 'planned' and alert_queued_at is null
        and now() < return_by + make_interval(mins => alert_after_minutes)) >= 3 then
    raise sqlstate 'PT429' using message = 'Too many open trip plans';
  end if;
  return new;
end;
$$;
create trigger limit_trip_plans before insert on public.trip_plans
  for each row execute function public.limit_trip_plans();
