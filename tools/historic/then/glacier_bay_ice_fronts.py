"""Writes glacier-bay-ice-fronts.json from the USGS compilation of Glacier Bay's ice fronts (Session H07).

Source: Avdievitch, N.N., Bliss, A., and Coe, J.A., 2023, Digital compilation of historical ice terminus
positions of tide-water glaciers in Glacier Bay National Park and Preserve, Alaska: U.S. Geological Survey
data release, https://doi.org/10.5066/P9WDA76U (public domain, US government work).

Usage: pip install pyshp pyproj, unzip GBNPP_Glacial_Terminus_Positions.zip from the data release, then
    python tools/historic/then/glacier_bay_ice_fronts.py <folder with the .shp>
"""
import json
import sys
from pathlib import Path

import shapefile  # pyshp
from pyproj import Transformer

YEARS = (1794, 1879, 1880, 1890, 1899)  # the years of the mapped trips, and Vancouver's 1794 for scale


def main() -> None:
    folder = Path(sys.argv[1])
    utm8 = Transformer.from_crs("EPSG:32608", "EPSG:4326", always_xy=True)
    reader = shapefile.Reader(str(next(folder.glob("*.shp")).with_suffix("")))
    lines: dict[str, list] = {}
    notes: dict[str, list] = {}
    for sr in reader.iterShapeRecords():
        rec = sr.record.as_dict()
        year = int(rec["Year"])
        if year not in YEARS:
            continue
        for i, start in enumerate(sr.shape.parts):
            end = sr.shape.parts[i + 1] if i + 1 < len(sr.shape.parts) else len(sr.shape.points)
            pts = [utm8.transform(x, y) for x, y in sr.shape.points[start:end]]
            lines.setdefault(str(year), []).append([[round(lat, 5), round(lon, 5)] for lon, lat in pts])
        notes.setdefault(str(year), []).append(f"{rec['Prim_Sourc']}: {rec['Comments']}".strip(": "))
    out = {
        "source": "USGS data release https://doi.org/10.5066/P9WDA76U (Avdievitch, Bliss and Coe, 2023), public domain",
        "notes": notes,
        "lines": lines,
    }
    path = Path(__file__).with_name("glacier-bay-ice-fronts.json")
    path.write_text(json.dumps(out, ensure_ascii=False, separators=(",", ":")) + "\n", encoding="utf-8")
    print({y: len(v) for y, v in lines.items()}, path)


if __name__ == "__main__":
    main()
