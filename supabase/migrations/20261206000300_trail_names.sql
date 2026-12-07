-- Session 22C: trail name suggestions from hikers.
--
-- "Suggest a name" (unnamed trails) and "Suggest a name change" (named ones) send a row here. Nothing on
-- the map changes until the owner reviews it: tools/mapbuild/names/suggestions.py pulls pending rows into
-- a sheet, and accepted names go into tools/mapbuild/official_names.csv, which the trail build applies.
-- Hikers see only their own suggestions; the review script reads them all with the service-role key.

create table public.trail_name_suggestions (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null default auth.uid() references auth.users on delete cascade,
  -- The trail file's ID ("u310900144", "w123", "r456") and its name when the hiker sent this.
  trail_id text not null check (char_length(trail_id) between 2 and 64),
  current_name text not null default '' check (char_length(current_name) <= 200),
  name text not null check (char_length(name) between 1 and 80),
  source text not null check (source in ('sign', 'park_map', 'website', 'local_use', 'other')),
  link text check (link is null or (char_length(link) <= 300 and link ~* '^https?://')),
  note text check (note is null or char_length(note) <= 300),
  -- A photo of the sign in the name-photos bucket ("<user id>/<file>.jpg"), or null.
  photo_path text check (photo_path is null or photo_path like (user_id::text || '/%')),
  status text not null default 'pending' check (status in ('pending', 'accepted', 'declined')),
  created_at timestamptz not null default now(),
  reviewed_at timestamptz
);
create index trail_name_suggestions_pending on public.trail_name_suggestions (created_at) where status = 'pending';
create index trail_name_suggestions_user on public.trail_name_suggestions (user_id, created_at);

alter table public.trail_name_suggestions enable row level security;
revoke all on public.trail_name_suggestions from anon, authenticated;
grant select, delete on public.trail_name_suggestions to authenticated;
grant insert (trail_id, current_name, name, source, link, note, photo_path) on public.trail_name_suggestions to authenticated;
create policy "Users read their own suggestions" on public.trail_name_suggestions
  for select to authenticated using ((select auth.uid()) = user_id);
create policy "Users send suggestions as themselves" on public.trail_name_suggestions
  for insert to authenticated with check ((select auth.uid()) = user_id and status = 'pending');
create policy "Users take back their pending suggestions" on public.trail_name_suggestions
  for delete to authenticated using ((select auth.uid()) = user_id and status = 'pending');

-- At most 20 a day per account, against spam. PT429 makes PostgREST answer HTTP 429 ("try later").
create function public.limit_trail_name_suggestions() returns trigger
  language plpgsql set search_path = '' as $$
begin
  if (select count(*) from public.trail_name_suggestions
      where user_id = new.user_id and created_at > now() - interval '1 day') >= 20 then
    raise sqlstate 'PT429' using message = 'Too many trail name suggestions today';
  end if;
  return new;
end;
$$;
create trigger limit_trail_name_suggestions before insert on public.trail_name_suggestions
  for each row execute function public.limit_trail_name_suggestions();

-- --- Photos of trail signs ------------------------------------------------------------------------------

-- Private: only the hiker who sent it and the review script (service role) can read one. JPEG only, 2 MB
-- at most (the app sends about 1600 pixels on the long side, a few hundred KB, with no EXIF location).
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('name-photos', 'name-photos', false, 2097152, array['image/jpeg'])
on conflict (id) do nothing;

create policy "Users read their own sign photos" on storage.objects
  for select to authenticated
  using (bucket_id = 'name-photos' and (storage.foldername(name))[1] = (select auth.uid())::text);
create policy "Users add their own sign photos" on storage.objects
  for insert to authenticated
  with check (bucket_id = 'name-photos' and (storage.foldername(name))[1] = (select auth.uid())::text);
create policy "Users delete their own sign photos" on storage.objects
  for delete to authenticated
  using (bucket_id = 'name-photos' and (storage.foldername(name))[1] = (select auth.uid())::text);
