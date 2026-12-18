-- X5/X9. Only the trusted backend can spend a slot. It derives member from
-- a verified access token and never accepts a user ID from the request body.
create schema outdoors_private;
revoke all on schema outdoors_private from public, anon, authenticated;
create table outdoors_private.daily_usage (
    user_id uuid references auth.users(id) on delete cascade,
    feature text check (feature in ('ai_route','web_snap')),
    utc_day date not null,
    claimed uuid[] not null check (cardinality(claimed) <= 5),
    pending uuid[] not null check (pending <@ claimed),
    primary key (user_id,feature)
);
alter table outdoors_private.daily_usage enable row level security;
revoke all on outdoors_private.daily_usage from public, anon, authenticated;

-- Call immediately before paid work. A negative result denies the call.
-- The primary key serializes concurrent requests and keeps only the latest day.
create function public.claim_outdoors_use(member_id uuid, action_name text, request_id uuid) returns integer
language plpgsql security definer set search_path = '' as $$
declare
    today date := (clock_timestamp() at time zone 'UTC')::date;
    remaining integer;
begin
    if request_id is null then raise exception 'request-id'; end if;
    if action_name is null or action_name not in ('ai_route','web_snap') then raise exception 'feature'; end if;
    if not exists(select 1 from public.entitlements where user_id=member_id and pro_until > clock_timestamp())
        then raise exception 'outdoors-pro'; end if;
    insert into outdoors_private.daily_usage as u (user_id,feature,utc_day,claimed,pending)
    values (member_id,action_name,today,array[request_id],array[request_id])
    on conflict (user_id,feature) do update
       set claimed=case when u.utc_day < today then array[request_id] else array_append(u.claimed,request_id) end,
           pending=case when u.utc_day < today then array[request_id] else array_append(u.pending,request_id) end,
           utc_day=today
       where u.utc_day < today or (u.utc_day=today and cardinality(u.claimed)<5 and not request_id=any(u.claimed))
    returning 5-cardinality(claimed) into remaining;
    if remaining is not null then return remaining; end if;
    if exists (select from outdoors_private.daily_usage where user_id=member_id and feature=action_name
               and utc_day=today and request_id=any(claimed)) then return -2; end if;
    return -1;
end;
$$;

-- A trusted worker finalizes the original reservation once. Only known failures
-- or no-match results release capacity. An ambiguous timeout stays reserved.
create function public.finish_outdoors_use(member_id uuid, action_name text, request_id uuid, succeeded boolean)
returns void language sql security definer set search_path = '' as $$
    update outdoors_private.daily_usage
       set pending=array_remove(pending,request_id),
           claimed=case when succeeded then claimed else array_remove(claimed,request_id) end
     where user_id=member_id and feature=action_name and request_id=any(pending) and succeeded is not null;
$$;
revoke all on function public.claim_outdoors_use(uuid,text,uuid),
    public.finish_outdoors_use(uuid,text,uuid,boolean) from public, anon, authenticated;
grant execute on function public.claim_outdoors_use(uuid,text,uuid),
    public.finish_outdoors_use(uuid,text,uuid,boolean) to service_role;

create function public.outdoors_remaining() returns jsonb
language sql stable security definer set search_path = '' as $$
    select jsonb_object_agg(actions.kind, case when public.is_pro() then 5-coalesce(cardinality(u.claimed),0) else 0 end)
    from (values ('ai_route'), ('web_snap')) as actions(kind)
    left join outdoors_private.daily_usage u on u.feature=actions.kind and u.user_id=auth.uid()
        and u.utc_day=(now() at time zone 'UTC')::date;
$$;
revoke all on function public.outdoors_remaining() from public, anon;
grant execute on function public.outdoors_remaining() to authenticated;
