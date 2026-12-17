/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

/**
 * Group hike invites (Session X4): /g/<code>. With Ridgeline GPS installed, Android opens the link in the app
 * (App Links), straight to joining. Without it, or in a browser, this page shows the code and how to join.
 * Positions are never shown on the web: only people in the group see them, in the app. The Worker looks
 * nothing up and stores nothing; the code comes from the link itself and is checked against its alphabet.
 */

// The same alphabet as the database's invite codes (no I, L, O, 0 or 1), with or without the dash.
const CODE = /^[A-HJKMNP-Z2-9]{4}-?[A-HJKMNP-Z2-9]{4}$/;

/** The code in "ABCD-EFGH" form, or null if [part] isn't one. Lower case is accepted. */
export function groupCode(part) {
  const code = String(part ?? "").toUpperCase();
  if (!CODE.test(code)) return null;
  const plain = code.replace("-", "");
  return `${plain.slice(0, 4)}-${plain.slice(4)}`;
}

/** [code] has been checked by [groupCode], so it holds only letters, digits and a dash. */
export function groupPageHtml(code) {
  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <meta name="referrer" content="no-referrer">
  <title>Join a group hike · Ridgeline GPS</title>
  <link rel="stylesheet" href="/static/share.css">
  <style>
    .invite { max-width: 32rem; margin: 2rem auto; padding: 0 1rem; }
    .code { font-size: 2rem; font-weight: 700; letter-spacing: 0.15em; margin: 1rem 0; }
  </style>
</head>
<body>
  <main class="invite">
    <p class="brand">Ridgeline GPS</p>
    <h1>You're invited to a group hike</h1>
    <p>On a group hike everyone in the group sees each other on the map in the Ridgeline GPS app, and who's
      ahead or behind. Your position is shared only with the group, and only until the hike ends.</p>
    <p>Invite code:</p>
    <p class="code">${code}</p>
    <ol>
      <li>Install Ridgeline GPS on your Android phone and sign in.</li>
      <li>Open this link again on that phone, or go to Profile → Group hike and type the code.</li>
    </ol>
  </main>
</body>
</html>
`;
}
