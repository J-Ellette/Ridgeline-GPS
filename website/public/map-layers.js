export const TERRAIN_TILES = "/api/terrain/{z}/{x}/{y}.webp";
export const POI_GROUPS = {
  water: { label: "Water", symbol: "W", color: "#1683ad", classes: ["spring", "drinking_water"] },
  camps: { label: "Camps & shelters", symbol: "C", color: "#8a5b2d", classes: ["camp_site", "wilderness_hut", "alpine_hut", "shelter"] },
  access: { label: "Trailheads & parking", symbol: "T", color: "#31594b", classes: ["trailhead", "parking"] },
  views: { label: "Views & peaks", symbol: "P", color: "#70549a", classes: ["peak", "volcano", "saddle", "viewpoint", "waterfall"] },
  services: { label: "Services", symbol: "S", color: "#8b3c35", classes: ["ranger_station", "toilets", "picnic_table", "cave_entrance"] },
};

export function poiCategory(value) {
  return Object.keys(POI_GROUPS).find((key) => POI_GROUPS[key].classes.includes(value)) ?? null;
}

export function poiFilter(groups) {
  const classes = groups.flatMap((key) => POI_GROUPS[key]?.classes ?? []);
  return ["in", ["get", "class"], ["literal", classes.length ? classes : ["__none__"]]];
}

export function poiLabel(value) {
  return ({
    spring: "Spring", drinking_water: "Drinking water", camp_site: "Campsite", wilderness_hut: "Wilderness hut",
    alpine_hut: "Alpine hut", shelter: "Shelter", trailhead: "Trailhead", parking: "Parking", peak: "Peak",
    volcano: "Volcano", saddle: "Saddle / pass", viewpoint: "Viewpoint", waterfall: "Waterfall",
    ranger_station: "Ranger station", toilets: "Toilets", picnic_table: "Picnic table", cave_entrance: "Cave entrance",
  })[value] || "Point of interest";
}

export function addMapLayers(style, hillshade = false) {
  style.sources.terrain = {
    type: "raster-dem", tiles: [TERRAIN_TILES], tileSize: 512, maxzoom: 15, encoding: "terrarium",
    attribution: '<a href="https://mapterhorn.com/attribution" target="_blank" rel="noopener">Terrain © Mapterhorn</a>',
  };
  const hill = {
    id: "hillshade", type: "hillshade", source: "terrain",
    layout: { visibility: hillshade ? "visible" : "none" },
    paint: { "hillshade-exaggeration": 0.38, "hillshade-shadow-color": "#344c3a", "hillshade-highlight-color": "#fff7df", "hillshade-accent-color": "#7b8868" },
  };
  const after = style.layers.findIndex((layer) => layer.id === "landcover");
  style.layers.splice(after < 0 ? 1 : after + 1, 0, hill);
  const keys = Object.keys(POI_GROUPS);
  const classes = Object.values(POI_GROUPS).flatMap((g) => g.classes);
  const color = ["match", ["get", "class"], ...keys.flatMap((k) => [POI_GROUPS[k].classes, POI_GROUPS[k].color]), "#52665c"];
  const symbol = ["match", ["get", "class"], ...keys.flatMap((k) => [POI_GROUPS[k].classes, POI_GROUPS[k].symbol]), "•"];
  style.layers.push(
    { id: "poi-points", type: "circle", source: "outdoors", "source-layer": "poi", minzoom: 10, filter: ["in", ["get", "class"], ["literal", classes]],
      layout: { visibility: "none" }, paint: { "circle-radius": ["interpolate", ["linear"], ["zoom"], 10, 4, 14, 8], "circle-color": color, "circle-stroke-color": "#fff", "circle-stroke-width": 1.5 } },
    { id: "poi-symbols", type: "symbol", source: "outdoors", "source-layer": "poi", minzoom: 13, filter: ["in", ["get", "class"], ["literal", classes]],
      layout: { visibility: "none", "text-field": symbol, "text-font": ["Noto Sans Regular"], "text-size": 10, "text-allow-overlap": true },
      paint: { "text-color": "#fff" } },
    { id: "poi-names", type: "symbol", source: "outdoors", "source-layer": "poi", minzoom: 14, filter: ["in", ["get", "class"], ["literal", classes]],
      layout: { visibility: "none", "text-field": ["coalesce", ["get", "name"], ""], "text-font": ["Noto Sans Regular"], "text-size": 11, "text-offset": [0, 1.2], "text-anchor": "top", "text-max-width": 9 },
      paint: { "text-color": "#263d31", "text-halo-color": "#fff", "text-halo-width": 1.3 } },
  );
  return style;
}
