import test from "node:test";
import assert from "node:assert/strict";
import { requestPlannerLocation } from "../public/planner-location.js";
import { trailStateAt } from "../public/map-data.js";

test("planner location is opt-in and validates the coordinates before centering", () => {
  const messages = [], positions = [];
  requestPlannerLocation(null, p => positions.push(p), m => messages.push(m));
  assert.match(messages[0], /doesn't provide location/);
  assert.deepEqual(positions, []);
  requestPlannerLocation({ getCurrentPosition(success, failure, options) {
    assert.equal(options.timeout, 10000);
    assert.equal(options.maximumAge, 60000);
    success({ coords: { latitude: 36.06, longitude: -96 } });
  } }, p => positions.push(p), m => messages.push(m));
  assert.deepEqual(positions, [{ lat: 36.06, lon: -96, zoom: 13 }]);
  assert.equal(messages.at(-1), "Finding your location…");
  requestPlannerLocation({ getCurrentPosition(success) { success({coords:{latitude:91,longitude:0}}); } },
    p => positions.push(p), m => messages.push(m));
  assert.equal(positions.length, 1);
  assert.match(messages.at(-1), /couldn't be found/);
});

test("planner location reports denial and failure without changing the search center", () => {
  const messages = [], positions = [];
  for (const code of [1, 2, 3]) {
    requestPlannerLocation({getCurrentPosition(success,failure) { failure({code}); }},
      p => positions.push(p), m => messages.push(m));
  }
  requestPlannerLocation({getCurrentPosition() { throw Error("unavailable"); }},
    p => positions.push(p), m => messages.push(m));
  assert.match(messages[1], /permission was denied/);
  assert.match(messages[3], /couldn't be found/);
  assert.match(messages[5], /couldn't be found/);
  assert.match(messages[7], /couldn't be found/);
  assert.deepEqual(positions, []);
});

test("located coordinates select the containing trail state for AI search", () => {
  const states = [{code:"CO",bounds:[37,-109,41,-102]}, {code:"OK",bounds:[33,-103,37,-94]}];
  assert.equal(trailStateAt(states,36.06,-96),"OK");
  assert.equal(trailStateAt(states,40,-105),"CO");
  assert.equal(trailStateAt(states,45,-110),"");
});
