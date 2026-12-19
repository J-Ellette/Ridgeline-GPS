import test from "node:test";
import assert from "node:assert/strict";
import { sharedMapView, wireMapLocation, wireMapShare } from "../public/map-controls.js";

const control = () => {
  let click;
  return { disabled:false, addEventListener(event,fn) { assert.equal(event,"click"); click=fn; }, click:()=>click() };
};
const map = () => ({ getCenter:()=>({lat:40.01,lng:-105.29}), getZoom:()=>13, flyTo:()=>{} });
const browser = (write=async()=>{}) => ({ location:{href:"https://ridgelinegps.com/trails/CO/w1?keep=1#main"},
  navigator:{clipboard:{writeText:write}}, history:{replaceState:()=>{}} });

test("shared map views preserve explicit coordinates and reject missing or invalid ones", () => {
  assert.deepEqual(sharedMapView("?lat=40&lon=-105&z=10"),{lat:40,lon:-105,zoom:10});
  assert.deepEqual(sharedMapView("?lat=40&lon=-105&z=bad"),{lat:40,lon:-105,zoom:13});
  assert.deepEqual(sharedMapView("?lat=40&lon=-105"),{lat:40,lon:-105,zoom:13});
  assert.equal(sharedMapView("?lat=90&lon=-105"),null);
  assert.equal(sharedMapView("?lat=40"),null);
});

test("share map copies the current view and preserves the page and existing query", async () => {
  const button=control(), messages=[], copied=[];
  const b=browser(async url=>copied.push(url));
  wireMapShare(button,map,m=>messages.push(m),b);
  await button.click();
  assert.deepEqual(copied,["https://ridgelinegps.com/trails/CO/w1?keep=1&lat=40.01000&lon=-105.29000&z=13.00#main"]);
  assert.deepEqual(messages,["Map link copied."]);
});

test("share fallback updates the address and location is opt-in on embedded maps", async () => {
  const button=control(), messages=[];
  let address;
  const b=browser(async()=>{throw Error("denied");});
  b.history.replaceState=(_,__,url)=>{address=url;};
  wireMapShare(button,map,m=>messages.push(m),b);
  await button.click();
  assert.equal(address,"/trails/CO/w1?keep=1&lat=40.01000&lon=-105.29000&z=13.00#main");
  assert.match(messages[0],/Couldn't copy automatically/);
  const locate=control(), found=[];
  const current=map(); current.flyTo=options=>found.push(options);
  const geo={navigator:{geolocation:{getCurrentPosition(success){success({coords:{latitude:40,longitude:-105}});}}}};
  wireMapLocation(locate,()=>current,m=>messages.push(m),geo);
  assert.deepEqual(found,[]);
  locate.click();
  assert.deepEqual(found,[{center:[-105,40],zoom:13,duration:0}]);
  assert.equal(locate.disabled,false);
});
