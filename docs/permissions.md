# Ridgeline GPS: Outdoors — permissions, licences and approvals

Everything that needs someone's permission, a licence, an approval or a sign-off before it can be used or released. Sources that are free to use with credit are listed at the end, with what we owe them. Last updated Dec 13, 2026.

**Status:** ⛔ blocks release · 🔒 built but held back until permission · ⏳ needed before a planned feature · ✅ done, recheck before release

## Before the first release

| What | From whom | Why it's needed | Status | Notes |
| --- | --- | --- | --- | --- |
| Medical sign-off of the 13 first aid guides | A qualified medical professional: an EMT, a wilderness first responder instructor or a physician | Safety and liability: the guides are written for the app from widely taught lay first aid | ⛔ | Session 27. The owner approved the text Dec 9. Record who reviewed it and when in Session 23B, then remove the "Draft: not medically reviewed" banner. |
| Terms of service | A lawyer | `docs/terms-of-service.md` is a draft; the points to settle are listed at its end | ⛔ | The site publishes `terms.html` only once the draft notice is removed. |
| Strava API app review | Strava | Until it's approved, only a few athletes can connect to the app | ⛔ for Strava | Session 27. Strava's terms were checked Dec 4, 2026; follow their brand guidelines ("Compatible with Strava", logo use). |
| Google Play: background and foreground location | Google Play review | Recording uses a location foreground service; Play asks for a declaration and a short demo video | ⛔ | Session 27. |
| Google Play: Health Connect and health apps | Google Play review | Health Connect permissions (hikes, routes, heart rate) and the watch's heart rate need the Health apps declaration | ⛔ | Session 27; `docs/play-data-safety.md` has the answers. |
| Google Play: Wear OS app | Google Play review | The watch app goes through Google's Wear OS quality review (round screenshots, the watch's own listing details) | ⛔ for the watch | Add Wear OS as a form factor on the same listing. |
| Google Play: content rating and data safety | Google Play | The board and messages let members interact; health, location and account data are collected | ⛔ | Answers in `docs/play-data-safety.md`. |
| Google Play: payments profile and Play Billing | Google | Selling Pro (Session 27) | ⛔ for Pro | Needs a merchant account and tax details. |
| Health Connect data types | — | The permissions table in Session 19A was checked Dec 4, 2026 | ✅ | Recheck against Google's current list before release. |
| avalanche.org terms | avalanche.org | Avalanche danger by zone, shown only while each forecast is current | ✅ | Checked in Session 21B (`TermsCheck`); recheck before release. |
| "Ridgeline GPS" name | — | A trademark search before spending on the brand | Suggested | Not required by the stores. |

## Built but held back

| What | From whom | Why | Status | Notes |
| --- | --- | --- | --- | --- |
| Trail mile markers on the PCT, AT and CDT | **PCT:** the Pacific Crest Trail Association (mile marker data, rebuilt each January; [download](https://pcta.app.box.com/s/wsv09z18lw4kwptjrxd79kj07xm6ufsr)). **Licence CC BY 4.0** (found by the owner, Dec 12): free use, sharing and adaptation, commercial included, with credit to the Pacific Crest Trail Association; also cleared for OpenStreetMap. Credit line: "PCT mile markers © Pacific Crest Trail Association, CC BY 4.0". **AT:** the National Park Service's "APPA Mile Points From Springer Mountain" (a point every half mile, [IRMA 2307722](https://irma.nps.gov/DataStore/Reference/Profile/2307722), [layer](https://nps.maps.arcgis.com/home/item.html?id=5308c5e569664837a8790b99ef516119)), found by the owner Dec 12. **Used:** published by the NPS with no licence terms, only a disclaimer (reference only, no warranty, not for navigation, miles from GIS not guidebooks); a US Government work is free to use commercially. Credit shown anyway: "AT mile points: National Park Service (reference only)". The ATC's own AT Data Book (© 2023) isn't used. **CDT:** the CDT Coalition (map sets with mile markers). Checked Dec 12: the CDTC's centerline KMZ (from its store, a free download with no licence text), and its interactive map's "Half-Mile Markers" (6,158 points) and centerline layers (public, owned by the CDTC's GIS account, licence fields empty). All are the CDTC's own work, not a government work, so none of them is used. **Used instead (Dec 12):** the USDA Forest Service Region 2's "Continental Divide National Scenic Trail (official)" ([item](https://www.arcgis.com/home/item.html?id=a3c39d7218a74c5a84a18d219d1da7e2)), found by the owner: the surveyed official route as one line, Crazy Cook to Canada, 3,025.1 mi, published publicly by the Forest Service with no licence terms, only a no-warranty disclaimer. Its credits name USFS Region 2, the NPS Intermountain Region, the CDTC and Bear Creek Survey (the surveyor). Credit shown: "CDT mile points: USDA Forest Service, from the official CDNST centerline". The Forest Service's national trail file (TrailNFS) was checked too: it covers only 66% of the CDT, in 860 pieces with no trail miles, so it can't number the miles. | Our own line is up to ~30 mi off the guidebook miles, so the app needs official landmark miles to match | 🔒 | Session 17C. **PCT: cleared** (CC BY 4.0, credit needed in the app's attributions and wherever the miles show on the website). **AT: cleared** (NPS, Dec 12). **CDT: cleared** (the Forest Service's official centerline, Dec 12). **JMT: cleared** (Dec 12): the Inyo National Forest's "John Muir Trail Itinerary locations" ([PDF](https://www.fs.usda.gov/sites/nfs/files/legacy-media/inyo/JMT%20camp%20locations.pdf), 2017), a Forest Service work, gives JMT miles from Happy Isles at the passes; the passes' positions are OpenStreetMap's. Credit: "JMT miles: USDA Forest Service, Inyo National Forest (approximate)". For any other route (the Long Trail), **no permission is needed** if the owner takes landmark miles (facts) from a guidebook they own; add them to `LANDMARK_MILES` in `tools/mapbuild/longdistance.py` and republish the routes file, with no app update. |

## Before planned features

| What | From whom | Why | When |
| --- | --- | --- | --- |
| National Park Service National Historic Trails maps | NPS | Lines for the big overland trails (Oregon, California, Mormon Pioneer, Santa Fe) | Version 2 historic sessions (H08, H14) and Session 30 |
| Each historical source | — | Public domain checked per edition and digitized copy (in the US, published before 1931); later editions and introductions can have their own copyright | Every H session. **H01 (Dec 13):** four more Muir books from Project Gutenberg, all first published in the US before 1931: *The Mountains of California* (1894), *Our National Parks* (1901), *The Yosemite* (1912), *Steep Trails* (1918). Only Muir's own text is quoted, not the editor's notes. **H02 (Dec 14):** seven more books from Project Gutenberg, all first published in the US before 1931: Thoreau's *A Week on the Concord and Merrimack Rivers* (1849), *Walden* (1854) and *Cape Cod* (1865; Gutenberg's text is the 1908 edition, and only Thoreau's text is quoted, not Clifton Johnson's captions); Burroughs's *Wake-Robin* (1871) and *Riverby* (1894); Drake's *The Heart of the White Mountains* (1882); Torrey's *The Foot-path Way* (1892) and *Spring Notes from Tennessee* (1896). |
| Periodicals (Sierra Club Bulletin, Appalachia, Mazama) | — | Each issue checked on its own: a pre-1931 issue can carry a renewed copyright on one article | Session H15 |
| Pilgrimage route associations' lists (albergues, stamp places) | Each association | Their terms decide whether their lists can be used to check OSM data | Session 30 |
| iNaturalist app registration and API guidelines | iNaturalist | Posting members' sightings to their own iNaturalist accounts; registering an OAuth app may need an established iNaturalist account. Photo species suggestions (computer vision) are for approved partners only | Only if posting to iNaturalist is ever built (was Session 24D; moved to after v1 Dec 13) |
| FCC National Broadband Map, mobile coverage data | FCC | Redistributing carriers' claimed coverage as our own overlay (US government data; confirm the terms allow redistribution and say how to credit it). The M maps (SNODAS, MTBS, NIFC, Black Marble) are public domain, credited on the map | Later: the cell signal map, before building it |
| GPS tracks of routes that exist only in their creators' files: Big Bend 100, Blue Mountains Trail, Lowest to Highest, Metolius-Windigo, Mogollon Rim Trail, PCT-ODT Connector, Sierra High Route (and the unmapped parts of the Hayduke, Oregon Desert, Idaho Centennial and Condor trails) | Each route's creator or its association | To carry the route's line in our long-distance routes file and show it in the app; OSM doesn't have them as routes. Ask what credit they want and whether a link to their guide is welcome | Session L1, before adding each one |
| Garmin Connect Developer Program | Garmin | Sending planned routes to Garmin watches and handhelds | After v1; apply early, approval can take months |
| COROS, Suunto, Polar partner APIs | Each company | Sending routes to their watches; anything Health Connect doesn't carry | After v1 |
| Komoot partner API | Komoot | Two-way route sync (v1 uses file import) | After v1 |
| Geocaching API | Geocaching HQ | Geocaches on the map | After v1 |
| Garmin inReach | Garmin | Satellite messenger interoperability | After v1 |
| what3words | what3words | A commercial licence | After v1 |
| Purple Lizard Maps, satellite imagery outside the US, tile providers | Each provider | Paid licences | After v1 (Pro) |
| National topo maps abroad: OS (UK), Harvey, IGN (France), Kompass, Anavasi, VicMap and others | Each mapping agency or publisher | A licence per country | Session 31 country packs |
| INEGI (Mexico) | INEGI | Free with credit; verify the current terms | Mexico release |
| OpenWeather or Windy | Each company | Paid forecasts outside the US | Session 29C |
| Avalanche Canada and other countries' services | Each service | Their terms | With each country pack |
| Official trail names from federal documents | — | Public domain, but each line must be checked against the official length first | Applied from `tools/mapbuild/official_names.csv` |

## Free with credit: what we owe

No permission is needed for these; the app must keep their credit and follow their rules.

- **OpenStreetMap (ODbL):** "© OpenStreetMap contributors" on every map and page that uses it, on Horizons photos (peak names, Session 24B) and on the watch's map under the Outdoors picture (Session 24F); our trail, POI and routing files are derived databases and stay published under the ODbL at public URLs. Don't use openstreetmap.org's tile servers (their policy forbids offline bulk use). When adding names to OSM, never copy from copyrighted maps.
- **iNaturalist via GBIF:** only CC0 and CC BY observations are used, because the app is sold (CC BY-NC is left out); names, counts and seasons are facts. Photos only if CC0 or CC BY, with credit.
- **US federal data (public domain):** USGS (topo, historic topo, 3DEP, National Digital Trails, stream gauges), USDA NAIP, PAD-US, USFS (FSTopo and MVUM when they come), NPS, NWS, NOAA (MRMS radar, NOHRSC snow; the SNODAS daily archives from NSIDC, keyless, for Session M1's snow grid), NASA (GIBS imagery, FIRMS hotspots), NIFC (current perimeters, and the all-years WFIGS perimeters for Session M2's newest burns), MTBS (USGS and USFS burned areas since 1984, Session M2), NASA Black Marble (VNP46A4 yearly night lights from LAADS, Session M3: downloads need a free NASA Earthdata login, whose token is kept only as the `EARTHDATA_TOKEN` GitHub secret), NRCS SNOTEL, EPA (UV, AirNow layers: show "preliminary and not fully verified"). Credit each source as the app does; NWS asks for an identifying User-Agent.
- **NPS API:** a free key with a daily limit, used through our own Worker so the key isn't in the app.
- **Open-source software:** MapLibre, BRouter, Planetiler and the rest, under their own licences, listed in the app's credits. BRouter's routing data is mirrored to our own storage.
- **Fonts and icons:** OFL fonts and CC0 icons, shipped in the app.
- **Wikipedia:** used only for facts (official trail lengths).
- **Historic journey stops (H sessions):** named places (peaks, lakes, passes, groves) were looked up on OpenStreetMap's Nominatim to place stops; positions are facts, credited under OpenStreetMap above. Nominatim's usage policy allows light, one-at-a-time lookups with a named client; results are cached, and the app never calls it.
- **Wanderer** (cancelled): AGPL; it would only ever have been reached through its API.
