-- Session 22: the timers behind overdue alerts, and the sending function's side of the outbox.
--
-- Every 5 minutes pg_cron queues overdue alerts and calls the send-alerts Edge Function, which claims the
-- pending emails, sends them through Resend and marks each one done. Once a day, old plans are deleted.
--
-- The cron call reads the project's URL from Supabase Vault (set once; see supabase/README.md):
--   select vault.create_secret('https://<project-ref>.supabase.co', 'ridgeline_project_url');
-- send-alerts is deployed without a JWT check: calling it only sends emails already queued here.

create extension if not exists pg_cron;
create extension if not exists pg_net with schema extensions;

alter table public.outbox add column claimed_until timestamptz;

-- Claims up to [max_jobs] pending emails for two minutes, so two runs never send the same one. An email is
-- tried at most 5 times.
create function public.claim_outbox(max_jobs integer default 20)
  returns table (
    job_id bigint, kind text, attempts integer,
    hiker_name text, title text, trailhead_name text, time_zone text, starts_at timestamptz,
    return_by timestamptz, alert_after_minutes integer, contact_name text, contact_email text,
    instructions text, link_token text, back_at timestamptz, live boolean
  )
  language sql security definer set search_path = ''
as $$
  with claimed as (
    update public.outbox o set claimed_until = now() + interval '2 minutes', attempts = o.attempts + 1
    where o.id in (
      select id from public.outbox
      where sent_at is null and attempts < 5 and (claimed_until is null or claimed_until < now())
      order by created_at limit max_jobs
      for update skip locked
    )
    returning o.*
  )
  select c.id, c.kind, c.attempts,
    p.hiker_name, p.title, p.trailhead_name, p.time_zone, p.starts_at,
    p.return_by, p.alert_after_minutes, p.contact_name, p.contact_email,
    p.instructions, p.link_token, p.back_at, p.live
  from claimed c join public.trip_plans p on p.id = c.plan_id;
$$;

-- Marks a claimed email sent, or records why it failed and frees it for the next run.
create function public.finish_outbox(job bigint, ok boolean, error text default null) returns void
  language sql security definer set search_path = ''
as $$
  update public.outbox
  set sent_at = case when ok then now() end, last_error = left(error, 500), claimed_until = case when ok then claimed_until end
  where id = job;
$$;

revoke execute on function public.claim_outbox, public.finish_outbox from public, anon, authenticated;
grant execute on function public.claim_outbox, public.finish_outbox to service_role;

select cron.schedule(
  'ridgeline-overdue-alerts',
  '*/5 * * * *',
  $$
  select public.queue_overdue_alerts();
  select net.http_post(
    url := (select decrypted_secret from vault.decrypted_secrets where name = 'ridgeline_project_url') || '/functions/v1/send-alerts',
    headers := jsonb_build_object('Content-Type', 'application/json'),
    body := '{}'::jsonb,
    timeout_milliseconds := 20000
  );
  $$
);

select cron.schedule('ridgeline-purge-plans', '17 3 * * *', $$ select public.purge_old_plans(); $$);
