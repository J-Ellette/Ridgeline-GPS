// Match GuardianText.warningText and the English Android notification resources.
const civil = new Set(["Evacuation Immediate","Shelter In Place Warning","Fire Warning",
  "Civil Emergency Message","Civil Danger Warning","Local Area Emergency","Tsunami Warning","Tsunami Advisory"]);
const weather = new Set(["Red Flag Warning","Flash Flood Warning","Fire Weather Watch"]);
export function notification(item, p) {
  if (item.kind === "Cancel") return "Cancellation recorded. No new warning notification.";
  if (!civil.has(item.event) && !weather.has(item.event)) return "Outside the Android NWS watch list.";
  const message = civil.has(item.event) ? [...new Set([p.headline,p.description,p.instruction].filter(Boolean))].join("\n") : "";
  const text = [item.event+" near you",item.agency,message || p.headline || item.area || item.event].filter(Boolean);
  if (item.expires) {
    const parts = new Intl.DateTimeFormat("en-US",{month:"short",day:"numeric",year:"numeric",
      hour:"2-digit",minute:"2-digit",hourCycle:"h23",timeZoneName:"short"}).formatToParts(item.expires);
    const v = Object.fromEntries(parts.map(x=>[x.type,x.value]));
    text.push(`Expires ${v.month} ${v.day}, ${v.year} ${v.hour}:${v.minute} ${v.timeZoneName}`);
  }
  return text.join("\n")+"\n\nGuardian isn't an official evacuation warning. Follow local authorities and emergency alerts.";
}

export function deliveryEvidence(deliveries=[]) {
  if (deliveries.some(d=>d.state==="accepted" || d.provider_id)) return "Provider accepted · Device receipt unknown";
  if (deliveries.some(d=>d.last_outcome==="rejected")) return "Provider rejected · Device receipt unknown";
  if (deliveries.length && deliveries.every(d=>d.state==="dry-run")) return "Dry-run only · Provider not contacted · Device receipt unknown";
  return "Provider acceptance unknown · Device receipt unknown";
}

export function zoneOptions(p, checks) {
  const matched = new Set(checks.filter(c=>c.mode==="preview" && c.outcome==="eligible").map(c=>c.zone));
  const zones = Array.isArray(p.affectedZones) ? p.affectedZones : [];
  return [...new Set(zones)].filter(z=>typeof z==="string" && z.startsWith("https://api.weather.gov/zones/"))
    .map(url=>({url,code:url.split("/").pop(),matched:matched.has(url.split("/").pop())}))
    .sort((a,b)=>Number(b.matched)-Number(a.matched));
}

export function polygonBounds(geometry) {
  const polygons = geometry?.type==="Polygon" ? [geometry.coordinates] :
    geometry?.type==="MultiPolygon" ? geometry.coordinates : null;
  if (!Array.isArray(polygons) || !polygons.length) return null;
  const b=[180,90,-180,-90];
  for (const polygon of polygons) {
    if (!Array.isArray(polygon) || !polygon.length) return null;
    for (const ring of polygon) {
      if (!Array.isArray(ring) || ring.length<4) return null;
      for (const xy of ring) {
        if (!Array.isArray(xy)) return null;
        const [x,y]=xy;
        if (!Number.isFinite(x)||!Number.isFinite(y)||Math.abs(x)>180||Math.abs(y)>90) return null;
        b[0]=Math.min(b[0],x); b[1]=Math.min(b[1],y);
        b[2]=Math.max(b[2],x); b[3]=Math.max(b[3],y);
      }
    }
  }
  return b;
}

export function examples(now) {
  const box = (x,y,w) => ({type:"Polygon",coordinates:[[[x,y],[x+w,y],[x+w,y+w],[x,y+w],[x,y]]]});
  const samples = new Map();
  for (const [id,event,kind] of [["duplicate","Flash Flood Warning","Alert"],
      ["order","Evacuation Immediate","Alert"],["exercise","Evacuation Immediate","Alert"],["cancel","Evacuation Immediate","Cancel"],
      ["offline","Red Flag Warning","Alert"]]) {
    const p={event,headline:"EXERCISE ONLY · "+id,description:"Simulated report for training.",
      messageType:kind,affectedZones:["https://api.weather.gov/zones/forecast/XXZ001"]};
    const item={id,event,kind,area:"Fictional training area",agency:"Practice desk",severity:"Severe",
      issued:now-(id==="order"?600000:300000),received:now-60000,expires:now+600000,
      raw:JSON.stringify({properties:p,geometry:box(-109,39,0.25)})};
    samples.set(id,{item,history:[],related:[],lastGoodAt:now,zoneGeometry:box(-109.1,38.96,0.31),
      duplicate:id==="duplicate"?{repeats:2,last_seen:now}:null,
      checks:[{mode:"preview",zone:"XXZ001",outcome:kind==="Cancel"?"cancel-or-test":"eligible",checked:now}]});
  }
  const exercise=samples.get("exercise");
  const p=JSON.parse(exercise.item.raw).properties;
  Object.assign(p,{headline:"Exercise only",description:"Practice message",instruction:"Training instruction"});
  Object.assign(exercise.item,{agency:"Exercise agency",area:"Practice area",expires:Math.ceil((now+600000)/60000)*60000,
    raw:JSON.stringify({...JSON.parse(exercise.item.raw),properties:p})});
  samples.get("order").related.push(samples.get("cancel").item);
  samples.get("cancel").related.push(samples.get("order").item);
  return samples;
}
