-- Session 22B: the account's profile, and body stats the hiker chooses to sync.
--
-- The profile (display name, bio, picture) is only ever read by its owner: nothing in the app shows one
-- person's profile to another yet. The plan level (Free, Pro, Lifetime) is the entitlements row from
-- Session 22: pro_until = 'infinity' is Lifetime.
--
-- Body stats are health data. They live on the phone; a row here exists only while the hiker has
-- "Back up to my account" switched on, and switching it off deletes the row.

-- --- Profile ------------------------------------------------------------------------------------------

create table public.profiles (
  user_id uuid primary key default auth.uid() references auth.users on delete cascade,
  display_name text check (char_length(display_name) <= 50),
  bio text check (char_length(bio) <= 300),
  -- The picture's object name in the avatars bucket ("<user id>/avatar.jpg"), or null.
  avatar_path text check (avatar_path is null or avatar_path like (user_id::text || '/%')),
  updated_at timestamptz not null default now()
);
alter table public.profiles enable row level security;
revoke all on public.profiles from anon, authenticated;
grant select, delete on public.profiles to authenticated;
grant insert (display_name, bio, avatar_path, updated_at), update (display_name, bio, avatar_path, updated_at)
  on public.profiles to authenticated;
create policy "Users read their own profile" on public.profiles
  for select to authenticated using ((select auth.uid()) = user_id);
create policy "Users create their own profile" on public.profiles
  for insert to authenticated with check ((select auth.uid()) = user_id);
create policy "Users change their own profile" on public.profiles
  for update to authenticated using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);
create policy "Users delete their own profile" on public.profiles
  for delete to authenticated using ((select auth.uid()) = user_id);

-- --- Body stats (opt-in sync) -------------------------------------------------------------------------

create table public.body_stats (
  user_id uuid primary key default auth.uid() references auth.users on delete cascade,
  birth_year integer check (birth_year between 1900 and 2100),
  sex text check (sex in ('female', 'male', 'other')),
  height_cm numeric(5, 1) check (height_cm between 50 and 260),
  weight_kg numeric(5, 1) check (weight_kg between 20 and 350),
  max_heart_rate integer check (max_heart_rate between 100 and 230),
  updated_at timestamptz not null default now()
);
alter table public.body_stats enable row level security;
revoke all on public.body_stats from anon, authenticated;
grant select, delete on public.body_stats to authenticated;
grant insert (birth_year, sex, height_cm, weight_kg, max_heart_rate, updated_at),
  update (birth_year, sex, height_cm, weight_kg, max_heart_rate, updated_at)
  on public.body_stats to authenticated;
create policy "Users read their own body stats" on public.body_stats
  for select to authenticated using ((select auth.uid()) = user_id);
create policy "Users store their own body stats" on public.body_stats
  for insert to authenticated with check ((select auth.uid()) = user_id);
create policy "Users change their own body stats" on public.body_stats
  for update to authenticated using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);
create policy "Users delete their own body stats" on public.body_stats
  for delete to authenticated using ((select auth.uid()) = user_id);

-- --- Profile pictures ---------------------------------------------------------------------------------

-- Private: a picture is fetched with its owner's token, never by a public link. JPEG only, 1 MB at most
-- (the app sends a 512-pixel square of about 60 KB).
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('avatars', 'avatars', false, 1048576, array['image/jpeg'])
on conflict (id) do nothing;

-- Each user reads and writes only the folder named after their own ID.
create policy "Users read their own pictures" on storage.objects
  for select to authenticated
  using (bucket_id = 'avatars' and (storage.foldername(name))[1] = (select auth.uid())::text);
create policy "Users add their own pictures" on storage.objects
  for insert to authenticated
  with check (bucket_id = 'avatars' and (storage.foldername(name))[1] = (select auth.uid())::text);
create policy "Users replace their own pictures" on storage.objects
  for update to authenticated
  using (bucket_id = 'avatars' and (storage.foldername(name))[1] = (select auth.uid())::text)
  with check (bucket_id = 'avatars' and (storage.foldername(name))[1] = (select auth.uid())::text);
create policy "Users delete their own pictures" on storage.objects
  for delete to authenticated
  using (bucket_id = 'avatars' and (storage.foldername(name))[1] = (select auth.uid())::text);
