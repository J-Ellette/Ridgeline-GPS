# Guardian dispatch Worker

This private Worker is separate from the one-minute NWS archive. It runs every minute, reads the same archive and records per-report/per-zone dispatch decisions in `push_deliveries`. It never reads review decisions. The website’s `guardian.sql` migration must be applied before deployment.

- `GUARDIAN_DISPATCH_MODE=dry-run` is the code's default when the variable is unset. It queues eligible previews, records expiry and cancellation, and never requests a Firebase token or calls FCM.
- `live` explicitly enables sending. The deployed pilot has been `live` since Dec 20, 2026, to the staging project only. To stop it, set the mode to `dry-run` in `wrangler.toml` and deploy again. It requires the private `GUARDIAN_FCM_AUTH` binding and a valid `GUARDIAN_FCM_PROJECT`. The current configuration points only at `ridgeline-guardian-staging`; no production recipients are configured.
- The Worker rechecks the archive, supersession, effective time, expiry and target zone immediately before sending. It uses a stable per-report/per-zone key, a 30-second lease and at most three attempts. 429/408/5xx and ambiguous responses retry; permanent 4xx fail. The Android phone independently deduplicates with hourly polling and confirms active NWS data before any notification.
- Provider acceptance is stored separately from handset receipt. The topic dispatch does not claim a device receipt. The admin panel reports it as unknown.

Run `npm test --prefix tools/guardian-dispatch` for local tests. Deploy with `npx wrangler deploy --config tools/guardian-dispatch/wrangler.toml --keep-vars`. The Worker has no public URL or preview URL.

Production is a separate Worker configuration, `ridgeline-guardian-dispatch-production`. It defaults to
dry-run and an empty project. After the owner approves production sending, configure a separate Firebase
project and token Worker, then deploy with `npx wrangler deploy --config tools/guardian-dispatch/wrangler.toml
--env production --var GUARDIAN_FCM_PROJECT:<production-project> --var GUARDIAN_DISPATCH_MODE:live`.
Do not reuse the staging project or token. Keep hourly Android checks and the opt-in switch as fallbacks.
