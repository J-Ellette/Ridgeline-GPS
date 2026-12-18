import { polygonBounds, zoneOptions } from "./guardian-review.js";

// The alert geometry is historical. NWS zone boundaries are resolved on demand and may have changed.
export function boundary(panel, record, fetchZone) {
  const {geometry,properties} = JSON.parse(record.item.raw);
  const alertBounds = polygonBounds(geometry);
  const options = zoneOptions(properties,record.checks);
  const label = document.createElement("p");
  label.textContent = alertBounds ? "Orange · issued polygon" : "No issued polygon supplied.";
  const select = document.createElement("select");
  select.setAttribute("aria-label","Compare NWS zone");
  for (const o of options) select.add(new Option(o.code+(o.matched?" · preview match":" · source zone"),o.url));
  if (options.length) label.textContent += " Blue · current zone boundary. Preview matches are coarse and do not establish device coverage.";
  const canvas = document.createElement("div");
  canvas.className = "boundary";
  const status = document.createElement("p");
  status.setAttribute("role","status");
  panel.append(label);
  if (!alertBounds && !options.length) return () => {};
  if (options.length) panel.append(select);
  panel.append(status,canvas);
  let map, disposed=false, sequence=0;
  const data = g => ({type:"Feature",properties:{},geometry:g});
  function add(id,g,color) {
    map.addSource(id,{type:"geojson",data:data(g)});
    map.addLayer({id,type:"fill",source:id,paint:{"fill-color":color,"fill-opacity":0.22}});
    map.addLayer({id:id+"-edge",type:"line",source:id,paint:{"line-color":color,"line-width":3}});
  }
  async function update() {
    const current=++sequence;
    if (map.getSource("zone")) {
      map.removeLayer("zone-edge"); map.removeLayer("zone"); map.removeSource("zone");
    }
    if (alertBounds) map.fitBounds(alertBounds,{padding:28,duration:0,maxZoom:13});
    if (!options.length) return;
    status.textContent="Loading zone…";
    try {
      const zone=record.zoneGeometry || await fetchZone(select.value);
      if (disposed || current!==sequence) return;
      const b=polygonBounds(zone);
      if (!b) throw Error("No polygon");
      add("zone",zone,"#1854bb");
      const bounds=alertBounds ? b.map((v,i)=>i<2?Math.min(v,alertBounds[i]):Math.max(v,alertBounds[i])) : b;
      map.fitBounds(bounds,{padding:28,duration:0,maxZoom:13});
      status.textContent="";
    } catch {
      if (!disposed && current===sequence) status.textContent="Zone boundary unavailable. Refer to the agency area description.";
    }
  }
  async function start() {
    const [lib,{outdoorsStyle},response] = await Promise.all([
      import("/static/maplibre-gl/maplibre-gl.mjs"),import("/static/map-style.js"),fetch("/api/map")
    ]);
    if (!response.ok) throw Error("Basemap unavailable");
    const style=outdoorsStyle(await response.json());
    if (disposed) return;
    map = new lib.Map({container:canvas,style,center:[-98,39],zoom:2,scrollZoom:false});
    map.addControl(new lib.NavigationControl({showCompass:false}));
    map.once("load",()=>{
      if (disposed) return;
      if (alertBounds) add("issued",geometry,"#c44900");
      select.onchange=update;
      update();
    });
  }
  start().catch(()=>{ if (!disposed) { canvas.hidden=true; status.textContent="Map unavailable. Report details remain available."; } });
  return ()=>{ disposed=true; map?.remove(); };
}
