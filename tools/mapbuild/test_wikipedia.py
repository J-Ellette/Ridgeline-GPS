"""Tests for wikipedia.py (Session D06): titles from tags, shortening, the cache and the lookups, with a fake
Wikipedia and Wikidata (no network).

    python -m unittest test_wikipedia
"""
import datetime
import tempfile
import unittest
from pathlib import Path

import wikipedia as W

W.PAUSE_S = 0


class FakeApis:
    """Answers like the Wikipedia (TextExtracts) and Wikidata (wbgetentities) APIs, counting requests."""

    def __init__(self):
        self.calls = []
        self.down = False
        self.pages = {
            "Longs Peak": "Longs Peak ( ) is a mountain in the Front Range. It is 14,259 ft high. It was named for "
                          "Stephen Long. Its east face is the Diamond.\nSecond paragraph.",
            "Arizona Trail": "The Arizona Trail runs across the U.S. state of Arizona. It is 800 miles long.",
            "Baker": "Baker may refer to:",
        }
        self.redirects = {"Longs peak": "Longs Peak"}
        self.sitelinks = {"Q4791456": "Arizona Trail", "Q1": None}

    def __call__(self, url, params):
        self.calls.append((url, dict(params)))
        if self.down:
            raise OSError("no network")
        if url == W.WIKIDATA_API:
            ids = params["ids"].split("|")
            return {"entities": {q: {"sitelinks": {"enwiki": {"title": self.sitelinks[q]}} if self.sitelinks.get(q) else {}}
                                 for q in ids}}
        titles = params["titles"].split("|")
        redirects = [{"from": t, "to": self.redirects[t]} for t in titles if t in self.redirects]
        pages = []
        for t in titles:
            t = self.redirects.get(t, t)
            if t in self.pages:
                page = {"title": t, "extract": self.pages[t]}
                if t == "Baker":
                    page["pageprops"] = {"disambiguation": ""}
                pages.append(page)
            else:
                pages.append({"title": t, "missing": True})
        return {"query": {"redirects": redirects, "pages": pages}}


class TitleTest(unittest.TestCase):
    def test_english_tags_name_the_article(self):
        self.assertEqual(W._title("en:Longs_Peak"), "Longs Peak")
        self.assertEqual(W._title("en:longs peak#History"), "Longs peak")
        self.assertIsNone(W._title("fr:Mont Elbert"))
        self.assertIsNone(W._title("Longs Peak"))
        self.assertIsNone(W._title(None))

    def test_wikidata_ids(self):
        self.assertEqual(W._qid("Q4791456"), "Q4791456")
        self.assertEqual(W._qid("q12;Q13"), "Q12")
        self.assertIsNone(W._qid("Arizona Trail"))


class ShortenTest(unittest.TestCase):
    def test_first_paragraph_three_sentences(self):
        text = "One is here. Two is here. Three is here. Four is here.\nAnother paragraph."
        self.assertEqual(W.shorten(text), "One is here. Two is here. Three is here.")

    def test_abbreviations_dont_end_a_sentence(self):
        text = "It crosses the U.S. state of Arizona. It starts near Mt. Wrightson. It is long. It is dry."
        self.assertEqual(W.shorten(text), "It crosses the U.S. state of Arizona. It starts near Mt. Wrightson. It is long.")

    def test_empty_brackets_from_dropped_pronunciations_go(self):
        self.assertEqual(W.shorten("Longs Peak ( ) is a mountain. ( ; ) Yes."), "Longs Peak is a mountain. Yes.")

    def test_kept_under_the_length_limit(self):
        long_sentence = "Word " * 30 + "end."
        text = "Short one. " + long_sentence + " Another."
        self.assertEqual(W.shorten(text, chars=100), "Short one.")

    def test_one_huge_sentence_is_cut_with_an_ellipsis(self):
        out = W.shorten("Word " * 300 + "end.", chars=100)
        self.assertTrue(out.endswith("…"))
        self.assertLess(len(out), 110)


class WikipediaTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.cache = Path(self.dir.name) / "cache.json"
        self.fake = FakeApis()
        self.today = datetime.date(2026, 12, 16)

    def tearDown(self):
        self.dir.cleanup()

    def wiki(self, today=None):
        return W.Wikipedia(cache=self.cache, today=today or self.today, fetch=self.fake)

    def test_titles_wikidata_redirects_and_misses(self):
        out = self.wiki().summaries([
            ("en:Longs peak", None),          # a redirect
            (None, "Q4791456"),               # Wikidata only
            ("fr:Mont Elbert", "Q4791456"),   # not English: Wikidata's English article instead
            ("en:Baker", None),               # a disambiguation page
            ("en:Nowhere Peak", None),        # no such article
            (None, "Q1"),                     # no English article
        ])
        self.assertEqual(out[0], {"title": "Longs Peak", "summary": "Longs Peak is a mountain in the Front Range. "
                                                                   "It is 14,259 ft high. It was named for Stephen Long."})
        self.assertEqual(out[1]["title"], "Arizona Trail")
        self.assertEqual(out[2]["title"], "Arizona Trail")
        self.assertEqual(out[3:], [None, None, None])

    def test_cached_answers_need_no_requests_until_they_age(self):
        refs = [("en:Longs Peak", None), (None, "Q4791456")]
        self.wiki().summaries(refs)
        asked = len(self.fake.calls)
        self.assertEqual(asked, 2)  # one Wikidata, one Wikipedia request
        self.assertEqual(self.wiki().summaries(refs)[0]["title"], "Longs Peak")
        self.assertEqual(len(self.fake.calls), asked)
        self.wiki(today=self.today + datetime.timedelta(days=W.CACHE_DAYS)).summaries(refs)
        self.assertEqual(len(self.fake.calls), asked + 2)

    def test_batches_of_twenty_titles(self):
        refs = [(f"en:Peak {i}", None) for i in range(45)]
        self.wiki().summaries(refs)
        self.assertEqual(len(self.fake.calls), 3)
        self.assertTrue(all(len(p["titles"].split("|")) <= 20 for _, p in self.fake.calls))

    def test_maxlag_goes_to_wikipedia_only(self):
        self.wiki().summaries([("en:Longs Peak", None), (None, "Q4791456")])
        params = {url: p for url, p in self.fake.calls}
        self.assertEqual(params[W.WIKIPEDIA_API]["maxlag"], "5")
        self.assertNotIn("maxlag", params[W.WIKIDATA_API])

    def test_offline_uses_the_cache_and_carries_on(self):
        self.wiki().summaries([("en:Longs Peak", None)])
        self.fake.down = True
        sleep, W.time.sleep = W.time.sleep, lambda s: None
        try:
            out = self.wiki().summaries([("en:Longs Peak", None), ("en:Arizona Trail", None)])
        finally:
            W.time.sleep = sleep
        self.assertEqual(out[0]["title"], "Longs Peak")
        self.assertIsNone(out[1])

    def test_ref_from_tags(self):
        self.assertEqual(W.ref({"wikipedia": "en:Longs Peak", "wikidata": "Q1"}), ("en:Longs Peak", "Q1"))
        self.assertIsNone(W.ref({"name": "Longs Peak"}))


class MatchTest(unittest.TestCase):
    def test_the_article_must_be_about_the_named_place(self):
        self.assertTrue(W.matches("Longs Peak", "Longs Peak"))
        self.assertTrue(W.matches("Mt. Elbert", "Mount Elbert"))
        self.assertTrue(W.matches("Summit Peak", "Summit Peak"))            # only generic words, but the same name
        self.assertTrue(W.matches("City Park", "City Park, Denver"))       # Wikipedia's ", Denver"
        self.assertTrue(W.matches("Ozark Trail", "Ozark Trail (hiking trail)"))
        self.assertTrue(W.matches("Old Spanish Trail - Northern Route", "Old Spanish Trail (trade route)"))
        # OSM links that would read as wrong on the sheet: a nearby park's, town's or agency's article.
        self.assertFalse(W.matches("Will Call Trail", "Denver Mountain Parks"))
        self.assertFalse(W.matches("Entrance Station", "Soapstone Prairie Natural Area"))
        self.assertFalse(W.matches("Cottonwood Lake Campground", "United States Forest Service"))
        self.assertFalse(W.matches("", "Longs Peak"))


class RouteRefTest(unittest.TestCase):
    def test_override_then_the_most_linked_article(self):
        import longdistance as L
        self.assertEqual(L.wiki_ref({"id": "pct"}, []), ("en:Pacific Crest Trail", None))
        picked = [{"tags": {"wikipedia": "en:Florida Trail", "wikidata": "Q5461683"}}] * 3 + [{"tags": {}}] * 5
        self.assertEqual(L.wiki_ref({"id": "florida"}, picked), ("en:Florida Trail", "Q5461683"))
        self.assertIsNone(L.wiki_ref({"id": "sky-islands"}, [{"tags": {}}]))


class PoiSummaryTest(unittest.TestCase):
    def test_places_worth_reading_about_get_a_summary(self):
        import pois as P

        class Wiki:
            def summaries(self, refs):
                return [{"title": "Longs Peak", "summary": "A mountain."} if r[0] == "en:Longs Peak" else None for r in refs]

        p = P.Pois.__new__(P.Pois)
        p.wiki = Wiki()
        peak = {"category": "PEAK", "name": "Longs Peak", "details": {"wikipedia": "en:Longs Peak"}}
        shop = {"category": "GROCERY", "name": "Safeway", "details": {}}
        plain = {"category": "PEAK", "name": "Mount Meeker", "details": {}}
        camp = {"category": "BACKCOUNTRY_CAMPSITE", "name": "Boulder Field", "details": {}}  # links another place
        p.with_wikipedia([peak, shop, plain, camp],
                         [{"wikipedia": "en:Longs Peak"}, {"wikipedia": "en:Safeway"}, {}, {"wikipedia": "en:Longs Peak"}])
        self.assertEqual(peak["details"], {"wikipedia": "en:Longs Peak", "wikipedia_summary": "A mountain."})
        self.assertEqual(shop["details"], {})
        self.assertEqual(plain["details"], {})
        self.assertEqual(camp["details"], {})


if __name__ == "__main__":
    unittest.main()
