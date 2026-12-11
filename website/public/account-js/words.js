/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

// What went wrong, in words, for the account's pages and the community board.

import { Offline, Refused } from "./session.js";

export const AGAIN = "You've been signed out. Sign in again.";
const OFFLINE = "Couldn't reach the server. Check your connection and try again.";
const ERROR = "Something went wrong on our side. Try again in a minute.";

// The server's own words: supabase/migrations/20261210000300_community.sql, 20261211000100_messages.sql and
// tools/share-worker/src/board.js.
const REASONS = {
  limit: "That's all for today. Try again tomorrow.",
  banned: "Your account can't post or send messages. Write to support@ridgelinegps.com if you think that's a mistake.",
  name: "Choose a name first. It can't include “Ridgeline”.",
  text: "Check the title (5 to 120 characters) and what you wrote.",
  photos: "One of the photos couldn't be added. Take it off and try again.",
  gone: "This isn't here any more.",
  locked: "This post is locked.",
  merge: "There's no such post to merge into.",
  closed: "They aren't taking messages.",
  waiting: "You can write again once they accept or answer.",
  off: "Turn on messages first.",
  birth: "Check your date of birth.",
  message: "Write something first, up to 2,000 characters.",
  too_big: "That photo is too big.",
  not_jpeg: "That photo couldn't be read.",
};

export function wording(e) {
  if (e instanceof Offline) return OFFLINE;
  if (!(e instanceof Refused)) return ERROR;
  if (Object.hasOwn(REASONS, e.word)) return REASONS[e.word];
  return e.status === 429 ? "Too many tries. Wait a minute and try again." : ERROR;
}
