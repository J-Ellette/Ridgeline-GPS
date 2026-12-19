// X9. Inputs come from the published map archive, never from the model.
const day = 86400000;
function fresh(value, now) {
  const age = now - Date.parse(value);
  return age >= 0 && age < day;
}

export async function evidence(env, criteria, now = Date.now()) {
  const data = {now, camps:[], fire:null};
  if (criteria.days > 1 || criteria.camping) {
    // Only reviewed site-specific permissions may qualify. OSM campsite
    // markers and Recreation.gov facility descriptions alone are insufficient.
    try {
      const record = await (await env.MAPS.get("itineraries/v1/camps.json")).json();
      if (record.format === "ridgeline-camp-permissions-v1" && Array.isArray(record.sites))
        data.camps = record.sites.filter(site => site?.permitted === true &&
          typeof site.name === "string" && site.name.trim() && typeof site.poi === "string" &&
          /^https:\/\/([a-z0-9-]+\.)+gov\//i.test(site.url) && fresh(site.checked,now) &&
          Date.parse(site.validThrough) >= now + criteria.days * day &&
          (!criteria.dogs || site.dogs === true));
    } catch { /* Missing evidence leaves the request unresolved. */ }
  }
  if (criteria.fire !== "any") {
    try {
      const meta = await (await env.MAPS.get("firerules/v1/manifest.json")).json();
      if (!fresh(meta.checked,now) || !/^firerules\/v1\/us-[0-9-]+\.json\.gz$/.test(meta.path)) return data;
      const file = await env.MAPS.get(meta.path);
      const doc = await new Response(file.body.pipeThrough(new DecompressionStream("gzip"))).json();
      if (doc.format !== "ridgeline-firerules" || doc.version !== meta.version ||
          !doc.sources?.length || doc.sources.some(s => s.ok !== true) || !Array.isArray(doc.areas)) return data;
      data.fire = {areas:doc.areas,checked:meta.checked,sources:doc.sources};
    } catch { /* Never infer permission from an outage. */ }
  }
  return data;
}

function rings(area) {
  return area.rings.map(values => {
    if (values.length < 6 || values.length % 2) throw Error("Invalid boundary");
    const line = [];
    let x = 0, y = 0;
    for (let i=0; i<values.length; i+=2) {
      x += values[i]; y += values[i+1];
      if (!Number.isFinite(x+y)) throw Error("Invalid boundary");
      line.push([x/1e5,y/1e5]);
    }
    return line;
  });
}

function side(a,b,p) {
  return (b[0]-a[0])*(p[1]-a[1]) - (b[1]-a[1])*(p[0]-a[0]);
}
function overlaps(a,b,c,d) {
  return Math.max(a,b) >= Math.min(c,d) && Math.min(a,b) <= Math.max(c,d);
}

// A route can cross a narrow order even when both endpoints are outside.
// Boundary contact disqualifies a clear result. Ring parity handles holes.
function relation(line,area) {
  const [w,s,e,n] = area.bbox;
  const xs=line.map(p=>p[0]), ys=line.map(p=>p[1]);
  if (!overlaps(w,e,Math.min(...xs),Math.max(...xs)) ||
      !overlaps(s,n,Math.min(...ys),Math.max(...ys))) return "outside";
  let inside=false;
  const [x,y] = line[0];
  for (const ring of rings(area)) {
    let a=ring.at(-1);
    for (const b of ring) {
      if ((a[1]>y)!==(b[1]>y) && x < (b[0]-a[0])*(y-a[1])/(b[1]-a[1])+a[0]) inside=!inside;
      for (let i=1;i<line.length;i++) {
        const c=line[i-1],d=line[i];
        if (overlaps(a[0],b[0],c[0],d[0]) && overlaps(a[1],b[1],c[1],d[1]) &&
            side(a,b,c)*side(a,b,d)<=0 && side(c,d,a)*side(c,d,b)<=0) return "boundary";
      }
      a=b;
    }
  }
  return inside ? "inside" : "outside";
}

export function fireCheck(points, fire, requirement) {
  if (requirement === "any") return {};
  if (!fire) return {gap:"Current fire restrictions are unverified"};
  const line=points.map(p=>[p.lon,p.lat]);
  let coverage;
  for (const area of fire.areas) {
    const match=relation(line,area);
    if (match==="outside") continue;
    if (area.stage!=="none") return {gap:"A fire order may affect this route"};
    const source=fire.sources.find(s=>s.id===area.src);
    if (match==="inside" && source?.lands==="all" && source.ok) coverage=source;
  }
  if (!coverage || requirement==="verified_none")
    return {gap:"No agency confirmation of unrestricted fire use"};
  return {note:coverage.name+" lists no restrictions at the last check ("+fire.checked+"). Check with the land manager before using fire."};
}

export function stages(points, sites, days, distance) {
  if (days < 2 || days > 7 || sites.length < days-1) return null;
  const along=[0];
  const coords=points.map(p=>[p.lat,p.lon]);
  for (let i=1;i<coords.length;i++) along.push(along[i-1]+distance(coords[i-1],coords[i]));
  const total=along.at(-1);
  if (!(total>0)) return null;
  const result=[];
  let start=0;
  for (let i=1;i<days;i++) {
    const ideal=total*i/days;
    let best;
    for (const site of sites) {
      if (result.some(r=>r.poi===site.poi)) continue;
      for (let j=start+1;j<points.length-1;j++) {
        const error=Math.abs(along[j]-ideal);
        if (error>total/days*0.4 || error>=(best?.error ?? Infinity)) continue;
        const offset=distance(coords[j],[site.lat,site.lon]);
        if (offset<=50) best={site,j,error,offset};
      }
    }
    if (!best) return null;
    result.push({day:i,meters:Math.round(along[best.j]-along[start]),endIndex:best.j,
      poi:best.site.poi,camp:best.site.name,url:best.site.url,offsetMeters:Math.ceil(best.offset)});
    start=best.j;
  }
  result.push({day:days,meters:Math.round(total-along[start]),endIndex:points.length-1});
  return result;
}
