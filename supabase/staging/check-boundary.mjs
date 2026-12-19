import assert from "node:assert/strict";
import { createZoneResolver } from "../guardian-zones.mjs";
import { matchWarning } from "../guardian-matcher.mjs";

// Optional live check. Only the public zone URL goes over the network.
// Both the warning and the city-center watches are synthetic.
const affectedZones = ["https://api.weather.gov/zones/county/ORC001"];
const zones = await createZoneResolver()(affectedZones);
const boundary = zones.get("ORC001");
assert.ok(boundary, "Baker County boundary unavailable");
const now = Date.now();
const properties = {id:"exercise",event:"Fire Warning",messageType:"Alert",
  status:"Actual",senderName:"Local exercise",affectedZones};
const watches = [["Baker City",44.775,-117.834],["Portland",45.52,-122.68]].map(
  ([place_id,latitude,longitude]) => ({place_id,latitude,longitude,kind:"WARNINGS",
    user_id:"exercise",radius_miles:1,consent_at:new Date(now-10000)}));
for (const geometry of [null,boundary]) {
  const row = {id:properties.id,event:properties.event,kind:properties.messageType,
    issued:now-1000,expires:now+60000,replaced:0,raw:JSON.stringify({properties,geometry})};
  const result = matchWarning(row,watches,geometry ? new Map() : zones,now);
  assert.equal(result.state,"complete");
  assert.deepEqual(result.candidates.map(c=>c.places),[["Baker City"]]);
}
console.log("ORC001 passed both zone and polygon checks");
