"""Opens every link in the state park list (Session SP1) and lists the ones a person should look at.

    python tools/stateparks/check_links.py

Run it once a year: states change booking systems. It flags a link that fails, one that redirects to another site,
and a row not yet confirmed on the state's own site. Some state sites refuse scripts (HTTP 403); those are listed as
"refused" for a person to open in a browser. It changes nothing: fix the list by hand, open each new link on the
state's own site, and set that row's checked date.
"""
import sys
import urllib.error
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

LIST = Path(__file__).resolve().parents[2] / "core/model/src/main/resources/state_parks.tsv"
AGENT = "RidgelineGPS-link-check/1.0"


def rows():
    lines = [l for l in LIST.read_text(encoding="utf-8").splitlines() if l and not l.startswith("#")]
    head = lines[0].split("\t")
    return [dict(zip(head, l.split("\t"))) for l in lines[1:]]


def site(url):
    """The site a link belongs to, ignoring subdomains: book.wvstateparks.com and wvstateparks.com are one."""
    return ".".join(urllib.parse.urlparse(url).netloc.lower().split(":")[0].split(".")[-2:])


def check(url):
    """None if fine, else a short reason."""
    try:
        request = urllib.request.Request(url, headers={"User-Agent": AGENT, "Accept": "text/html"})
        with urllib.request.urlopen(request, timeout=30) as response:
            final = response.geturl()
            if site(final) != site(url):
                return f"redirects to another site: {final}"
            return None
    except urllib.error.HTTPError as e:
        return "refused (open it in a browser)" if e.code in (401, 403, 405, 429) else f"HTTP {e.code}"
    except Exception as e:  # noqa: BLE001 - any failure is worth a look
        return f"failed: {type(e).__name__}"


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    table = rows()
    jobs = [(r["code"], kind, r[kind]) for r in table for kind in ("site", "booking", "fees") if r[kind]]
    with ThreadPoolExecutor(8) as pool:
        results = list(pool.map(lambda job: (job, check(job[2])), jobs))
    problems = [(code, kind, url, why) for (code, kind, url), why in results if why]
    unchecked = [r["code"] for r in table if not r["checked"]]
    for code, kind, url, why in problems:
        print(f"{code} {kind}: {url} - {why}")
    if unchecked:
        print("Not yet confirmed on the state's own site: " + ", ".join(unchecked))
    print(f"{len(jobs)} links in {len(table)} states; {len(problems)} to look at")


if __name__ == "__main__":
    main()
