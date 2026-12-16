"""Short Wikipedia summaries for places and trails that link an article (Session D06).

OpenStreetMap links a peak, town or trail to Wikipedia with its `wikipedia` tag ("en:Longs Peak") or to
Wikidata with `wikidata` ("Q1045880"). This module turns either into the English article's opening
summary, a few sentences long, for the trail files:

    wiki = Wikipedia()
    wiki.summaries([("en:Longs Peak", None), (None, "Q1045880")])
        -> [{"title": "Longs Peak", "summary": "Longs Peak is a mountain ..."}, ...]

Only what a build actually keeps is looked up: pois.py asks for the places near trails, trails.py for
the trails and longdistance.py for the routes. Answers are cached in work/wikipedia/cache.json and
looked up again after CACHE_DAYS, so a monthly build fetches only what's new or old. If Wikipedia can't
be reached, the cache is used as it is and the build carries on.

Wikipedia's text is CC BY-SA 4.0: the app shows each summary with the article's title, a link to it and
the licence, and says it's shortened. Requests go one at a time with an identifying User-Agent (and
`maxlag` to Wikipedia), as Wikimedia's API etiquette asks.

    python wikipedia.py "en:Longs Peak" Q1045880     # print summaries (a quick check)
"""
import datetime
import json
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

import trails as T

WIKIPEDIA_API = "https://en.wikipedia.org/w/api.php"
WIKIDATA_API = "https://www.wikidata.org/w/api.php"
USER_AGENT = "RidgelineGPS-build/1.0 (https://ridgelinegps.com)"
CACHE = T.WORK / "wikipedia" / "cache.json"
CACHE_DAYS = 90
PAUSE_S = 1.0             # between requests
TITLES_PER_REQUEST = 20   # TextExtracts' limit with exintro
IDS_PER_REQUEST = 50      # Wikidata's wbgetentities limit
MAX_SENTENCES = 3
MAX_CHARS = 600

# Words a sentence can't end on: "U.S.", "Mt.", "St.", initials.
_ABBREV = re.compile(r"(?:\b(?:U\.S|Mt|Mts|St|Ft|Jr|Sr|Dr|No|Nos|vs|ca|approx|e\.g|i\.e|Co|Inc|Gen|Col|Lt|Capt|Rev)|\b[A-Z])\.$")


def _title(wikipedia_tag: str | None) -> str | None:
    """The English article a `wikipedia` tag names ("en:Longs Peak" -> "Longs Peak"); None for other languages."""
    if not wikipedia_tag:
        return None
    lang, sep, title = wikipedia_tag.partition(":")
    if not sep:
        return None
    if lang.strip().lower() != "en":
        return None
    title = title.replace("_", " ").split("#")[0].strip()
    return title[:1].upper() + title[1:] if title else None


def _qid(wikidata_tag: str | None) -> str | None:
    q = (wikidata_tag or "").split(";")[0].strip().upper()
    return q if re.fullmatch(r"Q\d+", q) else None


def shorten(text: str, sentences: int = MAX_SENTENCES, chars: int = MAX_CHARS) -> str:
    """The first paragraph, cut at a sentence's end to at most `sentences` sentences and about `chars`."""
    para = next((p.strip() for p in (text or "").split("\n") if p.strip()), "")
    # TextExtracts leaves empty brackets where it dropped pronunciations: "Longs Peak ( ) is".
    para = re.sub(r"\(\s*[;,]?\s*\)", "", para)
    para = re.sub(r"\s+([,.;:])", r"\1", re.sub(r"\s{2,}", " ", para)).strip()
    out = []
    for m in re.finditer(r".+?[.!?](?=\s+[A-Z\"“(]|\s*$)", para):
        piece = m.group(0)
        if out and _ABBREV.search(out[-1]):
            out[-1] += piece
            continue
        out.append(piece)
    out = [s.strip() for s in out]
    if not out:
        return para[:chars].rsplit(" ", 1)[0] + "…" if len(para) > chars else para
    keep = []
    for s in out:
        if len(keep) >= sentences or (keep and len(" ".join(keep + [s])) > chars):
            break
        keep.append(s)
    summary = " ".join(keep)
    if len(summary) > chars * 1.5:  # one very long sentence
        summary = summary[:chars].rsplit(" ", 1)[0] + "…"
    return summary


class Wikipedia:
    """Summaries by `wikipedia`/`wikidata` tag, cached on disk."""

    def __init__(self, cache=CACHE, today: datetime.date | None = None, fetch=None):
        self.path = cache
        self.today = today or datetime.date.today()
        self._fetch = fetch or self._get
        self.online = True
        try:
            self.cache = json.loads(self.path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            self.cache = {}
        self.cache.setdefault("titles", {})   # title -> {"title": final title, "summary": text or "", "on": date}
        self.cache.setdefault("qids", {})     # Q-id -> {"title": English article or "", "on": date}
        self.requests = 0

    def summaries(self, refs: list[tuple[str | None, str | None]]) -> list[dict | None]:
        """For each (wikipedia tag, wikidata tag), {"title", "summary"} or None when there's no English article."""
        titles = [_title(w) for w, _ in refs]
        qids = [_qid(q) if t is None else None for t, (_, q) in zip(titles, refs)]
        self._resolve([q for q in qids if q])
        titles = [t or (self.cache["qids"].get(q) or {}).get("title") or None for t, q in zip(titles, qids)]
        self._extracts([t for t in titles if t])
        out = []
        for t in titles:
            hit = self.cache["titles"].get(t) if t else None
            out.append({"title": hit["title"], "summary": hit["summary"]} if hit and hit.get("summary") else None)
        self.save()
        return out

    def save(self):
        self.path.parent.mkdir(parents=True, exist_ok=True)
        part = self.path.with_suffix(".part")
        part.write_text(json.dumps(self.cache, ensure_ascii=False), encoding="utf-8")
        part.replace(self.path)

    def _fresh(self, entry: dict | None) -> bool:
        if not entry:
            return False
        try:
            return (self.today - datetime.date.fromisoformat(entry["on"])).days < CACHE_DAYS
        except (KeyError, ValueError):
            return False

    def _resolve(self, qids: list[str]):
        """Each Wikidata item's English article title (wbgetentities, sitelinks only)."""
        need = sorted({q for q in qids if not self._fresh(self.cache["qids"].get(q))})
        for i in range(0, len(need), IDS_PER_REQUEST):
            batch = need[i:i + IDS_PER_REQUEST]
            data = self._call(WIKIDATA_API, {"action": "wbgetentities", "ids": "|".join(batch), "props": "sitelinks",
                                             "sitefilter": "enwiki", "format": "json"})
            if data is None:
                return
            for q in batch:
                e = data.get("entities", {}).get(q, {})
                title = e.get("sitelinks", {}).get("enwiki", {}).get("title", "")
                self.cache["qids"][q] = {"title": title, "on": self.today.isoformat()}

    def _extracts(self, titles: list[str]):
        """Each article's opening summary (TextExtracts, plain text), following redirects."""
        need = sorted({t for t in titles if not self._fresh(self.cache["titles"].get(t))})
        for i in range(0, len(need), TITLES_PER_REQUEST):
            batch = need[i:i + TITLES_PER_REQUEST]
            data = self._call(WIKIPEDIA_API, {
                "action": "query", "format": "json", "formatversion": "2", "redirects": "1",
                "prop": "extracts|pageprops", "ppprop": "disambiguation",
                "exintro": "1", "explaintext": "1", "exlimit": str(TITLES_PER_REQUEST), "titles": "|".join(batch)})
            if data is None:
                return
            q = data.get("query", {})
            # Asked-for title -> the page's title, through normalisation and redirects.
            final = {t: t for t in batch}
            for step in ("normalized", "redirects"):
                hop = {r["from"]: r["to"] for r in q.get(step, [])}
                final = {t: hop.get(f, f) for t, f in final.items()}
            pages = {p["title"]: p for p in q.get("pages", [])}
            for t in batch:
                p = pages.get(final[t], {})
                usable = p and not p.get("missing") and "disambiguation" not in (p.get("pageprops") or {})
                text = shorten(p.get("extract", "")) if usable else ""
                self.cache["titles"][t] = {"title": final[t], "summary": text, "on": self.today.isoformat()}

    def _call(self, url: str, params: dict) -> dict | None:
        if not self.online:
            return None
        if url == WIKIPEDIA_API:
            # Wikidata's maxlag counts its query service's lag too, which turns away reads like ours.
            params = {**params, "maxlag": "5"}
        for attempt in range(4):
            try:
                if self.requests:
                    time.sleep(PAUSE_S)
                self.requests += 1
                data = self._fetch(url, params)
            except (OSError, ValueError) as e:
                if attempt == 3:
                    T.log(f"  Wikipedia unreachable ({e}); using the cache as it is")
                    self.online = False
                    return None
                time.sleep(10 * (attempt + 1))
                continue
            if data.get("error", {}).get("code") == "maxlag":
                time.sleep(10 * (attempt + 1))
                continue
            if "error" in data:
                T.log(f"  Wikipedia: {data['error'].get('info', data['error'])}")
                return None
            return data
        return None

    @staticmethod
    def _get(url: str, params: dict) -> dict:
        req = urllib.request.Request(url + "?" + urllib.parse.urlencode(params),
                                     headers={"User-Agent": USER_AGENT, "Accept": "application/json"})
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                return json.load(r)
        except urllib.error.HTTPError as e:
            if e.code in (429, 503):
                raise OSError(f"HTTP {e.code}") from e
            raise


# Words that don't say which place it is: "Mount", "Peak", "Camp", "Station".
_GENERIC = {
    "mount", "mt", "mountain", "mountains", "peak", "pk", "summit", "the", "of", "a", "an", "and", "at", "to", "on",
    "trail", "trails", "trailhead", "camp", "campground", "campsite", "site", "lake", "falls", "fall", "pass", "park",
    "station", "entrance", "state", "national", "natural", "area", "creek", "river", "spring", "springs", "point",
    "overlook", "viewpoint", "vista", "saint", "st", "de", "el", "la", "las", "los", "del", "north", "south", "east",
    "west", "upper", "lower", "historic", "district", "loop", "route", "section", "segment", "county", "city",
}


def _words(text: str) -> set[str]:
    text = re.sub(r"\(.*?\)", " ", text or "")  # "Ozark Trail (hiking trail)": the bracket is Wikipedia's, not the name's
    return {w for w in re.findall(r"[a-z0-9]+", text.lower().replace("'", "")) if w not in _GENERIC}


def matches(name: str, title: str) -> bool:
    """Whether an article is about the named place: they share a word that isn't generic. OSM sometimes links a
    campsite or entrance station to a nearby town's or park's article, which would read as wrong on its sheet."""
    def plain(text):  # "City Park, Denver" and "Ozark Trail (hiking trail)": Wikipedia's endings, not the name
        text = re.sub(r"\(.*?\)", " ", text or "").split(",")[0]
        return " ".join(re.findall(r"[a-z0-9]+", text.lower().replace("'", "").replace("mt ", "mount ")))
    return bool(plain(name)) and plain(name) == plain(title) or bool(_words(name) & _words(title))


def ref(tags: dict) -> tuple[str | None, str | None] | None:
    """The (wikipedia, wikidata) pair from OSM tags, or None when there's neither."""
    w, q = tags.get("wikipedia"), tags.get("wikidata")
    return (w, q) if (w or q) else None


if __name__ == "__main__":
    wiki = Wikipedia()
    args = sys.argv[1:] or ["en:Longs Peak"]
    for a, s in zip(args, wiki.summaries([(None, a) if _qid(a) else (a, None) for a in args])):
        print(f"{a}: {json.dumps(s, ensure_ascii=False)}")
