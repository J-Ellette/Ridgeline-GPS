"""X8F. Build the offline NWR directory or the daily FEMA county snapshot."""
import argparse
import datetime as dt
import io
import json
import re
import struct
import urllib.parse
import urllib.request
import zipfile
from pathlib import Path

ASSETS = Path(__file__).resolve().parents[2] / "feature/map/src/main/assets/guardian"
RADIO = "https://www.weather.gov/source/nwr/JS/ccl-data.js"
COUNTIES = "https://www2.census.gov/geo/tiger/GENZ2024/shp/cb_2024_us_county_500k.zip"
FEMA = "https://www.fema.gov/api/open/v2/DisasterDeclarationsSummaries"
KEY = "guardian/v1/declarations.json"


def get(url):
    with urllib.request.urlopen(url, timeout=90) as response:
        return response.read()


def radio():
    import shapefile
    source = get(RADIO).decode()
    stations, _ = json.JSONDecoder().raw_decode(source[source.index("["):])
    lines = set()
    for station in stations:
        if station["status"] != "NORMAL":
            continue
        if not re.fullmatch(r"162\.(400|425|450|475|500|525|550)", station["freq"]):
            continue
        for county in station["counties"]:
            same = county["same"]
            if not re.fullmatch(r"\d{6}", same):
                continue
            fields = [same, station["callsign"], station["freq"], station["lat"], station["lon"],
                      station["sitename"], county["remarks"] or "-"]
            lines.add("\t".join(" ".join(str(v).split()) for v in fields))
    if len(lines) < 3000:
        raise ValueError("Incomplete radio directory")
    # County envelopes precede variable-length ring data so Android can skip nonmatches.
    archive = zipfile.ZipFile(io.BytesIO(get(COUNTIES)))
    def member(ext):
        return io.BytesIO(archive.read(next(n for n in archive.namelist() if n.endswith(ext))))
    reader = shapefile.Reader(shp=member(".shp"), dbf=member(".dbf"), shx=member(".shx"))
    out = io.BytesIO()
    out.write(struct.pack(">i", len(reader)))
    for row in reader.iterShapeRecords():
        shape = row.shape
        name = (row.record.GEOID + " " + row.record.NAMELSAD).encode("utf8")
        data = io.BytesIO()
        offsets = list(shape.parts) + [len(shape.points)]
        for a, b in zip(offsets, offsets[1:]):
            data.write(struct.pack(">i", b-a))
            for x,y in shape.points[a:b]:
                data.write(struct.pack(">ii", round(x*100000), round(y*100000)))
        out.write(struct.pack(">ddddHi", *shape.bbox, len(name), data.tell()))
        out.write(name)
        out.write(data.getvalue())
    if len(reader) < 3000:
        raise ValueError("Incomplete counties")
    ASSETS.mkdir(parents=True,exist_ok=True)
    (ASSETS/"counties.bin").write_bytes(out.getvalue())
    (ASSETS/"radio.tsv").write_text(str(dt.date.today())+"\n"+"\n".join(sorted(lines))+"\n",encoding="utf8")
    print(len(reader), "counties,", len(lines), "station links,", out.tell(), "bytes")


def declarations(today, fetch=get):
    since = today - dt.timedelta(days=180)
    rows = {}
    for offset in range(0,10000,1000):
        query = urllib.parse.urlencode({"$filter": f"incidentEndDate eq null and declarationDate ge '{since}T00:00:00.000Z'",
            "$orderby":"id asc","$top":1000,"$skip":offset})
        page = json.loads(fetch(FEMA+"?"+query))["DisasterDeclarationsSummaries"]
        if not isinstance(page,list):
            raise ValueError("Malformed OpenFEMA response")
        for r in page:
            code = r["fipsStateCode"]+r["fipsCountyCode"]
            if (not re.fullmatch(r"\d{5}",code) or code.endswith("000") or r["tribalRequest"]
                    or r["disasterCloseoutDate"] or r["incidentEndDate"]):
                continue
            rows.setdefault(code, {})[r["femaDeclarationString"]] = [r["declarationDate"][:10],r["declarationTitle"]]
        if len(page)<1000:
            return {"date":str(today),"counties":rows}
    raise ValueError("Incomplete OpenFEMA pagination")


if __name__ == "__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("--radio",action="store_true")
    parser.add_argument("--publish",action="store_true")
    options=parser.parse_args()
    if options.radio:
        radio()
    else:
        snapshot=declarations(dt.datetime.now(dt.timezone.utc).date())
        data=json.dumps(snapshot,sort_keys=True).encode()
        print(snapshot["date"],len(snapshot["counties"]),"counties")
        if options.publish:
            import publish as P
            settings=P.settings()
            P.client(settings).put_object(Bucket=settings["R2_BUCKET"],Key=KEY,Body=data,
                ContentType="application/json",CacheControl="public, max-age=3600")
        else:
            (ASSETS/"declarations.json").write_bytes(data)
