/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
import { test } from "node:test";
import assert from "node:assert/strict";
import { ridbFacilities } from "../src/ridb.js";

const BASE = "https://share.ridgelinegps.com";
const env = { RIDB_API_KEY: "test-key" };
const RECDATA = [
  { FacilityID: "232", FacilityName: "Far Campground", FacilityTypeDescription: "Campground", FacilityLatitude: 40.2, FacilityLongitude: -105.3, Reservable: true, FacilityReservationURL: "" },
  { FacilityID: "99", FacilityName: "Near Permit Office", FacilityTypeDescription: "Permit", FacilityLatitude: 40.01, FacilityLongitude: -105.27, Reservable: true, FacilityReservationURL: "https://www.recreation.gov/permits/99" },
  { FacilityID: "5", FacilityName: "A Visitor Center", FacilityTypeDescription: "Facility", FacilityLatitude: 40.0, FacilityLongitude: -105.27 },
  { FacilityID: "6", FacilityName: "Bad Link", FacilityTypeDescription: "Campground", FacilityLatitude: 40.05, FacilityLongitude: -105.3, FacilityReservationURL: "javascript:alert(1)" },
  { FacilityID: "7", FacilityName: "No Place", FacilityTypeDescription: "Campground", FacilityLatitude: 0, FacilityLongitude: 0 },
];

function ridb(calls) {
  return async (url, init) => {
    calls.push({ url, key: init?.headers?.apikey });
    return new Response(JSON.stringify({ RECDATA }));
  };
}

function memoryCache() {
  const store = new Map();
  return {
    store,
    async match(request) {
      const hit = store.get(request.url);
      return hit ? new Response(hit) : undefined;
    },
    async put(request, response) {
      store.set(request.url, await response.text());
    },
  };
}

test("RIDB: campgrounds and permit offices nearest first, safe links, key in a header only, cached", async () => {
  const calls = [];
  const cache = memoryCache();
  const url = new URL(`${BASE}/api/ridb/facilities?lat=40.0150&lon=-105.2705`);
  const first = await ridbFacilities(url, env, null, ridb(calls), cache);
  assert.equal(first.status, 200);
  assert.deepEqual(first.body.facilities.map((f) => f.id), ["99", "6", "232"]);
  assert.equal(first.body.facilities[1].url, "https://www.recreation.gov/camping/campgrounds/6");
  assert.equal(first.body.facilities[2].url, "https://www.recreation.gov/camping/campgrounds/232");
  assert.equal(first.body.facilities[0].url, "https://www.recreation.gov/permits/99");
  assert.ok(calls.every((c) => c.key === "test-key" && !c.url.includes("test-key")));
  assert.ok([...cache.store.keys()].every((k) => !k.includes("test-key")));

  await ridbFacilities(new URL(`${BASE}/api/ridb/facilities?lat=40.0160&lon=-105.2710`), env, null, ridb(calls), cache);
  assert.equal(calls.length, 1, "a nearby second ask shares the cached answer");
});

test("RIDB: unset key, bad input and upstream failure", async () => {
  const url = new URL(`${BASE}/api/ridb/facilities?lat=40&lon=-105`);
  assert.equal((await ridbFacilities(url, { RIDB_API_KEY: "" }, null, ridb([]), memoryCache())).status, 503);
  assert.equal((await ridbFacilities(new URL(`${BASE}/api/ridb/facilities?lat=x&lon=1`), env, null, ridb([]), memoryCache())).status, 400);
  const down = async () => new Response("no", { status: 500 });
  assert.equal((await ridbFacilities(url, env, null, down, memoryCache())).status, 502);
});
