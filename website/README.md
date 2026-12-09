# ridgelinegps.com

The Ridgeline GPS product site (Session W1): Ridgeline GPS: Outdoors, Pro, the apps coming soon (Offroad, MTB, iPhone), and the privacy policy. Static files in `public/`, served by a small Cloudflare Worker that also redirects `www.` to the apex.

- `public/index.html`, `public/site.css`: the home page. Colours and lettering come from the app icons in `Icon/`.
- `public/privacy.html`: **built, don't edit.** Made from `docs/privacy-policy.md` by `npm run build`; edit the Markdown and rebuild.
- `public/terms.html`: built the same way from `docs/terms-of-service.md`, but only once its "DRAFT, not in effect" notice is removed after a lawyer's review. Until then the build leaves it out (and deletes an old copy), so a draft can't go live.
- `public/_headers`: security headers (no inline scripts or styles allowed) and image caching.
- `public/img/`: web sizes of the icons and the social preview image, made from `Icon/`.
- `src/worker.js`: the `www.` redirect; everything else is a file.

## Check it

```sh
npm run build   # privacy.html from docs/privacy-policy.md
npm test        # the redirect and the policy conversion
```

To look at it locally, serve `public/` (for example `python -m http.server --directory public`) and open http://localhost:8000. `npx wrangler dev` runs it as it runs on Cloudflare, headers and redirect included.

## Deploy (owner)

Deploying publishes to the public domain, so it's done by the owner:

```sh
cd website
npm run build
npx wrangler deploy
```

`wrangler.toml` attaches ridgelinegps.com and www.ridgelinegps.com to the Worker as custom domains (the zone is on the same Cloudflare account as share. and maps.). If the apex already has a DNS record or another route, Cloudflare asks to replace it.

## Domains

ridgelinegps.com and www.ridgelinegps.com are both Worker custom domains. If www doesn't answer, open the Worker in the Cloudflare dashboard (Workers & Pages → ridgeline-site → Settings → Domains & Routes) and add `www.ridgelinegps.com` as a custom domain; Cloudflare makes its DNS record and certificate.

## Before it goes live

- The Pro list follows `docs/pro-free-features.md`; prices aren't shown until launch.
- The terms of service are a draft for a lawyer's review (`docs/terms-of-service.md`, with the points to settle at its end). Link them from the footer once `terms.html` exists.
- "Coming soon to Google Play" becomes the Play badge and link once the listing is public.
