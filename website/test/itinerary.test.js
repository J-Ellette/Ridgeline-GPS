import test from "node:test";
import assert from "node:assert/strict";
import {gzipSync} from "node:zlib";
import {evidence,fireCheck} from "../src/itinerary.js";
import {routeCandidates} from "../src/trails.js";
import {encodeLine} from "../public/planner-data.js";

const now = Date.parse("2026-12-18T10:00Z");
const checked = new Date(now).toISOString();
const criteria = {dogs:true,camping:true,days:3,fire:"no_known",radiusMiles:20};
const points = [0,1,2,3].map(i=>({lat:40,lon:-105+i*.05}));
const records = [
  {format:"ridgeline-trails",region:"CO",count:1},
  {name:"Exercise",id:"w1",start:[40,-105],length_m:12800,dogs:true,geometry:encodeLine(points)},
  ...points.slice(1,3).map((p,i)=>({...p,poi:"p"+i,category:"BACKCOUNTRY_CAMPSITE"}))
];
const sites=[0,1].map(i=>({poi:"p"+i,permitted:true,dogs:true,checked,name:"Site "+i,
  validThrough:"2027-01-01",url:"https://example.gov/camp"}));
const box=(w,e,stage)=>({src:"a",stage,bbox:[w,39,e,41],rings:[
  [w*100000,3900000,Math.round((e-w)*100000),0,0,200000,Math.round((w-e)*100000),0]
]});
const clear = box(-106,-104,"none");
const order = box(-104.98,-104.97,"2");
const fire={format:"ridgeline-firerules",version:checked,
  sources:[{id:"a",lands:"all",ok:true,name:"Example"}],areas:[clear]};
const zipped = text=>({body:new Blob([gzipSync(text)]).stream()});
function archive(camps=sites, rules=fire, when=checked) {
  return {MAPS:{get:async path=>{
    if (path==="trails/manifest.json") return {json:async()=>({format:"ridgeline-trails",
      regions:[{name:"Colorado",code:"CO",bounds:[37,-109,41,-102],path:"trails/test/CO.ndjson.gz"}]})};
    if (path==="itineraries/v1/camps.json") return {json:async()=>({format:"ridgeline-camp-permissions-v1",sites:camps})};
    if (path==="firerules/v1/manifest.json") return {json:async()=>({checked:when,version:checked,path:"firerules/v1/us-20261218-1000.json.gz"})};
    if (path.startsWith("firerules/")) return zipped(JSON.stringify(rules));
    return zipped(records.map(r=>JSON.stringify(r)).join("\n"));
  }}};
}

test("three days use two distinct approved camping POIs and preserve the actual geometry",async()=>{
  const env=archive();
  const proof=await evidence(env,criteria,now);
  const {routes}=await routeCandidates(env,"CO",[40,-105],criteria,proof);
  assert.equal(routes[0].geometry,records[1].geometry);
  assert.deepEqual(routes[0].stages.map(s=>s.endIndex),[1,2,3]);
  assert.deepEqual(routes[0].stages.map(s=>s.poi),["p0","p1",undefined]);
  assert.match(routes[0].fireNote,/lists no restrictions/);
});

test("a marker alone, disallowed dog or expired permission cannot qualify",async()=>{
  for(const site of [{permitted:false},{dogs:false},{validThrough:"2026-12-17"},{url:"https://example.com"}]) {
    const env=archive([sites[0],{...sites[1],...site}]);
    const proof=await evidence(env,criteria,now);
    assert.equal((await routeCandidates(env,"CO",[40,-105],criteria,proof)).routes.length,0);
  }
});

test("a narrow order between vertices wins over a layer listing none",()=>{
  assert.match(fireCheck(points,{...fire,areas:[clear,order]},"no_known").gap,/order/);
  assert.ok(fireCheck(points,fire,"verified_none").gap);
  assert.ok(fireCheck(points,{...fire,areas:[]},"no_known").gap);
});

test("old or failed checks never show a clear fire result",async()=>{
  for (const env of [archive(sites,fire,"2026-12-16"),archive(sites,{...fire,sources:[{ok:false}]}),{}]) {
    const data=await evidence(env,criteria,now);
    assert.equal(data.fire,null);
    assert.ok(fireCheck(points,data.fire,"no_known").gap);
  }
});
