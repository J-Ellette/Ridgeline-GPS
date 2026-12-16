"""National Transit Database discovery and bounded GTFS downloads for D07A."""
import csv
import hashlib
import io
import ipaddress
import json
import socket
import time
import zipfile
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
from threading import Semaphore
from urllib.error import HTTPError
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener

DIRECTORY = "https://data.transportation.gov/api/v3/views/2u7n-ub22/export.csv?accessType=DOWNLOAD"
WORK = Path(__file__).resolve().parent / "work" / "transit"
MODES = set("MB CB RB TB HR LR CR SR MG YR AR".split())


def check_url(url):
    parts = urlsplit(url)
    if parts.scheme != "https" or not parts.hostname or parts.username or parts.port not in (443, None):
        raise ValueError("expected a public HTTPS feed")
    if any(not ipaddress.ip_address(addr[0]).is_global
           for *_, addr in socket.getaddrinfo(parts.hostname, 443, type=socket.SOCK_STREAM)):
        raise ValueError("non-public destination")


class PublicRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        # Some HTTPS agency sites (including RIPTA) emit an HTTP Location
        # for a file they also serve securely. Never send a plaintext request.
        if newurl.startswith("http://"):
            newurl = "https://" + newurl[len("http://"):]
        check_url(newurl)
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def fetch(url, target, limit):
    check_url(url)
    start = time.monotonic()
    request = Request(url, headers={"User-Agent": "RidgelineGPS-mapbuild"})
    with build_opener(PublicRedirect).open(request, timeout=25) as response, target.open("wb") as out:
        while block := response.read(256 * 1024):
            if out.tell() + len(block) > limit or time.monotonic() - start > 180:
                raise ValueError("download budget exceeded")
            out.write(block)


def discover(data, states):
    links = defaultdict(set)
    missing = set()
    for row in csv.DictReader(io.StringIO(data.decode("utf-8-sig"))):
        if row["State"] not in states or row["Mode"] not in MODES:
            continue
        agency = (row["State"], row["NTD ID"], row["Agency Name"])
        url = row["Weblink"].strip()
        if url.startswith("https://"):
            links[url].add(agency)
        else:
            missing.add(agency)
    if not links:
        raise ValueError("No eligible NTD links")
    return links, missing


def directory(states):
    WORK.mkdir(parents=True, exist_ok=True)
    path = WORK / "directory.csv"
    if not path.exists() or time.time() - path.stat().st_mtime > 86400:
        tmp = path.with_suffix(".part")
        try:
            fetch(DIRECTORY, tmp, 10 << 20)
            discover(tmp.read_bytes(), states)
            tmp.replace(path)
        except (OSError, ValueError, KeyError, csv.Error):
            if not path.exists() or time.time() - path.stat().st_mtime > 45 * 86400:
                raise
            print("Using cached NTD directory")
    return discover(path.read_bytes(), states)


def key(url):
    return hashlib.sha256(url.encode()).hexdigest()


def download(url, gate):
    path = WORK / (key(url) + ".zip")
    if path.exists() and time.time() - path.stat().st_mtime < 86400:
        return path
    tmp = path.with_suffix(".part")
    with gate:
        try:
            for attempt in range(2):
                try:
                    fetch(url, tmp, 256 << 20)
                    break
                except OSError as error:
                    if attempt or isinstance(error, HTTPError) and error.code < 500:
                        raise
                    time.sleep(2)
            with zipfile.ZipFile(tmp) as archive:
                if sum(i.file_size for i in archive.infolist()) > 3 << 30:
                    raise ValueError("archive too large")
            tmp.replace(path)
            return path
        finally:
            tmp.unlink(missing_ok=True)


def downloads(links):
    # Round-robin hosts so workers don't all queue on one shared provider.
    hosts = defaultdict(list)
    for url in sorted(links):
        hosts[urlsplit(url).hostname].append(url)
    gates = {host: Semaphore(2) for host in hosts}
    with ThreadPoolExecutor(max_workers=12) as pool:
        jobs = {}
        while hosts:
            for host in list(hosts):
                url = hosts[host].pop()
                jobs[pool.submit(download, url, gates[host])] = url
                if not hosts[host]:
                    del hosts[host]
        for job in as_completed(jobs):
            try:
                yield jobs[job], job.result(), None
            except Exception as exc:
                yield jobs[job], None, str(exc) if isinstance(exc, HTTPError) else type(exc).__name__


if __name__ == "__main__":
    from trails import STATES
    links, missing = directory(STATES)
    print(len(links), "feeds")
    failed = {}
    for n, (url, path, error) in enumerate(downloads(links), 1):
        if error:
            failed[key(url)] = error
            print(key(url), error)
        if n % 50 == 0 or n == len(links):
            print(n, "processed,", len(failed), "failed")
    (WORK / "failures.json").write_text(json.dumps(failed))
