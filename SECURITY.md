# Security policy

Ridgeline GPS is proprietary and this repository is private. Fixes ship in the latest app release and on the live services (website, Workers, Supabase); older app versions are not patched.

## Reporting a problem

Please email **support@ridgelinegps.com** with "Security" in the subject. Don't post details on the community board or anywhere public.

Include what you found, how to reproduce it, and what it could expose. We aim to reply within 3 business days.

## For anyone working on the code

- Never commit keys, tokens, keystores, `.env` or `.dev.vars` files, or the local Firebase registration (`google-services.json`). They are ignored in `.gitignore`; secrets live in GitHub Actions secrets, Supabase secrets and Cloudflare secrets.
- Only public values go into the app: the Supabase URL, its anon key and the Google web client ID.
- Database rules are tested in `supabase/tests` (`npm test`).
