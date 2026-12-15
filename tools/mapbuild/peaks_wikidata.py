"""Elevation and prominence for named peaks, from Wikidata (CC0), for pois.py to join to OSM peaks by
their `wikidata` tag.

    python peaks_wikidata.py        # writes work/trails/wikidata-peaks.json

The file is { "Q1234": {"ele": metres, "prominence": metres or null}, ... } for mountains in the United
States and Canada. Prominence is patchy below about 1,000 m; peaks without it just show no prominence.
"""
import json
import time
import urllib.parse
import urllib.request

import trails as T

ENDPOINT = "https://query.wikidata.org/sparql"
USER_AGENT = "RidgelineGPS-build/1.0 (https://ridgelinegps.com)"
QUERY = """
SELECT ?item (MAX(?e) AS ?ele) (MAX(?p) AS ?prom) WHERE {
  VALUES ?country { wd:Q30 wd:Q16 }
  ?item wdt:P31 wd:Q8502 ; wdt:P17 ?country ; wdt:P2044 ?e .
  OPTIONAL { ?item wdt:P2660 ?p }
} GROUP BY ?item
"""


def fetch(query: str = QUERY) -> dict[str, dict]:
    url = ENDPOINT + "?format=json&query=" + urllib.parse.quote(query)
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": "application/sparql-results+json"})
    for attempt in range(3):
        try:
            with urllib.request.urlopen(req, timeout=170) as r:
                rows = json.load(r)["results"]["bindings"]
            break
        except OSError as e:
            if attempt == 2:
                raise
            T.log(f"  Wikidata: {e}; retrying")
            time.sleep(20)
    return parse(rows)


def parse(rows: list[dict]) -> dict[str, dict]:
    out = {}
    for row in rows:
        qid = row["item"]["value"].rsplit("/", 1)[-1]
        try:
            ele = float(row["ele"]["value"])
        except (KeyError, ValueError):
            continue
        prom = row.get("prom", {}).get("value")
        out[qid] = {"ele": ele, "prominence": float(prom) if prom else None}
    return out


if __name__ == "__main__":
    peaks = fetch()
    path = T.WORK / "wikidata-peaks.json"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(peaks), encoding="utf-8")
    T.log(f"{len(peaks)} peaks ({sum(1 for p in peaks.values() if p['prominence'] is not None)} with prominence) -> {path}")
