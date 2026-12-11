/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

// Building pages (the account's and the community board's). Text always goes on as text nodes: what a member wrote is
// never read as HTML.

export function el(tag, attrs = {}, ...children) {
  const node = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (v === null || v === undefined) continue;
    if (k.startsWith("on")) node.addEventListener(k.slice(2), v);
    else node.setAttribute(k, v);
  }
  node.append(...children.flat().filter((c) => c !== null && c !== undefined && c !== false));
  return node;
}

export const note = (...text) => el("p", { class: "note" }, ...text);
export const dots = (...parts) => parts.filter(Boolean).join(" · ");

/** A JPEG of the picture in [file], turned the right way up and with nothing else in it (no location, camera or
 *  time): [size] pixels at most, or a centred square of that size. Null if the browser can't read it. */
export async function redraw(file, size, square = false) {
  let picture;
  try {
    picture = await createImageBitmap(file, { imageOrientation: "from-image" });
  } catch {
    return null;
  }
  const { width, height } = picture;
  const side = Math.min(width, height);
  const scale = Math.min(1, size / (square ? side : Math.max(width, height)));
  const canvas = document.createElement("canvas");
  canvas.width = Math.max(1, Math.round((square ? side : width) * scale));
  canvas.height = Math.max(1, Math.round((square ? side : height) * scale));
  const draw = canvas.getContext("2d");
  draw.fillStyle = "#fff";
  draw.fillRect(0, 0, canvas.width, canvas.height);
  if (square) draw.drawImage(picture, (width - side) / 2, (height - side) / 2, side, side, 0, 0, canvas.width, canvas.height);
  else draw.drawImage(picture, 0, 0, canvas.width, canvas.height);
  picture.close();
  return new Promise((done) => canvas.toBlob(done, "image/jpeg", 0.85));
}
