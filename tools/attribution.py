"""Third-party register, offline notices and release dependency checks (TS01)."""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REGISTER = ROOT / "third_party/register.json"
ASSET = ROOT / "feature/profile/src/main/assets/third-party-notices.json"
SNAPSHOT = ROOT / "build/third-party-dependencies.json"
TODAY = "2026-12-24"

LICENSE_SOURCES = {
    "Apache-2.0": "https://raw.githubusercontent.com/spdx/license-list-data/main/text/Apache-2.0.txt",
    "MIT": "https://raw.githubusercontent.com/spdx/license-list-data/main/text/MIT.txt",
    "BSD-2-Clause": "https://raw.githubusercontent.com/spdx/license-list-data/main/text/BSD-2-Clause.txt",
    "BSD-3-Clause": "https://raw.githubusercontent.com/spdx/license-list-data/main/text/BSD-3-Clause.txt",
    "ODbL-1.0": "https://raw.githubusercontent.com/spdx/license-list-data/main/text/ODbL-1.0.txt",
    "CC0-1.0": "https://raw.githubusercontent.com/spdx/license-list-data/main/text/CC0-1.0.txt",
    "CC-BY-4.0": "https://raw.githubusercontent.com/spdx/license-list-data/main/text/CC-BY-4.0.txt",
    "CC-BY-SA-4.0": "https://raw.githubusercontent.com/spdx/license-list-data/main/text/CC-BY-SA-4.0.txt",
    "CDLA-Permissive-2.0": "https://raw.githubusercontent.com/spdx/license-list-data/main/text/CDLA-Permissive-2.0.txt",
}
NOTICE_SOURCES = {
    "tides-mit.txt": "https://raw.githubusercontent.com/ryan-lang/tides/9f4c66ef45bc6bc650584594c45b712e2818f533/LICENSE",
    "sentry-java-mit.txt": "https://raw.githubusercontent.com/getsentry/sentry-java/8.66.0/LICENSE",
    "sentry-native-mit.txt": "https://raw.githubusercontent.com/getsentry/sentry-native/0.17.6/LICENSE",
    "epitaph-mit.txt": "https://raw.githubusercontent.com/abovevacant/epitaph/v0.2.0/LICENSE",
    "maplibre-native-bsd.txt": "https://raw.githubusercontent.com/maplibre/maplibre-native/android-v13.8.0/LICENSE.md",
    "maplibre-gestures-bsd.txt": "https://raw.githubusercontent.com/maplibre/maplibre-gestures-android/0.0.4/LICENSE.md",
    "protobuf-bsd.txt": "https://raw.githubusercontent.com/protocolbuffers/protobuf/v3.25.8/LICENSE",
}


def read_json(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def write_json(path: Path, data: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def relative(path: Path, root: Path) -> str:
    return path.relative_to(root).as_posix()


def fetch(url: str, path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    request = urllib.request.Request(url, headers={"User-Agent": "RidgelineGPS-attribution/1"})
    with urllib.request.urlopen(request, timeout=30) as response:
        path.write_bytes(response.read())


def licenses_from_pom(entry: dict) -> list[str]:
    labels = entry.get("pom", {}).get("licenses", [])
    ids = []
    for label in labels:
        text = f'{label.get("name", "")} {label.get("url", "")}'.lower()
        if "apache" in text:
            value = "Apache-2.0"
        elif "mit" in text:
            value = "MIT"
        elif "bsd-3" in text or "bsd-3-clause" in text:
            value = "BSD-3-Clause"
        elif "bsd-2" in text or "bsd-2-clause" in text or "bsd" in text:
            value = "BSD-2-Clause"
        elif "android software development kit" in text:
            value = "Android-SDK"
        else:
            continue
        if value not in ids:
            ids.append(value)
    if not ids and entry["group"] in {"com.google.guava", "com.google.auto.value"}:
        ids = ["Apache-2.0"]
    return ids or ["UNVERIFIED"]


def source_for(entry: dict) -> str:
    pom = entry.get("pom", {})
    if pom.get("scm"):
        return pom["scm"].removesuffix(".git")
    group = entry["group"]
    if group.startswith("androidx."):
        return "https://android.googlesource.com/platform/frameworks/support"
    if group.startswith("org.jetbrains.kotlinx"):
        return "https://github.com/Kotlin/kotlinx.coroutines" if "coroutines" in entry["name"] else "https://github.com/Kotlin/kotlinx.serialization"
    if group.startswith("org.jetbrains"):
        return "https://github.com/JetBrains/kotlin"
    return {
        "com.google.guava": "https://github.com/google/guava",
        "com.google.auto.value": "https://github.com/google/auto",
        "com.google.android.gms": "https://developers.google.com/android/guides/setup",
        "com.google.android.libraries.identity.googleid": "https://developers.google.com/identity/credential-manager/android",
        "com.google.errorprone": "https://github.com/google/error-prone",
        "com.google.j2objc": "https://github.com/google/j2objc",
        "com.google.code.gson": "https://github.com/google/gson",
        "com.google.code.findbugs": "https://github.com/findbugsproject/findbugs",
        "com.squareup.okhttp3": "https://github.com/square/okhttp",
        "com.squareup.okio": "https://github.com/square/okio",
        "com.jakewharton.timber": "https://github.com/JakeWharton/timber",
        "jakarta.inject": "https://github.com/jakartaee/inject",
        "javax.inject": "https://github.com/javax-inject/javax-inject",
        "org.jspecify": "https://github.com/jspecify/jspecify",
    }.get(group, f'https://central.sonatype.com/artifact/{group}/{entry["name"]}')


def notice_for(entry: dict) -> list[dict]:
    group, name = entry["group"], entry["name"]
    known = {
        ("com.abovevacant", "epitaph"): ("epitaph-mit.txt", "Copyright (c) 2026 Above Vacant"),
        ("org.maplibre.gl", "android-sdk"): ("maplibre-native-bsd.txt", "Copyright (c) 2021 MapLibre contributors"),
        ("org.maplibre.gl", "maplibre-android-gestures"): ("maplibre-gestures-bsd.txt", "Copyright (c) 2024, MapLibre contributors"),
        ("io.sentry", "sentry-native-ndk"): ("sentry-native-mit.txt", "Copyright (c) 2019 Sentry"),
    }
    if (group, name) in known:
        file, marker = known[(group, name)]
        return [{"path": f"third_party/notices/{file}", "required": True, "contains": [marker]}]
    if group == "io.sentry":
        return [{"path": "third_party/notices/sentry-java-mit.txt", "required": True, "contains": ["Copyright (c) 2019 Sentry"]}]
    if group.startswith("androidx.") and "external-protobuf" in name:
        return [{"path": "third_party/notices/protobuf-bsd.txt", "required": True, "contains": ["Copyright"]}]
    return []


def archive_notices(entry: dict, root: Path) -> list[dict]:
    pom = entry.get("pom", {}).get("file")
    if not pom:
        return []
    folder = Path(pom).parent.parent
    if not folder.is_dir():
        return []
    notices = []
    for archive in sorted(folder.glob("*/*")):
        if archive.suffix not in {".jar", ".aar"} or any(s in archive.name for s in ("-sources", "-javadoc")):
            continue
        try:
            with zipfile.ZipFile(archive) as z:
                for name in z.namelist():
                    low = name.lower()
                    if "notice" not in low and "license" not in low:
                        continue
                    if not low.endswith((".txt", ".md")):
                        continue
                    raw = z.read(name)
                    try:
                        text = raw.decode("utf-8")
                    except UnicodeDecodeError:
                        text = raw.decode("cp1252")
                    if "notice" not in low and not re.search(r"(?im)^\s*copyright(?:\s*\([cC]\))?\s+\d{4}", text):
                        continue
                    if text in notices:
                        continue
                    notices.append(text)
        except zipfile.BadZipFile:
            continue
    if not notices:
        return []
    key = f'{entry["group"]}-{entry["name"]}-{entry["version"]}'.replace("/", "-")
    path = root / "third_party/notices/dependencies" / f"{key}.txt"
    path.parent.mkdir(parents=True, exist_ok=True)
    content = "\n\n---\n\n".join(notices).strip() + "\n"
    if not path.exists() or path.read_text(encoding="utf-8") != content:
        path.write_text(content, encoding="utf-8")
    return [{"path": relative(path, root), "required": True, "contains": []}]


def dependency(entry: dict, builds: list[str], root: Path) -> dict:
    group, name = entry["group"], entry["name"]
    pom = entry.get("pom", {})
    licenses = licenses_from_pom(entry)
    author = pom.get("organization") or ", ".join(pom.get("developers", [])) or ("The Android Open Source Project" if group.startswith("androidx.") else group)
    notices = notice_for(entry) + archive_notices(entry, root)
    status = "unresolved" if "UNVERIFIED" in licenses or (group == "androidx.camera" and name == "camera-core") else "verified"
    copyright = "See upstream license and notices; not stated in POM"
    if group.startswith("androidx."):
        copyright = "The Android Open Source Project; see upstream notices where present"
    elif group.startswith("org.jetbrains"):
        copyright = "JetBrains and Kotlin contributors; see upstream notices where present"
    elif group.startswith("com.google"):
        copyright = "Google and project contributors; see upstream notices where present"
    elif group == "com.abovevacant":
        copyright = "Copyright (c) 2026 Above Vacant"
    elif group == "io.sentry":
        copyright = "Copyright (c) 2019 Sentry; see required upstream notices"
    elif group == "org.maplibre.gl" and name in {"android-sdk", "maplibre-android-gestures"}:
        copyright = "MapLibre contributors and Mapbox; see required upstream notices"
    elif group == "org.checkerframework":
        copyright = "Copyright 2004-present by the Checker Framework developers"
    if notices and copyright == "See upstream license and notices; not stated in POM":
        copyright = "See required notice(s) for the upstream copyright holder"
    return {
        "id": f"maven:{group}:{name}", "name": name, "type": "dependency", "author": author,
        "copyright": copyright, "sourceUrl": source_for(entry), "version": entry["version"],
        "upstreamPaths": [f"Maven POM: {group}:{name}:{entry['version']}"],
        "localPaths": ["gradle/libs.versions.toml", "build/third-party-dependencies.json"],
        "builds": builds, "licenses": licenses, "notices": notices,
        "changes": "Resolved from the release runtime graph; no source modifications.",
        "addedAt": TODAY, "reviewedAt": TODAY, "reviewStatus": status,
        "creditAt": ["Profile notices"], "redistribution": "Retain the declared license and any upstream NOTICE/copyright files.",
        "shipped": True, "optional": False, "dependency": {"group": group, "name": name},
    }


def normalize(component: dict) -> dict:
    defaults = {
        "upstreamPaths": [], "localPaths": [], "builds": ["app"], "licenses": ["UNVERIFIED"],
        "notices": [], "changes": "Used as data; no artwork or text copied.", "addedAt": TODAY,
        "reviewedAt": TODAY, "reviewStatus": "verified", "creditAt": ["Profile notices"],
        "redistribution": "Follow the source terms and keep credit at the point of use.",
        "shipped": True, "optional": False,
    }
    for key, value in defaults.items():
        component.setdefault(key, value)
    component.setdefault("copyright", "U.S. government work; public domain" if component.get("licenses") == ["US-Public-Domain"] else "See upstream source and license")
    component.setdefault("version", "rolling; see source")
    return component


def inventory(register: dict, snapshot: dict, root: Path) -> dict:
    entries = {c["id"]: normalize(c) for c in register["components"]}
    modules = {}
    for build, values in snapshot["builds"].items():
        for value in values:
            key = f'maven:{value["group"]}:{value["name"]}'
            modules.setdefault(key, []).append((build, value))
    for key, occurrences in modules.items():
        builds = [build for build, _ in occurrences]
        value = occurrences[0][1]
        versions = {build: entry["version"] for build, entry in occurrences}
        generated = dependency(value, sorted(builds), root)
        generated["versions"] = versions
        if len(set(versions.values())) > 1:
            generated["version"] = "; ".join(f"{build} {version}" for build, version in versions.items())
            generated["upstreamPaths"] = [f'Maven POM: {value["group"]}:{value["name"]}:{version} ({build})' for build, version in versions.items()]
            generated["notices"] = list({n["path"]: n for _, entry in occurrences for n in dependency(entry, sorted(builds), root)["notices"]}.values())
        if key not in entries:
            entries[key] = generated
        else:
            current = entries[key]
            current["version"] = generated["version"]
            current["versions"] = versions
            current["builds"] = sorted(builds)
            current["upstreamPaths"] = generated["upstreamPaths"]
            if current.get("author") == value["group"] or current.get("author", "").startswith("androidx."):
                current["author"] = generated["author"]
            if current.get("copyright", "").startswith(("See upstream", "See required")):
                current["copyright"] = generated["copyright"]
            if current.get("licenses") == ["UNVERIFIED"]:
                current["licenses"] = generated["licenses"]
            manual = [n for n in current.get("notices", []) if not n["path"].startswith("third_party/notices/dependencies/")]
            current["notices"] = list({n["path"]: n for n in manual + generated["notices"]}.values())
            if current.get("reviewStatus") == "unresolved" and generated["reviewStatus"] == "verified":
                current["reviewStatus"] = "verified"
    register["components"] = sorted(entries.values(), key=lambda c: c["id"])
    referenced = {n["path"] for c in register["components"] for n in c.get("notices", [])}
    for path in (root / "third_party/notices/dependencies").glob("*.txt"):
        if relative(path, root) not in referenced:
            path.unlink()
    return register


def asset(register: dict, root: Path) -> dict:
    components = [c for c in register["components"] if c.get("shipped", True)]
    used = {license_id for c in components for license_id in c["licenses"]}
    licenses = {}
    for key in sorted(used):
        item = register["licenses"][key]
        licenses[key] = {**item, "text": (root / item["text"]).read_text(encoding="utf-8")}
    output = []
    for component in components:
        notices = []
        for notice in component.get("notices", []):
            path = root / notice["path"]
            if path.is_file():
                key = hashlib.sha256(notice["path"].encode()).hexdigest()[:20]
                notices.append({"path": notice["path"], "asset": f"third-party-notices/{key}.txt"})
        output.append({
            "id": component["id"], "name": component["name"], "type": component["type"],
            "author": component["author"], "copyright": component["copyright"],
            "sourceUrl": component["sourceUrl"], "version": component["version"],
            "licenses": component["licenses"], "notices": notices, "creditAt": component["creditAt"],
            "redistribution": component["redistribution"], "changes": component["changes"],
            "reviewStatus": component["reviewStatus"], "upstreamPaths": component["upstreamPaths"],
            "localPaths": component["localPaths"],
        })
    return {"schema": 1, "licenses": licenses, "components": output}


def notice_assets(register: dict, root: Path, asset_path: Path) -> None:
    directory = asset_path.parent / "third-party-notices"
    directory.mkdir(parents=True, exist_ok=True)
    referenced = set()
    for component in register["components"]:
        if not component.get("shipped", True):
            continue
        for notice in component.get("notices", []):
            source = root / notice["path"]
            if not source.is_file():
                continue
            key = hashlib.sha256(notice["path"].encode()).hexdigest()[:20]
            referenced.add(f"{key}.txt")
            target = directory / f"{key}.txt"
            content = source.read_bytes()
            if not target.exists() or target.read_bytes() != content:
                target.write_bytes(content)
    for path in directory.glob("*.txt"):
        if path.name not in referenced:
            path.unlink()


def validate(register: dict, root: Path, snapshot: dict | None = None) -> tuple[list[str], list[str]]:
    errors, warnings = [], []
    ids = set()
    for component in register["components"]:
        key = component.get("id", "<missing id>")
        if key in ids:
            errors.append(f"{key}: duplicate register ID")
        ids.add(key)
        for field in ("name", "type", "author", "copyright", "sourceUrl", "version", "upstreamPaths", "localPaths", "builds", "licenses", "notices", "changes", "addedAt", "reviewedAt", "redistribution", "reviewStatus", "creditAt"):
            if field not in component:
                errors.append(f"{key}: missing {field}")
        for license_id in component.get("licenses", []):
            license_data = register["licenses"].get(license_id)
            if not license_data:
                errors.append(f"{key}: unknown license {license_id}")
            elif not (root / license_data["text"]).is_file():
                errors.append(f"{key}: missing license file {license_data['text']} ({license_id})")
        for notice in component.get("notices", []):
            path = root / notice["path"]
            if not path.is_file():
                errors.append(f"{key}: missing notice {notice['path']}")
                continue
            text = path.read_text(encoding="utf-8")
            for marker in notice.get("contains", []):
                if marker not in text:
                    errors.append(f"{key}: notice {notice['path']} lacks {marker!r}")
        if component.get("shipped", True) and component.get("type") != "dependency":
            for path in component.get("localPaths", []):
                if not (root / path).exists():
                    errors.append(f"{key}: missing local input {path}")
        if component.get("reviewStatus") == "unresolved":
            warnings.append(f"{key}: review unresolved; {component.get('redistribution', '')}")
    if snapshot:
        deps = {c["id"]: c for c in register["components"] if c.get("type") == "dependency"}
        for build, entries in snapshot["builds"].items():
            for entry in entries:
                key = f'maven:{entry["group"]}:{entry["name"]}'
                if key not in deps:
                    errors.append(f"{key}: resolved in {build} but missing from register")
                elif deps[key].get("versions", {}).get(build, deps[key]["version"]) != entry["version"]:
                    errors.append(f"{key}: {build} resolves {entry['version']}, register has {deps[key].get('versions', {}).get(build, deps[key]['version'])}")
                elif build not in deps[key]["builds"]:
                    errors.append(f"{key}: resolved in {build} but build is missing from register")
    return errors, warnings


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("command", choices=["fetch-licenses", "fetch-notices", "inventory", "generate", "check"])
    parser.add_argument("--dependencies", type=Path, default=SNAPSHOT)
    parser.add_argument("--register", type=Path, default=REGISTER)
    parser.add_argument("--asset", type=Path, default=ASSET)
    parser.add_argument("--root", type=Path, default=ROOT)
    args = parser.parse_args()
    if args.command == "fetch-licenses":
        for key, url in LICENSE_SOURCES.items():
            fetch(url, args.root / "third_party/licenses" / f"{key}.txt")
        return 0
    if args.command == "fetch-notices":
        for name, url in NOTICE_SOURCES.items():
            fetch(url, args.root / "third_party/notices" / name)
        return 0
    register = read_json(args.register)
    if args.command == "inventory":
        if not args.dependencies.is_file():
            print(f"Missing dependency snapshot: {args.dependencies}; run ./gradlew attributionDependencies", file=sys.stderr)
            return 1
        write_json(args.register, inventory(register, read_json(args.dependencies), args.root))
        return 0
    if args.command == "generate":
        write_json(args.asset, asset(register, args.root))
        notice_assets(register, args.root, args.asset)
        return 0
    errors, warnings = validate(register, args.root, read_json(args.dependencies) if args.dependencies.is_file() else None)
    if not args.dependencies.is_file():
        warnings.append(f"dependency snapshot unavailable: {args.dependencies}; run ./gradlew attributionDependencies")
    if not any("missing license file" in error for error in errors) and args.asset.is_file() and args.asset.read_text(encoding="utf-8") != json.dumps(asset(register, args.root), ensure_ascii=False, indent=2) + "\n":
        errors.append("offline notices asset is stale; run python tools/attribution.py generate")
    elif not args.asset.is_file():
        errors.append("offline notices asset is missing; run python tools/attribution.py generate")
    for component in register["components"]:
        if not component.get("shipped", True):
            continue
        for notice in component.get("notices", []):
            source = args.root / notice["path"]
            if not source.is_file():
                continue
            key = hashlib.sha256(notice["path"].encode()).hexdigest()[:20]
            target = args.asset.parent / "third-party-notices" / f"{key}.txt"
            if not target.is_file() or target.read_bytes() != source.read_bytes():
                errors.append(f'{component["id"]}: offline notice asset stale or missing for {notice["path"]}')
    for warning in warnings:
        print(f"WARNING: {warning}")
    for error in errors:
        print(f"ERROR: {error}", file=sys.stderr)
    if errors:
        return 1
    print(f"Attribution register verified ({len(register['components'])} entries).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
