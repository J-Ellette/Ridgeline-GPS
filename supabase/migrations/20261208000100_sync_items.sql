-- Session 23E: routes, recordings, places, saved trails and collections kept with the account, so a route
-- saved on one phone appears on another.
--
-- One row per thing. The app sends the whole thing as JSON (`payload`) and a deletion as a tombstone
-- (`deleted` = true, no payload), so another phone learns that it went. Rows are read only by their owner,
-- and go with the account: deleting the account cascades from auth.users.
--
-- `updated_at` is set here by the database, never by the phone, so each phone can ask "what changed since
-- the last row I saw" without trusting its own clock. clock_timestamp() rather than now(): rows written in
-- one batch get distinct times, which keeps the app's paging (updated_at, kind, uid) in a stable order.

create table public.sync_items (
  user_id uuid not null default auth.uid() references auth.users on delete cascade,
  kind text not null check (kind in ('route', 'recording', 'place', 'trail', 'collection')),
  uid text not null check (char_length(uid) between 1 and 64),
  payload jsonb check (payload is null or octet_length(payload::text) <= 5000000),
  deleted boolean not null default false,
  updated_at timestamptz not null default clock_timestamp(),
  primary key (user_id, kind, uid),
  -- A live row carries its thing; a tombstone carries nothing.
  check (deleted or payload is not null)
);

create index sync_items_user_updated on public.sync_items (user_id, updated_at, kind, uid);

create function public.sync_items_touch() returns trigger
language plpgsql set search_path = '' as $$
begin
  new.updated_at := clock_timestamp();
  if new.deleted then new.payload := null; end if;
  return new;
end;
$$;

create trigger sync_items_touch before insert or update on public.sync_items
  for each row execute function public.sync_items_touch();

alter table public.sync_items enable row level security;
revoke all on public.sync_items from anon, authenticated;
grant select, delete on public.sync_items to authenticated;
grant insert (kind, uid, payload, deleted), update (kind, uid, payload, deleted)
  on public.sync_items to authenticated;
create policy "Users read their own synced things" on public.sync_items
  for select to authenticated using ((select auth.uid()) = user_id);
create policy "Users store their own synced things" on public.sync_items
  for insert to authenticated with check ((select auth.uid()) = user_id);
create policy "Users change their own synced things" on public.sync_items
  for update to authenticated using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);
create policy "Users delete their own synced things" on public.sync_items
  for delete to authenticated using ((select auth.uid()) = user_id);
