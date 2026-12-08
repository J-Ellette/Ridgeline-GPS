/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

// The account deletion page: email code sign-in with Supabase Auth, then the delete-account function.
// The token is kept only in this page's memory and is gone when the tab closes.
(() => {
  const meta = (name) => document.querySelector(`meta[name="${name}"]`).content;
  const SUPABASE = meta("supabase-url");
  const KEY = meta("supabase-key");
  const $ = (id) => document.getElementById(id);
  const status = (text) => { $("status").textContent = text; };
  let email = "";

  async function post(path, body, token) {
    const headers = { apikey: KEY, "Content-Type": "application/json" };
    if (token) headers.Authorization = `Bearer ${token}`;
    return fetch(`${SUPABASE}${path}`, { method: "POST", headers, body: JSON.stringify(body) });
  }

  function busy(form, on) {
    for (const el of form.querySelectorAll("button, input")) el.disabled = on;
  }

  $("ask").addEventListener("submit", async (e) => {
    e.preventDefault();
    email = $("email").value.trim();
    busy($("ask"), true);
    status("Sending a code…");
    try {
      // create_user false: this page never makes an account.
      const r = await post("/auth/v1/otp", { email, create_user: false });
      if (r.status === 429) { status("Too many codes asked for. Wait a minute and try again."); return; }
      // Whether or not an account has this address, say the same thing, so the page doesn't reveal who has one.
      $("sent-to").textContent = email;
      $("ask").hidden = true;
      $("verify").hidden = false;
      $("code").focus();
      status("");
    } catch {
      status("Couldn't reach the server. Check your connection and try again.");
    } finally {
      busy($("ask"), false);
    }
  });

  $("back").addEventListener("click", () => {
    $("verify").hidden = true;
    $("ask").hidden = false;
    $("code").value = "";
    $("sure").checked = false;
    status("");
  });

  $("verify").addEventListener("submit", async (e) => {
    e.preventDefault();
    busy($("verify"), true);
    status("Checking the code…");
    try {
      const signedIn = await post("/auth/v1/verify", { type: "email", email, token: $("code").value.trim() });
      if (!signedIn.ok) { status("That code didn't work. Check it, or go back and ask for a new one."); return; }
      const token = (await signedIn.json()).access_token;
      if (!token) { status("That code didn't work. Go back and ask for a new one."); return; }
      status("Deleting your account…");
      const deleted = await post("/functions/v1/delete-account", {}, token);
      if (!deleted.ok) { status("Couldn't delete the account just now. Try again in a few minutes."); return; }
      $("verify").hidden = true;
      $("done").hidden = false;
      status("");
    } catch {
      status("Couldn't reach the server. Check your connection and try again.");
    } finally {
      busy($("verify"), false);
    }
  });
})();
