-- Session 23: hazard reports from hikers.
--
-- A signed-in hiker reports a washout, closure, blowdown, snow, bear activity, a fire or something else at a
-- point, with an optional note and photo, for up to 30 days. Anyone (signed in or not) sees active reports
-- through hazards_in_area(), which never returns who sent one. Signed-in hikers say "still there" or "it's
-- cleared" (one vote each) and can flag a report as wrong or abusive; enough clears or flags hide it at once.
-- Old reports are deleted a month after they end; their photos go through storage_trash (send-alerts empties
-- it, since storage objects must be removed through the Storage API).

create table public.hazards (
  -- Made on the phone, so a report taken offline keeps its ID when it's sent later.
  id uuid primary key,
  user_id uuid not null default auth.uid() references auth.users on delete cascade,
  type text not null check (type in ('washout', 'closure', 'blowdown', 'snow', 'bear_activity', 'wildfire', 'other')),
  lat double precision not null check (lat between -90 and 90),
  lon double precision not null check (lon between -180 and 180),
  note text not null default '' check (char_length(note) <= 300),
  -- "<user id>/<hazard id>.jpg" in the public hazard-photos bucket, or null.
  photo_path text check (photo_path is null or photo_path like (user_id::text || '/%')),
  reported_at timestamptz not null default now(),
  expires_at timestamptz not null,
  confirms integer not null default 0,
  clears integer not null default 0,
  flags integer not null default 0,
  hidden boolean not null default false,
  constraint hazards_expiry check (expires_at > reported_at and expires_at <= reported_at + interval '30 days 1 hour')
);
create index hazards_where on public.hazards (lat, lon) where not hidden;
create index hazards_expires on public.hazards (expires_at);
create index hazards_user on public.hazards (user_id, reported_at);

alter table public.hazards enable row level security;
revoke all on public.hazards from anon, authenticated;
-- Hikers read their own rows directly (so they can delete them); everyone reads active ones via the function.
grant select, delete on public.hazards to authenticated;
grant insert (id, type, lat, lon, note, photo_path, expires_at) on public.hazards to authenticated;
create policy "Users read their own hazard reports" on public.hazards
  for select to authenticated using ((select auth.uid()) = user_id);
create policy "Users report hazards as themselves" on public.hazards
  for insert to authenticated with check ((select auth.uid()) = user_id);
create policy "Users take down their own hazard reports" on public.hazards
  for delete to authenticated using ((select auth.uid()) = user_id);

-- At most 15 reports a day per account, against spam. PT429 makes PostgREST answer HTTP 429.
create function public.limit_hazard_reports() returns trigger
  language plpgsql set search_path = '' as $$
begin
  if (select count(*) from public.hazards
      where user_id = new.user_id and reported_at > now() - interval '1 day') >= 15 then
    raise sqlstate 'PT429' using message = 'Too many hazard reports today';
  end if;
  new.reported_at := now();
  return new;
end;
$$;
create trigger limit_hazard_reports before insert on public.hazards
  for each row execute function public.limit_hazard_reports();

-- --- Votes and flags -----------------------------------------------------------------------------------

create table public.hazard_votes (
  hazard_id uuid not null references public.hazards on delete cascade,
  user_id uuid not null references auth.users on delete cascade,
  vote text not null check (vote in ('confirm', 'clear')),
  voted_at timestamptz not null default now(),
  primary key (hazard_id, user_id)
);
create table public.hazard_flags (
  hazard_id uuid not null references public.hazards on delete cascade,
  user_id uuid not null references auth.users on delete cascade,
  reason text not null check (reason in ('wrong', 'offensive', 'spam', 'private')),
  flagged_at timestamptz not null default now(),
  primary key (hazard_id, user_id)
);
create index hazard_votes_user on public.hazard_votes (user_id);
create index hazard_flags_user on public.hazard_flags (user_id);
-- Only through the functions below.
alter table public.hazard_votes enable row level security;
alter table public.hazard_flags enable row level security;
revoke all on public.hazard_votes, public.hazard_flags from anon, authenticated;

-- --- Reading -------------------------------------------------------------------------------------------

-- Active reports in a box (at most 500, newest first), with this caller's own vote and whether it's theirs.
create function public.hazards_in_area(south double precision, west double precision, north double precision, east double precision)
returns table (
  id uuid, type text, lat double precision, lon double precision, note text, photo_path text,
  reported_at timestamptz, expires_at timestamptz, confirms integer, clears integer, mine boolean, my_vote text
)
language sql stable security definer set search_path = '' as $$
  select h.id, h.type, h.lat, h.lon, h.note, h.photo_path, h.reported_at, h.expires_at, h.confirms, h.clears,
         h.user_id = auth.uid(),
         (select v.vote from public.hazard_votes v where v.hazard_id = h.id and v.user_id = auth.uid())
  from public.hazards h
  where not h.hidden and h.expires_at > now()
    and h.lat between south and north and h.lon between west and east
    and north - south <= 5 and east - west <= 5
  order by h.reported_at desc
  limit 500;
$$;
revoke all on function public.hazards_in_area from public;
grant execute on function public.hazards_in_area to anon, authenticated;

-- --- Voting and flagging -------------------------------------------------------------------------------

-- Hidden at once when clears outnumber confirms by 2 or more (the reporter counts as a confirm).
create function public.vote_hazard(hazard uuid, vote text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := auth.uid();
  owner uuid;
begin
  if me is null then raise sqlstate '42501' using message = 'Sign in first'; end if;
  if vote not in ('confirm', 'clear') then raise sqlstate '22023' using message = 'Unknown vote'; end if;
  select h.user_id into owner from public.hazards h where h.id = hazard and not h.hidden and h.expires_at > now();
  if not found then raise sqlstate 'P0002' using message = 'No such report'; end if;
  if owner = me then raise sqlstate '42501' using message = 'Your own report'; end if;
  insert into public.hazard_votes (hazard_id, user_id, vote) values (hazard, me, vote)
  on conflict (hazard_id, user_id) do update set vote = excluded.vote, voted_at = now();
  update public.hazards h set
    confirms = (select count(*) from public.hazard_votes v where v.hazard_id = hazard and v.vote = 'confirm'),
    clears = (select count(*) from public.hazard_votes v where v.hazard_id = hazard and v.vote = 'clear')
  where h.id = hazard;
  update public.hazards h set hidden = true where h.id = hazard and h.clears - h.confirms - 1 >= 1;
end;
$$;

-- Hidden at once after 3 flags; the owner can look at flagged reports in the SQL editor (README).
create function public.flag_hazard(hazard uuid, reason text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := auth.uid();
begin
  if me is null then raise sqlstate '42501' using message = 'Sign in first'; end if;
  if reason not in ('wrong', 'offensive', 'spam', 'private') then raise sqlstate '22023' using message = 'Unknown reason'; end if;
  if not exists (select 1 from public.hazards h where h.id = hazard) then
    raise sqlstate 'P0002' using message = 'No such report';
  end if;
  insert into public.hazard_flags (hazard_id, user_id, reason) values (hazard, me, reason)
  on conflict (hazard_id, user_id) do update set reason = excluded.reason, flagged_at = now();
  update public.hazards h set flags = (select count(*) from public.hazard_flags f where f.hazard_id = hazard)
  where h.id = hazard;
  update public.hazards h set hidden = true where h.id = hazard and h.flags >= 3;
end;
$$;
revoke all on function public.vote_hazard, public.flag_hazard from public, anon;
grant execute on function public.vote_hazard, public.flag_hazard to authenticated;

-- --- Photos --------------------------------------------------------------------------------------------

-- Public, so the map can show a photo to anyone, under a name nobody can guess. JPEG, 2 MB at most (the
-- app sends at most 1600 pixels, without EXIF, so no location or camera details).
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('hazard-photos', 'hazard-photos', true, 2097152, array['image/jpeg'])
on conflict (id) do nothing;

create policy "Users add their own hazard photos" on storage.objects
  for insert to authenticated
  with check (bucket_id = 'hazard-photos' and (storage.foldername(name))[1] = (select auth.uid())::text);
create policy "Users see their own hazard photo files" on storage.objects
  for select to authenticated
  using (bucket_id = 'hazard-photos' and (storage.foldername(name))[1] = (select auth.uid())::text);
create policy "Users delete their own hazard photos" on storage.objects
  for delete to authenticated
  using (bucket_id = 'hazard-photos' and (storage.foldername(name))[1] = (select auth.uid())::text);

-- Photos to remove through the Storage API (send-alerts empties this every 5 minutes).
create table public.storage_trash (
  bucket text not null,
  path text not null,
  queued_at timestamptz not null default now(),
  primary key (bucket, path)
);
alter table public.storage_trash enable row level security;
revoke all on public.storage_trash from anon, authenticated;

-- A report's photo goes to the trash when the report is deleted (taken down, purged or with its account).
create function public.trash_hazard_photo() returns trigger
  language plpgsql security definer set search_path = '' as $$
begin
  if old.photo_path is not null then
    insert into public.storage_trash (bucket, path) values ('hazard-photos', old.photo_path) on conflict do nothing;
  end if;
  return old;
end;
$$;
create trigger trash_hazard_photo after delete on public.hazards
  for each row execute function public.trash_hazard_photo();

-- For send-alerts (service role): up to [max_items] photos to remove; it calls done_storage_trash after.
create function public.claim_storage_trash(max_items integer) returns table (bucket text, path text)
language sql security definer set search_path = '' as $$
  select t.bucket, t.path from public.storage_trash t order by t.queued_at limit max_items;
$$;
create function public.done_storage_trash(bucket text, paths text[]) returns void
language sql security definer set search_path = '' as $$
  delete from public.storage_trash t where t.bucket = done_storage_trash.bucket and t.path = any (paths);
$$;
revoke all on function public.claim_storage_trash, public.done_storage_trash from public, anon, authenticated;

-- --- Clean-up ------------------------------------------------------------------------------------------

-- Reports end at expires_at; they're deleted a month later (kept that long for flag review), daily.
create function public.purge_old_hazards() returns integer
language sql security definer set search_path = '' as $$
  with gone as (delete from public.hazards where expires_at < now() - interval '30 days' returning 1)
  select count(*)::integer from gone;
$$;
revoke all on function public.purge_old_hazards from public, anon, authenticated;
select cron.schedule('ridgeline-purge-hazards', '37 3 * * *', $$ select public.purge_old_hazards(); $$);
