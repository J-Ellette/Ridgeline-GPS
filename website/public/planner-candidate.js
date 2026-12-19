import { decodeLines } from "./account-js/data.js";
import { draft, MAX_POINTS, point } from "./planner-data.js";

export function candidateDraft(row) {
  if (typeof row.geometry !== "string" || row.geometry.includes(" ")) return null;
  const lines = decodeLines(row.geometry);
  // Never bridge disconnected segments or truncate a long route.
  if (lines.length !== 1 || lines[0].length > MAX_POINTS) return null;
  return draft({name:row.name,points:lines[0].map(([lon,lat])=>point(lat,lon))});
}
