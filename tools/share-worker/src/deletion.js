/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

/**
 * The account deletion page (Session 23E) at share.ridgelinegps.com/delete-account, for someone who no
 * longer has the app. Google Play asks for one alongside deletion in the app.
 *
 * The page signs in with a code sent to the account's email (Supabase Auth, the project's publishable key)
 * and then calls the same delete-account function the app calls, with that sign-in's token. Nothing passes
 * through this Worker: it serves only the page, and the browser talks to Supabase directly.
 */

const escape = (s) => String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c]);

export function deletionHeaders(env) {
  const supabase = new URL(env.SUPABASE_URL).origin;
  return {
    "Content-Type": "text/html; charset=utf-8",
    "Cache-Control": "no-store",
    "Referrer-Policy": "no-referrer",
    "X-Content-Type-Options": "nosniff",
    "X-Frame-Options": "DENY",
    "Content-Security-Policy":
      `default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src ${supabase}; ` +
      "base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
  };
}

export function deletionPageHtml(env) {
  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="supabase-url" content="${escape(new URL(env.SUPABASE_URL).origin)}">
<meta name="supabase-key" content="${escape(env.SUPABASE_KEY)}">
<title>Delete your Ridgeline GPS account</title>
<link rel="stylesheet" href="/static/delete-account.css">
<script src="/static/delete-account.js" defer></script>
</head>
<body>
<main>
<h1>Delete your Ridgeline GPS account</h1>
<p>This deletes your account and everything kept with it on our server, straight away: your profile and
picture, synced body stats, the routes, recordings, places, saved trails and collections you synced, trail
name suggestions, hazard and water reports and votes, what you posted on the community board (with the replies to your
posts), the messages you sent, their photos, trip plans with their positions, and your group hikes and
positions. It can't be undone.</p>
<p>Hikes and settings on your phone aren't touched, and neither are backup files you saved yourself (to Google
Drive or another folder); delete those where you keep them. In the app you can also delete your account from
Profile → Account and profile → Delete account.</p>

<form id="ask">
<label for="email">Your account's email address</label>
<input id="email" type="email" autocomplete="email" required maxlength="254">
<button type="submit">Send me a code</button>
</form>

<form id="verify" hidden>
<p>We sent a code to <strong id="sent-to"></strong>. It may take a minute; check spam too.</p>
<label for="code">Code from the email</label>
<input id="code" inputmode="numeric" autocomplete="one-time-code" required pattern="[0-9]{6,10}" maxlength="10">
<label class="check"><input id="sure" type="checkbox" required> I understand my account and everything kept with it will be deleted</label>
<button type="submit" class="danger">Delete my account</button>
<button type="button" id="back" class="plain">Use a different email</button>
</form>

<p id="done" hidden>Your account has been deleted. Thanks for hiking with Ridgeline GPS.</p>
<p id="status" role="status" aria-live="polite"></p>

<p class="small">Signed up with Google? Use your Google account's email address: the code goes there.
Can't get a code? Write to us from that address at the contact given in our privacy policy.</p>
</main>
</body>
</html>`;
}
