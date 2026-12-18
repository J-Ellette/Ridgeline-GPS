-- X8G. Independent from Outdoors billing, community staff and the public warning archive.
-- Only the future verified Guardian purchase handler may provision entitlements.
create schema guardian_private;
revoke all on schema guardian_private from public, anon, authenticated;
create table guardian_private.entitlements (
    user_id uuid primary key references auth.users(id) on delete cascade,
    valid_until timestamptz not null
);
create table guardian_private.places (
    user_id uuid not null references auth.users(id) on delete cascade,
    place_id uuid not null,
    latitude double precision not null check (latitude between -90 and 90),
    longitude double precision not null check (longitude between -180 and 180),
    radii jsonb not null,
    consent_at timestamptz not null default now(),
    primary key (user_id, place_id)
);
alter table guardian_private.entitlements enable row level security;
alter table guardian_private.places enable row level security;
revoke all on all tables in schema guardian_private from public, anon, authenticated;

-- A matcher must read this view, never the raw saved locations. Expiry immediately
-- removes eligibility even between cleanup runs. No place labels or device tokens.
create view guardian_private.active_watches as
select p.user_id, p.place_id, p.latitude, p.longitude, r.key as kind,
       r.value::integer as radius_miles, p.consent_at
from guardian_private.places p
join guardian_private.entitlements e using (user_id)
cross join lateral jsonb_each_text(p.radii) r
where e.valid_until > now();
revoke all on guardian_private.active_watches from public, anon, authenticated;

-- One explicit consent replaces all kinds for this place atomically.
create function public.guardian_place_save(
    place uuid, lat double precision, lon double precision, miles jsonb, consent boolean
) returns void language plpgsql security definer set search_path = '' as $$
declare
    member_id uuid := auth.uid();
begin
    if member_id is null then raise exception 'sign-in'; end if;
    if consent is not true then raise exception 'consent'; end if;
    if not exists (select 1 from guardian_private.entitlements e
                   where e.user_id = member_id and e.valid_until > now())
        then raise exception 'guardian-pro'; end if;
    if jsonb_typeof(miles) is distinct from 'object' or miles = '{}'::jsonb
        then raise exception 'radii'; end if;
    if exists (
        select 1 from jsonb_each(miles) r
        where r.key not in ('WARNINGS','FIRES','HOTSPOTS','AIR','FLOODS','EARTHQUAKES')
           or jsonb_typeof(r.value) <> 'number'
           or r.value::text !~ '^([1-9][0-9]?|100)$'
    ) then raise exception 'radii'; end if;
    insert into guardian_private.places(user_id,place_id,latitude,longitude,radii)
    values (member_id,place,lat,lon,miles)
    on conflict (user_id,place_id) do update set
        latitude=excluded.latitude, longitude=excluded.longitude,
        radii=excluded.radii, consent_at=excluded.consent_at;
end;
$$;

-- Access and deletion survive purchase expiry. Repeated deletion is safe offline
-- when a client retries a previously acknowledged request.
create function public.guardian_place_list() returns jsonb
language sql stable security definer set search_path = '' as $$
    select coalesce(jsonb_agg(jsonb_build_object(
        'place', p.place_id, 'lat', p.latitude, 'lon', p.longitude,
        'miles', p.radii, 'consent_at', p.consent_at,
        'active', coalesce(e.valid_until > now(),false)
    ) order by p.place_id), '[]'::jsonb)
    from guardian_private.places p left join guardian_private.entitlements e using(user_id)
    where p.user_id = auth.uid();
$$;

create function public.guardian_place_remove(place uuid) returns void
language sql security definer set search_path = '' as $$
    delete from guardian_private.places p where p.user_id = auth.uid() and p.place_id = place;
$$;

revoke all on function public.guardian_place_save(uuid,double precision,double precision,jsonb,boolean),
    public.guardian_place_list(), public.guardian_place_remove(uuid) from public, anon;
grant execute on function public.guardian_place_save(uuid,double precision,double precision,jsonb,boolean),
    public.guardian_place_list(), public.guardian_place_remove(uuid) to authenticated;
