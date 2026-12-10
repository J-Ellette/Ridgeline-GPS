// node --test test/
import { test } from "node:test";
import assert from "node:assert/strict";
import { Archive, findEntry, parseDirectory, zxyToTileId } from "../src/pmtiles.js";
import { route } from "../src/worker.js";

// --- A tiny PMTiles writer, just enough to build test archives ---------------------------------------------

function varint(n, out) {
  while (n >= 128) {
    out.push((n % 128) | 0x80);
    n = Math.floor(n / 128);
  }
  out.push(n);
}

function directory(entries) {
  const out = [];
  varint(entries.length, out);
  let last = 0;
  for (const e of entries) { varint(e.tileId - last, out); last = e.tileId; }
  for (const e of entries) varint(e.runLength, out);
  for (const e of entries) varint(e.length, out);
  entries.forEach((e, i) => {
    const prev = entries[i - 1];
    varint(i > 0 && e.offset === prev.offset + prev.length ? 0 : e.offset + 1, out);
  });
  return new Uint8Array(out);
}

async function gzip(bytes) {
  return new Uint8Array(await new Response(new Blob([bytes]).stream().pipeThrough(new CompressionStream("gzip"))).arrayBuffer());
}

/**
 * tiles: [{ z, x, y, bytes }]. With [leafEvery], the root points at leaf directories of that many entries.
 * Identical tiles next to each other become one run, as real archives store repeated ocean tiles.
 */
async function buildArchive(tiles, { leafEvery = 0, compress = true } = {}) {
  const sorted = tiles.map((t) => ({ ...t, tileId: zxyToTileId(t.z, t.x, t.y) })).sort((a, b) => a.tileId - b.tileId);
  const data = [];
  const entries = [];
  let offset = 0;
  for (const t of sorted) {
    const last = entries.at(-1);
    const prevTile = sorted[sorted.indexOf(t) - 1];
    if (last && prevTile && last.tileId + last.runLength === t.tileId && String(prevTile.bytes) === String(t.bytes)) {
      last.runLength++;
      continue;
    }
    entries.push({ tileId: t.tileId, offset, length: t.bytes.length, runLength: 1 });
    data.push(t.bytes);
    offset += t.bytes.length;
  }
  const pack = compress ? gzip : async (b) => b;
  let root;
  let leaves = new Uint8Array(0);
  if (leafEvery > 0) {
    const rootEntries = [];
    const leafParts = [];
    let leafOffset = 0;
    for (let i = 0; i < entries.length; i += leafEvery) {
      const bytes = await pack(directory(entries.slice(i, i + leafEvery)));
      rootEntries.push({ tileId: entries[i].tileId, offset: leafOffset, length: bytes.length, runLength: 0 });
      leafParts.push(bytes);
      leafOffset += bytes.length;
    }
    root = await pack(directory(rootEntries));
    leaves = concat(leafParts);
  } else {
    root = await pack(directory(entries));
  }
  const tileData = concat(data);
  const header = new Uint8Array(127);
  header.set([..."PMTiles"].map((c) => c.charCodeAt(0)));
  header[7] = 3;
  const view = new DataView(header.buffer);
  const rootOffset = 127;
  const tileOffset = rootOffset + root.length;
  const leafOffset = tileOffset + tileData.length;
  const set = (at, n) => view.setBigUint64(at, BigInt(n), true);
  set(8, rootOffset); set(16, root.length);
  set(24, leafOffset + leaves.length); set(32, 0);
  set(40, leafOffset); set(48, leaves.length);
  set(56, tileOffset); set(64, tileData.length);
  view.setUint8(97, compress ? 2 : 1);
  view.setUint8(98, 1);
  view.setUint8(99, 1);
  view.setUint8(100, 0);
  view.setUint8(101, 14);
  return concat([header, root, tileData, leaves]);
}

function concat(parts) {
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let at = 0;
  for (const p of parts) { out.set(p, at); at += p.length; }
  return out;
}

function reader(bytes) {
  const reads = [];
  const read = async (offset, length) => {
    reads.push([offset, length]);
    return bytes.slice(offset, offset + length).buffer;
  };
  return { read, reads };
}

const enc = (s) => new TextEncoder().encode(s);
const dec = (b) => new TextDecoder().decode(b);

// --- Tests --------------------------------------------------------------------------------------------------

test("tile ids follow the spec's Hilbert order", () => {
  assert.equal(zxyToTileId(0, 0, 0), 0);
  assert.deepEqual([[0, 0], [0, 1], [1, 1], [1, 0]].map(([x, y]) => zxyToTileId(1, x, y)), [1, 2, 3, 4]);
  assert.equal(zxyToTileId(2, 0, 0), 5);
  assert.equal(zxyToTileId(4, 0, 0), 85);
  // Boulder at zoom 14: this id found the right tile in the live US archive (Dec 6).
  assert.equal(zxyToTileId(14, 3401, 6201), 143035005);
  assert.throws(() => zxyToTileId(2, 4, 0));
});

test("directory entries: deltas, runs and offsets that follow on", () => {
  const entries = [
    { tileId: 5, offset: 0, length: 10, runLength: 1 },
    { tileId: 6, offset: 10, length: 4, runLength: 3 },
    { tileId: 20, offset: 100, length: 7, runLength: 1 },
    { tileId: 21, offset: 107, length: 1, runLength: 0 },
  ];
  assert.deepEqual(parseDirectory(directory(entries)), entries);
  assert.equal(findEntry(entries, 7).tileId, 6);
  assert.equal(findEntry(entries, 8).tileId, 6);
  assert.equal(findEntry(entries, 9), null);
  assert.equal(findEntry(entries, 4), null);
  assert.equal(findEntry(entries, 500).tileId, 21);
});

test("big offsets survive the varint", () => {
  const entries = [{ tileId: 143035005, offset: 7_814_017_952, length: 58196, runLength: 1 }];
  assert.deepEqual(parseDirectory(directory(entries)), entries);
});

const sample = [
  { z: 0, x: 0, y: 0, bytes: enc("world") },
  { z: 1, x: 0, y: 0, bytes: enc("nw") },
  { z: 1, x: 1, y: 0, bytes: enc("ne") },
  { z: 3, x: 1, y: 2, bytes: enc("ocean") },
  { z: 3, x: 1, y: 3, bytes: enc("ocean") },
  { z: 14, x: 3401, y: 6201, bytes: enc("boulder") },
];

for (const options of [{}, { compress: false }, { leafEvery: 2 }]) {
  test(`reads tiles back (${JSON.stringify(options)})`, async () => {
    const { read, reads } = reader(await buildArchive(sample, options));
    const archive = new Archive(read);
    for (const t of sample) assert.equal(dec((await archive.tile(t.z, t.x, t.y)).data), dec(t.bytes), `${t.z}/${t.x}/${t.y}`);
    assert.equal(await archive.tile(1, 0, 1), null);
    assert.equal(await archive.tile(14, 3402, 6201), null);
    // The header and root come from one read; leaves are read once each.
    const before = reads.length;
    await archive.tile(14, 3401, 6201);
    assert.equal(reads.length, before + 1);
  });
}

test("refuses other files", async () => {
  const archive = new Archive(async () => new Uint8Array(16384).buffer);
  await assert.rejects(archive.tile(0, 0, 0), /Not a PMTiles archive/);
});

test("a tile is sent unpacked, the first time and from the edge cache", async () => {
  const bytes = await buildArchive([{ z: 1, x: 0, y: 0, bytes: await gzip(enc("trees")) }]);
  bytes[98] = 2; // the tiles are gzipped, as in the real archives
  const MAPS = { get: async (_, { range }) => ({ arrayBuffer: async () => bytes.slice(range.offset, range.offset + range.length).buffer }) };
  const kept = new Map();
  // Cloudflare's cache gave back gzipped bytes without their Content-Encoding (Session W4): nothing may rely on it.
  globalThis.caches = { default: {
    match: async (r) => kept.get(r.url)?.clone(),
    put: async (r, res) => { const headers = new Headers(res.headers); headers.delete("Content-Encoding"); kept.set(r.url, new Response(await res.arrayBuffer(), { headers })); },
  } };
  try {
    for (let i = 0; i < 2; i++) {
      const waits = [];
      const res = await route(new Request("https://share.ridgelinegps.com/tiles/edge-test/1/0/0.mvt?v=2"), { MAPS }, { waitUntil: (p) => waits.push(p) });
      assert.equal(res.headers.get("Content-Encoding"), null);
      assert.equal(await res.text(), "trees");
      await Promise.all(waits);
    }
    assert.equal(kept.size, 1);
  } finally {
    delete globalThis.caches;
  }
});
