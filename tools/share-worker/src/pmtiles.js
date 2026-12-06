/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

/**
 * Reads single tiles out of a PMTiles v3 archive (https://github.com/protomaps/PMTiles/blob/main/spec/v3/spec.md)
 * with byte-range reads, so the shared page can show the Outdoors map without a map library of its own.
 *
 * [readRange(offset, length)] returns an ArrayBuffer; the Worker reads from the R2 bucket, tests from memory.
 */

const HEADER_BYTES = 127;
/** The spec keeps the header and root directory inside the first 16 KiB. */
const FIRST_READ = 16384;
export const COMPRESSION = { UNKNOWN: 0, NONE: 1, GZIP: 2, BROTLI: 3, ZSTD: 4 };

/** The tile's position on the Hilbert curve, after every tile of the zoom levels above it. */
export function zxyToTileId(z, x, y) {
  if (z > 26) throw new RangeError("Zoom too deep");
  const n = 2 ** z;
  if (x < 0 || y < 0 || x >= n || y >= n) throw new RangeError("Tile outside the zoom level");
  let acc = 0;
  for (let t = 0; t < z; t++) acc += 4 ** t;
  const xy = [x, y];
  let d = 0;
  for (let s = n / 2; s >= 1; s /= 2) {
    const rx = (xy[0] & s) > 0 ? 1 : 0;
    const ry = (xy[1] & s) > 0 ? 1 : 0;
    d += s * s * ((3 * rx) ^ ry);
    if (ry === 0) {
      if (rx === 1) {
        xy[0] = s - 1 - xy[0];
        xy[1] = s - 1 - xy[1];
      }
      [xy[0], xy[1]] = [xy[1], xy[0]];
    }
  }
  return acc + d;
}

function uint64(view, at) {
  return Number(view.getBigUint64(at, true));
}

export function parseHeader(buffer) {
  const bytes = new Uint8Array(buffer, 0, HEADER_BYTES);
  const magic = String.fromCharCode(...bytes.slice(0, 7));
  if (magic !== "PMTiles") throw new Error("Not a PMTiles archive");
  if (bytes[7] !== 3) throw new Error(`PMTiles version ${bytes[7]} isn't supported`);
  const view = new DataView(buffer);
  return {
    rootDirectoryOffset: uint64(view, 8),
    rootDirectoryLength: uint64(view, 16),
    metadataOffset: uint64(view, 24),
    metadataLength: uint64(view, 32),
    leafDirectoryOffset: uint64(view, 40),
    leafDirectoryLength: uint64(view, 48),
    tileDataOffset: uint64(view, 56),
    tileDataLength: uint64(view, 64),
    internalCompression: view.getUint8(97),
    tileCompression: view.getUint8(98),
    tileType: view.getUint8(99),
    minZoom: view.getUint8(100),
    maxZoom: view.getUint8(101),
    minLon: view.getInt32(102, true) / 1e7,
    minLat: view.getInt32(106, true) / 1e7,
    maxLon: view.getInt32(110, true) / 1e7,
    maxLat: view.getInt32(114, true) / 1e7,
  };
}

/** Unsigned LEB128, kept exact past 32 bits (archives are many gigabytes). */
function varintReader(bytes) {
  let pos = 0;
  return () => {
    let value = 0;
    let scale = 1;
    for (;;) {
      if (pos >= bytes.length) throw new Error("Directory ends early");
      const b = bytes[pos++];
      value += (b & 0x7f) * scale;
      if (b < 0x80) return value;
      scale *= 128;
      if (scale > 2 ** 63) throw new Error("Varint too long");
    }
  };
}

export function parseDirectory(bytes) {
  const next = varintReader(bytes);
  const count = next();
  const entries = new Array(count);
  let lastId = 0;
  for (let i = 0; i < count; i++) {
    lastId += next();
    entries[i] = { tileId: lastId, offset: 0, length: 0, runLength: 1 };
  }
  for (let i = 0; i < count; i++) entries[i].runLength = next();
  for (let i = 0; i < count; i++) entries[i].length = next();
  for (let i = 0; i < count; i++) {
    const v = next();
    entries[i].offset = v === 0 && i > 0 ? entries[i - 1].offset + entries[i - 1].length : v - 1;
  }
  return entries;
}

/** The entry holding [tileId]: a tile run that covers it, or a leaf directory that may. */
export function findEntry(entries, tileId) {
  let lo = 0;
  let hi = entries.length - 1;
  while (lo <= hi) {
    const mid = (lo + hi) >> 1;
    const cmp = tileId - entries[mid].tileId;
    if (cmp > 0) lo = mid + 1;
    else if (cmp < 0) hi = mid - 1;
    else return entries[mid];
  }
  if (hi >= 0) {
    const e = entries[hi];
    if (e.runLength === 0 || tileId - e.tileId < e.runLength) return e;
  }
  return null;
}

export async function decompress(buffer, compression) {
  if (compression === COMPRESSION.NONE || compression === COMPRESSION.UNKNOWN) return buffer;
  if (compression !== COMPRESSION.GZIP) throw new Error(`Compression ${compression} isn't supported`);
  const stream = new Blob([buffer]).stream().pipeThrough(new DecompressionStream("gzip"));
  return new Response(stream).arrayBuffer();
}

/** One archive: the header and root directory are read once; leaf directories are kept, most recent 64. */
export class Archive {
  constructor(readRange) {
    this.readRange = readRange;
    this.leaves = new Map();
    this.start = null;
  }

  async header() {
    if (!this.start) {
      this.start = (async () => {
        const first = await this.readRange(0, FIRST_READ);
        const header = parseHeader(first);
        const end = header.rootDirectoryOffset + header.rootDirectoryLength;
        const rootBytes = end <= first.byteLength
          ? first.slice(header.rootDirectoryOffset, end)
          : await this.readRange(header.rootDirectoryOffset, header.rootDirectoryLength);
        const root = parseDirectory(new Uint8Array(await decompress(rootBytes, header.internalCompression)));
        return { header, root };
      })();
      this.start.catch(() => { this.start = null; });
    }
    return this.start;
  }

  async leaf(header, offset, length) {
    const key = `${offset}:${length}`;
    let entries = this.leaves.get(key);
    if (entries) {
      this.leaves.delete(key);
    } else {
      const raw = await this.readRange(header.leafDirectoryOffset + offset, length);
      entries = parseDirectory(new Uint8Array(await decompress(raw, header.internalCompression)));
      if (this.leaves.size >= 64) this.leaves.delete(this.leaves.keys().next().value);
    }
    this.leaves.set(key, entries);
    return entries;
  }

  /** The tile's stored bytes (still compressed as the header says), or null where there's no tile. */
  async tile(z, x, y) {
    const { header, root } = await this.header();
    if (z < header.minZoom || z > header.maxZoom) return null;
    const tileId = zxyToTileId(z, x, y);
    let entries = root;
    for (let depth = 0; depth < 4; depth++) {
      const entry = findEntry(entries, tileId);
      if (!entry) return null;
      if (entry.runLength > 0) {
        return { data: await this.readRange(header.tileDataOffset + entry.offset, entry.length), header };
      }
      entries = await this.leaf(header, entry.offset, entry.length);
    }
    throw new Error("Directories nested too deep");
  }
}
