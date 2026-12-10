/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

// The Outdoors map style for the share pages (the trip plan, and shared trails and routes), drawn from the
// same R2 archive the app uses, through this Worker. [m] is /api/map's answer.
export function outdoorsStyle(m) {
  const font = ["Noto Sans Regular"];
  return {
    version: 8,
    glyphs: `${location.origin}/static/glyphs/{fontstack}/{range}.pbf`,
    sources: {
      outdoors: {
        type: "vector",
        // v=2: copies cached before Session W4 can't be read, so they're never asked for again.
        tiles: [`${location.origin}/tiles/${m.archive}/{z}/{x}/{y}.mvt?v=2`],
        minzoom: m.minzoom,
        maxzoom: m.maxzoom,
        attribution: '<a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">© OpenStreetMap contributors</a>',
      },
    },
    layers: [
      { id: "land", type: "background", paint: { "background-color": "#F2EFE7" } },
      {
        id: "landcover", type: "fill", source: "outdoors", "source-layer": "landcover",
        paint: {
          "fill-color": ["match", ["get", "class"],
            "wood", "#C7DDB5", "scrub", "#D5E3BF", "grass", "#E1EBC8", "rock", "#E2DED7", "ice", "#F3F8FB",
            "wetland", "#D2E6DF", "#EFE6C6"],
        },
      },
      { id: "protected", type: "fill", source: "outdoors", "source-layer": "protected", paint: { "fill-color": "#3C8D40", "fill-opacity": 0.07 } },
      { id: "protected-line", type: "line", source: "outdoors", "source-layer": "protected", paint: { "line-color": "#3C8D40", "line-opacity": 0.45, "line-width": 1.2 } },
      { id: "water", type: "fill", source: "outdoors", "source-layer": "water", paint: { "fill-color": "#A9D0EC" } },
      { id: "waterway", type: "line", source: "outdoors", "source-layer": "waterway", paint: { "line-color": "#6FAEDB", "line-width": ["interpolate", ["linear"], ["zoom"], 10, 0.6, 15, 1.6] } },
      {
        id: "road-casing", type: "line", source: "outdoors", "source-layer": "road",
        filter: ["!=", ["get", "class"], "track"],
        layout: { "line-cap": "round", "line-join": "round" },
        paint: { "line-color": "#B9B1A6", "line-width": ["interpolate", ["linear"], ["zoom"], 8, 1.2, 14, 6, 17, 14] },
      },
      {
        id: "road", type: "line", source: "outdoors", "source-layer": "road",
        filter: ["!=", ["get", "class"], "track"],
        layout: { "line-cap": "round", "line-join": "round" },
        paint: {
          "line-color": ["match", ["get", "class"], "motorway", "#E9A66C", "trunk", "#F0BE77", "primary", "#F6D689", "secondary", "#FBE7A9", "#FFFFFF"],
          "line-width": ["interpolate", ["linear"], ["zoom"], 8, 0.6, 14, 4, 17, 11],
        },
      },
      {
        id: "road-track", type: "line", source: "outdoors", "source-layer": "road",
        filter: ["==", ["get", "class"], "track"],
        paint: { "line-color": "#8A6A45", "line-width": 1.4, "line-dasharray": [3, 1.5] },
      },
      {
        id: "trail", type: "line", source: "outdoors", "source-layer": "trail",
        paint: { "line-color": "#A0522D", "line-width": ["interpolate", ["linear"], ["zoom"], 11, 0.8, 16, 2], "line-dasharray": [2.5, 1.5] },
      },
      {
        id: "trail-name", type: "symbol", source: "outdoors", "source-layer": "trail", minzoom: 13,
        layout: { "symbol-placement": "line", "text-field": ["get", "name"], "text-font": font, "text-size": 11 },
        paint: { "text-color": "#6B3A1E", "text-halo-color": "#FFFFFF", "text-halo-width": 1.4 },
      },
      {
        id: "place", type: "symbol", source: "outdoors", "source-layer": "place",
        layout: {
          "text-field": ["get", "name"], "text-font": font,
          "text-size": ["match", ["get", "class"], "city", 15, "town", 13, 11.5],
        },
        paint: { "text-color": "#33302B", "text-halo-color": "#FFFFFF", "text-halo-width": 1.5 },
      },
    ],
  };
}
