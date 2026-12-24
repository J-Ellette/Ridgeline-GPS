# Private Guardian FCM token Worker

This Worker mints short-lived Google OAuth tokens for Guardian staging. It has no public URL or preview URL. The website calls `POST /token` through the `GUARDIAN_FCM_AUTH` service binding. It never returns the service account, key, or upstream error text.

1. Deploy the private Worker from the repository root: `npx wrangler deploy --config tools/guardian-fcm-auth/wrangler.toml`.
2. Set the service-account JSON as a Cloudflare secret: `npx wrangler secret put GUARDIAN_FCM_SERVICE_ACCOUNT --config tools/guardian-fcm-auth/wrangler.toml`.
3. `GUARDIAN_FCM_PROJECT` is `ridgeline-guardian-staging` in both Workers. An empty website value disables Firebase validation. The project ID is not a secret.
4. Redeploy the website with its existing configuration. The existing Guardian validation sends `validate_only: true`; it does not send to a handset.

Use a dedicated Firebase service account with only the Firebase Cloud Messaging API Admin role in the staging project. Keep the downloaded key outside Git and never paste it into chat. The Worker only sends the signed assertion to `https://oauth2.googleapis.com/token` with the `https://www.googleapis.com/auth/firebase.messaging` scope. It caches a token for less than its expiry and does not log it.

Run `npm test --prefix tools/guardian-fcm-auth` for local tests. No Google account or real key is needed for those tests.

Production uses a separate Worker (`ridgeline-guardian-fcm-auth-production`) and a separate Cloudflare
secret. Deploy it with `npx wrangler deploy --config tools/guardian-fcm-auth/wrangler.toml --env production
--var GUARDIAN_FCM_PROJECT:<production-project>`, then set its service-account JSON with
`npx wrangler secret put GUARDIAN_FCM_SERVICE_ACCOUNT --config tools/guardian-fcm-auth/wrangler.toml --env production`.
The service account must belong to that Firebase project; do not copy the staging key.
