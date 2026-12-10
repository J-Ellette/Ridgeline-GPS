-- Session W3: hike photos backed up with the account (Pro), so they come back on a new phone.
--
-- The photo itself, the original file as the phone has it, is stored in the private `ridgeline-photos` R2
-- bucket by the share Worker, under <user id>/<photo uid>. This table is the index: whose it is, which hike
-- it belongs to (a recording's lasting ID in sync_items), where it goes on the track, and its size for the
-- 10 GB cap. Only the owner reads it; only the Worker, with the owner's own token, adds to it.
--
-- A photo deleted by its owner on one phone leaves a tombstone (photo_backup_tombstones), so their other phones
-- delete it too. Only that: a photo missing for any other reason (Pro ended over a year ago, an upload that never
-- finished) is sent again by a phone that still has it, never deleted from the phone.
--
-- A photo's row goes when the owner deletes the photo, when its hike is deleted (on any phone: sync sends a
-- tombstone, and the trigger below follows it), when the account is deleted (cascade), when its upload never
-- finished (after a day), and a year after Pro ends ("When Pro ends": kept for 365 days so it comes back if
-- Pro is bought again, then deleted). Every row that goes leaves its file's key in photo_backup_purges, and the
-- Worker deletes the file within the hour. The Worker's calls for that carry the key from W2
-- (ridgeline_reports_worker_key in the vault, REPORTS_KEY in the Worker).

create table public.photo_backups (
  user_id uuid not null default auth.uid() references auth.users on delete cascade,
  uid uuid not null,
  hike_uid text not null check (char_length(hike_uid) between 1 and 64),
  bytes bigint not null check (bytes between 1 and 41943040),
  content_type text not null check (content_type in ('image/jpeg', 'image/png', 'image/webp', 'image/heic')),
  taken_at timestamptz not null,
  lat double precision check (lat between -90 and 90),
  lon double precision check (lon between -180 and 180),
  placed_by text not null check (placed_by in ('CAMERA', 'PHOTO_GPS', 'TRACK_TIME', 'NOT_PLACED')),
  -- False until the file is in R2: other phones and the web see a photo only once it's there.
  stored boolean not null default false,
  created_at timestamptz not null default now(),
  primary key (user_id, uid)
);
create index photo_backups_hike on public.photo_backups (user_id, hike_uid);
create index photo_backups_unstored on public.photo_backups (created_at) where not stored;

alter table public.photo_backups enable row level security;
revoke all on public.photo_backups from anon, authenticated;
grant select (uid, hike_uid, bytes, content_type, taken_at, lat, lon, placed_by, stored, created_at)
  on public.photo_backups to authenticated;
create policy "Users read their own photo backups" on public.photo_backups
  for select to authenticated using ((select auth.uid()) = user_id);

-- Photos their owner deleted, for their other phones to delete too. Kept 400 days.
create table public.photo_backup_tombstones (
  user_id uuid not null references auth.users on delete cascade,
  uid uuid not null,
  deleted_at timestamptz not null default clock_timestamp(),
  primary key (user_id, uid)
);
create index photo_backup_tombstones_since on public.photo_backup_tombstones (user_id, deleted_at);
alter table public.photo_backup_tombstones enable row level security;
revoke all on public.photo_backup_tombstones from anon, authenticated;
grant select (uid, deleted_at) on public.photo_backup_tombstones to authenticated;
create policy "Users read their own photo tombstones" on public.photo_backup_tombstones
  for select to authenticated using ((select auth.uid()) = user_id);

-- Keys of files still in R2 whose row is gone. Filled by the trigger below, emptied by the Worker.
create table public.photo_backup_purges (
  key text primary key,
  queued_at timestamptz not null default now()
);
alter table public.photo_backup_purges enable row level security;
revoke all on public.photo_backup_purges from anon, authenticated;

create function public.photo_backups_queue_purge() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  insert into public.photo_backup_purges (key) values (old.user_id::text || '/' || old.uid::text)
  on conflict (key) do nothing;
  return old;
end;
$$;
create trigger photo_backups_queue_purge after delete on public.photo_backups
  for each row execute function public.photo_backups_queue_purge();

-- A hike deleted (a tombstone from sync, or its row removed) takes its photos with it.
create function public.sync_items_drop_photos() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if tg_op = 'DELETE' then
    if old.kind = 'recording' then
      delete from public.photo_backups p where p.user_id = old.user_id and p.hike_uid = old.uid;
    end if;
    return old;
  end if;
  if new.kind = 'recording' and new.deleted and not old.deleted then
    delete from public.photo_backups p where p.user_id = new.user_id and p.hike_uid = new.uid;
  end if;
  return new;
end;
$$;
create trigger sync_items_drop_photos after update or delete on public.sync_items
  for each row execute function public.sync_items_drop_photos();

-- --- The owner's side (called by the Worker with the owner's token) --------------------------------------

-- 10 GB a member (owner, Dec 10), Pro and lifetime alike.
create function public.photo_backup_cap() returns bigint
language sql immutable set search_path = '' as $$ select 10737418240::bigint; $$;
grant execute on function public.photo_backup_cap to authenticated;

-- Before the Worker stores a photo: Pro, the hike already synced, and room under the cap. Returns the
-- owner's id (the file's folder) and whether the photo is already stored (then nothing is sent again).
create function public.reserve_photo_backup(
  photo_uid uuid, hike_uid text, bytes bigint, content_type text, taken_at timestamptz,
  lat double precision, lon double precision, placed_by text
) returns table (user_id uuid, already boolean)
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := auth.uid();
  was_stored boolean;
  used bigint;
begin
  if me is null then raise sqlstate '42501' using message = 'Sign in first'; end if;
  if not exists (select 1 from public.entitlements e where e.user_id = me and e.pro_until > now()) then
    raise sqlstate '42501' using message = 'Photo backup needs Pro';
  end if;
  if not exists (
    select 1 from public.sync_items s
    where s.user_id = me and s.kind = 'recording' and s.uid = reserve_photo_backup.hike_uid and not s.deleted
  ) then
    raise sqlstate 'P0002' using message = 'Sync the hike first';
  end if;
  select p.stored into was_stored from public.photo_backups p where p.user_id = me and p.uid = photo_uid;
  if was_stored then
    return query select me, true;
    return;
  end if;
  -- One upload at a time per member: the cap is checked and the row written without a race.
  perform pg_advisory_xact_lock(hashtext('photo_backups:' || me::text));
  select coalesce(sum(p.bytes), 0) into used from public.photo_backups p where p.user_id = me and p.uid <> photo_uid;
  if used + reserve_photo_backup.bytes > public.photo_backup_cap() then
    raise sqlstate '54000' using message = 'Photo storage is full';
  end if;
  insert into public.photo_backups (user_id, uid, hike_uid, bytes, content_type, taken_at, lat, lon, placed_by)
  values (me, photo_uid, reserve_photo_backup.hike_uid, reserve_photo_backup.bytes, reserve_photo_backup.content_type,
          reserve_photo_backup.taken_at, reserve_photo_backup.lat, reserve_photo_backup.lon, reserve_photo_backup.placed_by)
  on conflict on constraint photo_backups_pkey do update set
    hike_uid = excluded.hike_uid, bytes = excluded.bytes, content_type = excluded.content_type,
    taken_at = excluded.taken_at, lat = excluded.lat, lon = excluded.lon, placed_by = excluded.placed_by,
    created_at = now();
  return query select me, false;
end;
$$;
revoke all on function public.reserve_photo_backup from public, anon;
grant execute on function public.reserve_photo_backup to authenticated;

-- The Worker wrote the file: the photo now shows on the owner's other phones.
create function public.photo_backup_stored(photo_uid uuid) returns boolean
language sql security definer set search_path = '' as $$
  update public.photo_backups p set stored = true where p.user_id = auth.uid() and p.uid = photo_uid
  returning true;
$$;
revoke all on function public.photo_backup_stored from public, anon;
grant execute on function public.photo_backup_stored to authenticated;

-- Before the Worker sends a photo back: the owner's own, stored, and Pro now (when Pro has ended the
-- photos are kept for a year but don't sync).
create function public.photo_backup_file(photo_uid uuid) returns table (user_id uuid, content_type text)
language sql stable security definer set search_path = '' as $$
  select p.user_id, p.content_type from public.photo_backups p
  where p.user_id = auth.uid() and p.uid = photo_uid and p.stored
    and exists (select 1 from public.entitlements e where e.user_id = auth.uid() and e.pro_until > now());
$$;
revoke all on function public.photo_backup_file from public, anon;
grant execute on function public.photo_backup_file to authenticated;

-- The owner deleted these photos on a phone: gone from the account, and from their other phones.
create function public.delete_photo_backups(uids uuid[]) returns integer
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := auth.uid();
  gone integer;
begin
  if me is null then raise sqlstate '42501' using message = 'Sign in first'; end if;
  if cardinality(uids) > 500 then raise sqlstate '22023' using message = 'At most 500 at once'; end if;
  delete from public.photo_backups p where p.user_id = me and p.uid = any(uids);
  get diagnostics gone = row_count;
  insert into public.photo_backup_tombstones (user_id, uid) select me, u from unnest(uids) u
  on conflict (user_id, uid) do update set deleted_at = clock_timestamp();
  return gone;
end;
$$;
revoke all on function public.delete_photo_backups from public, anon;
grant execute on function public.delete_photo_backups to authenticated;

-- Settings → "Delete backed-up photos": everything off the account. No tombstones: the phones keep theirs.
create function public.delete_all_photo_backups() returns integer
language plpgsql security definer set search_path = '' as $$
declare
  gone integer;
begin
  if auth.uid() is null then raise sqlstate '42501' using message = 'Sign in first'; end if;
  delete from public.photo_backups p where p.user_id = auth.uid();
  get diagnostics gone = row_count;
  return gone;
end;
$$;
revoke all on function public.delete_all_photo_backups from public, anon;
grant execute on function public.delete_all_photo_backups to authenticated;

-- What the Settings screen shows: how much is used, of how much.
create function public.photo_backup_usage() returns table (photos bigint, bytes bigint, cap bigint)
language sql stable security definer set search_path = '' as $$
  select count(*), coalesce(sum(p.bytes), 0)::bigint, public.photo_backup_cap()
  from public.photo_backups p where p.user_id = auth.uid() and p.stored;
$$;
revoke all on function public.photo_backup_usage from public, anon;
grant execute on function public.photo_backup_usage to authenticated;

-- --- The Worker's side (keyed, as in W2) -----------------------------------------------------------------

-- Up to [max_items] file keys to delete from R2. Uploads that never finished are dropped first.
create function public.photo_backup_purges_due(worker_key text, max_items integer default 200) returns setof text
language plpgsql security definer set search_path = '' as $$
begin
  if not public.trip_reports_worker_key_ok(worker_key) then raise sqlstate '42501' using message = 'Not allowed'; end if;
  delete from public.photo_backups p where not p.stored and p.created_at < now() - interval '1 day';
  return query select q.key from public.photo_backup_purges q order by q.queued_at limit least(max_items, 1000);
end;
$$;

create function public.photo_backup_purged(worker_key text, keys text[]) returns void
language plpgsql security definer set search_path = '' as $$
begin
  if not public.trip_reports_worker_key_ok(worker_key) then raise sqlstate '42501' using message = 'Not allowed'; end if;
  delete from public.photo_backup_purges q where q.key = any(keys);
end;
$$;
revoke all on function public.photo_backup_purges_due, public.photo_backup_purged from public;
grant execute on function public.photo_backup_purges_due, public.photo_backup_purged to anon, authenticated;

-- --- When Pro ends ---------------------------------------------------------------------------------------

-- Daily: photos of members whose Pro ended more than a year ago are deleted (their files follow hourly), and
-- old tombstones go.
create function public.purge_lapsed_photo_backups() returns integer
language plpgsql security definer set search_path = '' as $$
declare
  gone integer;
begin
  delete from public.photo_backups p
  where not exists (
    select 1 from public.entitlements e where e.user_id = p.user_id and e.pro_until > now() - interval '365 days'
  );
  get diagnostics gone = row_count;
  delete from public.photo_backup_tombstones t where t.deleted_at < now() - interval '400 days';
  return gone;
end;
$$;
revoke all on function public.purge_lapsed_photo_backups from public, anon, authenticated;

select cron.schedule('ridgeline-purge-lapsed-photos', '47 3 * * *', $$ select public.purge_lapsed_photo_backups(); $$);
