#!/usr/bin/env bash
# The monthly rebuild, run on a fresh Ubuntu 24.04 machine by .github/workflows/monthly-maps.yml
# (or by hand on any Linux box with ~300 GB of disk and 32 GB of RAM):
#
#   1. the Ridgeline Outdoors map for the US, with hiking routes (build.py)
#   2. every state's trail file, with wildlife from GBIF's latest snapshot (trails.py), peak elevation and
#      prominence from Wikidata (peaks_wikidata.py), springs, waterfalls, passes and summits OSM lacks from
#      USGS GNIS (gnis.py), shops and urgent care from Overture Maps Places (overture.py), Wikipedia
#      summaries for places and trails that link an article (wikipedia.py), and the long-distance routes
#      file (longdistance.py)
#   3. the route planner's routing data, mirrored from BRouter (routing.py)
#   4. publish them to R2, then delete superseded versions (keeping the previous one)
#
# R2 credentials come from the environment (R2_ACCOUNT_ID, R2_ACCESS_KEY_ID, R2_SECRET_ACCESS_KEY).
# Run from the repository root. SKIP_OUTDOORS=1 rebuilds only the trail files.
set -euo pipefail

cd "$(dirname "$0")/../.."
MAPBUILD=tools/mapbuild
VERSION=$(date -u +%Y-%m-%d)
MONTH=$(date -u +%Y-%m)
log() { echo "[$(date -u +%H:%M:%S)] $*"; }

log "Installing tools"
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get install -y -qq openjdk-21-jre-headless python3-venv curl > /dev/null
python3 -m venv /opt/mapbuild
/opt/mapbuild/bin/pip install -q -r "$MAPBUILD/requirements.txt"
PY=/opt/mapbuild/bin/python

log "Restoring build caches and the live trail manifest"
$PY "$MAPBUILD/publish.py" cache --pull
mkdir -p "$MAPBUILD/work/trails/out"
# States that fail this month keep last month's file in the manifest instead of vanishing.
curl -fsS https://maps.ridgelinegps.com/trails/manifest.json -o "$MAPBUILD/work/trails/out/manifest.json" || true

# The extract comes from the build cache and is brought up to date with Geofabrik's daily change files
# (about 300 MB a month); a whole new copy (12 GB) only when there's none or the update fails.
log "Updating the US OpenStreetMap extract"
$PY -u "$MAPBUILD/build.py" us --extract-only --update
# Saved straight away, so next month starts from here even if this run is cut off.
$PY "$MAPBUILD/publish.py" cache --push --only osm || log "Couldn't save the extract (next month updates the older copy)"

if [ "${SKIP_OUTDOORS:-}" != "1" ]; then
  log "Building the Outdoors map ($MONTH)"
  $PY -u "$MAPBUILD/build.py" us --memory 24g
fi

log "Building trail files ($VERSION)"
# Saves the build caches (USGS trails, PAD-US, elevation) every 30 minutes while the trail files build,
# so a run that's cut off still leaves the next one less to download.
( while sleep 1800; do $PY "$MAPBUILD/publish.py" cache --push 2>&1 | sed 's/^/  cache: /' || true; done ) &
saver=$!
trails_status=0
# Peak elevation and prominence from Wikidata (CC0). A failure only means this month's peaks go without the extras.
log "Fetching Wikidata peaks"
$PY -u "$MAPBUILD/peaks_wikidata.py" || log "Wikidata peaks failed; continuing without them"
# --transit: build one national stop index, including cross-border service (D07A).
# --gnis: USGS GNIS place names (Session D02); a state whose gazetteer can't be fetched goes without them.
# --overture: groceries, outfitters, gas, post offices and urgent care OSM lacks (Session D04); if Overture's
# bucket is down, last month's places are used, or none.
log "Refreshing selected All the Places chains (SP3)"
$PY -u "$MAPBUILD/alltheplaces.py" --refresh || log "All the Places unavailable; cached chains will be used"
$PY -u "$MAPBUILD/trails.py" --all --gnis --transit --overture --alltheplaces --wikipedia --version "$VERSION" || trails_status=$?
# Audit the files actually generated. Keep publishing working states even if a feed is down.
$PY -u "$MAPBUILD/transit_cities.py" "$MAPBUILD/work/trails/out/$VERSION" "$MAPBUILD/work/transit/cities.csv" \
  || log "Transit city coverage needs review (see transit-coverage artifact)"
# trails.py exits 1 if some states failed; the others are still in the manifest.
log "Building the long-distance routes ($VERSION)"
$PY -u "$MAPBUILD/longdistance.py" --overture --alltheplaces --wikipedia --version "$VERSION" || trails_status=$?
kill "$saver" 2>/dev/null || true
log "Saving the build caches"
$PY "$MAPBUILD/publish.py" cache --push || log "Couldn't save the build caches (the next run downloads them again)"
# Some states failing is normal (they keep last month's file); none built means something is broken:
# stop before publishing, so the run fails instead of re-publishing last month's files as a success.
built=$(ls "$MAPBUILD/work/trails/out/$VERSION/"*.ndjson.gz 2>/dev/null | grep -vc long-distance || true)
if [ "$built" = "0" ]; then
  log "No state trail files were built: see the errors above. Nothing published."
  exit 1
fi
log "Mirroring BRouter's routing data for the US"
$PY -u "$MAPBUILD/routing.py"

if [ "${SKIP_OUTDOORS:-}" != "1" ]; then
  log "Publishing the Outdoors map"
  $PY "$MAPBUILD/publish.py" us --version "$MONTH" --prune
fi
log "Publishing trail files"
$PY "$MAPBUILD/publish.py" trails --product trails --prune
log "Publishing routing data"
$PY "$MAPBUILD/publish.py" routing --product routing --prune

if [ "$trails_status" != "0" ]; then
  log "Done, but some states failed (they keep last month's files): see 'Failed:' above"
  exit 2
fi
log "Done"
