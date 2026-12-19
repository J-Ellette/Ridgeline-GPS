-- Isolated staging only. Never include this in production migrations.
begin;
create role guardian_preview_stage nologin;
create table guardian_private.preview_stage (singleton boolean primary key check(singleton), pair_id uuid not null);
grant usage on schema guardian_private to guardian_preview_stage;
grant select on guardian_private.preview_stage, guardian_private.active_watches to guardian_preview_stage;
grant select, insert, delete, update (reviewed_at, place_ids)
  on guardian_private.warning_previews to guardian_preview_stage;
create policy stage_read on guardian_private.warning_previews for select to guardian_preview_stage using (true);
create policy stage_insert on guardian_private.warning_previews for insert to guardian_preview_stage with check (reviewed_at is null);
create policy stage_review on guardian_private.warning_previews for update to guardian_preview_stage
  using (reviewed_at is null) with check (reviewed_at is not null);
create policy stage_cleanup on guardian_private.warning_previews for delete to guardian_preview_stage
  using (deadline <= clock_timestamp());
commit;
