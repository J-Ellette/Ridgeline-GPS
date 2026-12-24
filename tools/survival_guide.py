"""TS02 pack validation, accessible text and original offline illustrations."""
from __future__ import annotations

import argparse
import json
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PACK = ROOT / "feature/firstaid/src/main/assets/survival-guide/v1"
REVISION = "0c64187b7c9b8cffabcccf79c44b84a68d9408b6"
FIRST_AID = {"check", "cpr", "bleeding", "choking", "allergy", "cold", "heat", "fracture", "burns", "altitude", "snake", "sugar", "seizure"}


def read() -> dict:
    return json.loads((PACK / "pack.json").read_text(encoding="utf-8"))


def validate(pack: dict) -> list[str]:
    errors = []
    ids = [t["id"] for t in pack["topics"]]
    if len(ids) != len(set(ids)):
        errors.append("duplicate topic ID")
    if pack["revision"] != REVISION:
        errors.append("pack revision does not match the pinned upstream revision")
    for topic in pack["topics"]:
        key = topic["id"]
        if topic["review"]["status"] != "approved-general" or not topic["review"]["reviewer"] or not topic["review"]["date"]:
            errors.append(f"{key}: missing approved review record")
        if REVISION not in topic["source"]:
            errors.append(f"{key}: source is not pinned")
        if not topic["paragraphs"] or not topic["summary"]:
            errors.append(f"{key}: empty topic")
        for link in topic.get("links", []):
            if link not in ids:
                errors.append(f"{key}: unknown topic link {link}")
        for link in topic.get("firstAid", []):
            if link not in FIRST_AID:
                errors.append(f"{key}: unknown First Aid link {link}")
        image = topic.get("image")
        if image and (not image["alt"] or not (ROOT / "feature/firstaid/src/main/assets" / image["path"]).is_file()):
            errors.append(f"{key}: missing image or alt text")
    for retired in pack.get("retired", []):
        if retired.get("replacement") and retired["replacement"] not in ids:
            errors.append(f'{retired["id"]}: unknown replacement {retired["replacement"]}')
    return errors


def export(pack: dict) -> str:
    lines = [pack["title"], f'Pack v{pack["version"]} · {pack["author"]}', f'Source: {pack["source"]}',
             f'License: {pack["license"]} ({pack["licenseUrl"]})',
             "Ridgeline adaptations: general preparedness only; not medical or procedural advice.", ""]
    for topic in pack["topics"]:
        lines.extend([topic["title"], topic["summary"], *topic["paragraphs"]])
        if topic.get("image"):
            lines.append(f'Image description: {topic["image"]["alt"]}')
        lines.extend([f'Source: {topic["source"]}', f'Changes: {topic["changes"]}',
                      f'Review: {topic["review"]["reviewer"]}, {topic["review"]["date"]}; {topic["review"]["scope"]}', ""])
    return "\n".join(lines).strip()


def images() -> None:
    from PIL import Image, ImageDraw

    folder = PACK / "images"
    folder.mkdir(parents=True, exist_ok=True)
    ink = "#17324D"
    blue = "#1677A8"
    orange = "#C75B13"
    pale = "#E8F3F8"

    def base(name: str):
        image = Image.new("RGB", (480, 280), pale)
        draw = ImageDraw.Draw(image)
        draw.rounded_rectangle((20, 20, 460, 260), radius=28, outline=ink, width=5)
        return image, draw

    def save(name, image):
        image.save(folder / f"{name}.png", optimize=True)

    image, d = base("overview")
    d.line((70, 210, 160, 130, 300, 165, 395, 75), fill=blue, width=10, joint="curve")
    d.ellipse((135, 105, 185, 155), fill=orange, outline=ink, width=4)
    d.line((160, 130, 160, 190), fill=ink, width=5)
    d.line((320, 190, 350, 220, 395, 175), fill=ink, width=8)
    save("overview", image)

    image, d = base("shelter")
    d.polygon([(105, 210), (240, 65), (375, 210)], fill="#FFFFFF", outline=ink, width=6)
    d.polygon([(240, 65), (240, 210), (375, 210)], fill=blue, outline=ink, width=6)
    d.line((65, 75, 90, 95), fill=blue, width=5)
    d.line((390, 65, 415, 85), fill=blue, width=5)
    d.line((75, 115, 100, 135), fill=blue, width=5)
    d.line((385, 105, 410, 125), fill=blue, width=5)
    save("shelter", image)

    image, d = base("water")
    d.rounded_rectangle((155, 65, 265, 220), radius=20, fill="#FFFFFF", outline=ink, width=6)
    d.rectangle((180, 45, 240, 70), fill=blue, outline=ink, width=4)
    d.rectangle((170, 145, 250, 200), fill=blue)
    d.polygon([(330, 80), (300, 125), (360, 125)], fill=orange, outline=ink, width=4)
    d.line((330, 95, 330, 110), fill=ink, width=5)
    d.ellipse((326, 115, 334, 123), fill=ink)
    save("water", image)

    image, d = base("weather")
    d.ellipse((95, 55, 175, 135), fill=orange, outline=ink, width=5)
    d.ellipse((215, 105, 295, 185), fill="#FFFFFF", outline=ink, width=5)
    d.ellipse((270, 80, 350, 160), fill="#FFFFFF", outline=ink, width=5)
    d.rectangle((255, 140, 325, 185), fill="#FFFFFF")
    d.line((235, 205, 225, 225), fill=blue, width=6)
    d.line((275, 205, 265, 225), fill=blue, width=6)
    d.line((315, 205, 305, 225), fill=blue, width=6)
    save("weather", image)

    image, d = base("navigation")
    d.ellipse((110, 65, 260, 215), fill="#FFFFFF", outline=ink, width=6)
    d.line((185, 80, 185, 200), fill=blue, width=4)
    d.line((125, 140, 245, 140), fill=blue, width=4)
    d.polygon([(185, 95), (205, 155), (185, 140), (165, 155)], fill=orange, outline=ink, width=3)
    d.line((290, 190, 330, 150, 370, 170, 410, 90), fill=ink, width=5)
    d.ellipse((400, 80, 420, 100), fill=orange, outline=ink, width=3)
    save("navigation", image)

    image, d = base("signaling")
    d.rounded_rectangle((105, 120, 245, 175), radius=20, fill=orange, outline=ink, width=5)
    d.polygon([(245, 130), (290, 105), (290, 190), (245, 165)], fill=blue, outline=ink, width=5)
    for x in (320, 355, 390):
        d.line((x, 105, x, 190), fill=ink, width=7)
    save("signaling", image)


def inventory() -> None:
    url = f"https://api.github.com/repos/kylecorry31/Trail-Sense/git/trees/{REVISION}?recursive=1"
    request = urllib.request.Request(url, headers={"User-Agent": "RidgelineGPS-TS02"})
    with urllib.request.urlopen(request, timeout=30) as response:
        tree = json.load(response)["tree"]
    chapters = {
        "overview": "General preparedness and signaling summaries adapted; procedures held.",
        "medical": "Held: use Ridgeline's existing reviewed First Aid guides; no upstream medical text or images imported.",
        "shelter": "General preparation adapted; construction, knots and repairs held.",
        "water": "General planning adapted; purification, dosing and improvised collection held.",
        "fire": "Held: not published in TS02.",
        "food": "Held: not published in TS02.",
        "navigation": "General planning adapted; hazardous terrain and procedural navigation held.",
        "weather": "General forecast awareness adapted; emergency weather procedures held.",
        "references": "Reference only; not published as a chapter.",
    }
    chapter_paths = sorted(i["path"] for i in tree if i["path"].startswith("guides/en-US/guide_survival_chapter_") and i["path"].endswith(".txt"))
    asset_paths = sorted(i["path"] for i in tree if i["path"].startswith("app/src/main/assets/survival_guide/") and i["path"].endswith(".webp"))
    data = {
        "revision": REVISION, "source": "https://github.com/kylecorry31/Trail-Sense",
        "license": "CC-BY-SA-4.0", "licenseSource": "SURVIVAL_GUIDE_LICENSE.md",
        "chapters": [{"path": path, "status": chapters[path.rsplit("_", 1)[-1].removesuffix(".txt")]} for path in chapter_paths],
        "assets": [{"path": path, "status": "excluded-unverified"} for path in asset_paths],
        "illustrations": "Ridgeline-created PNGs in feature/firstaid/src/main/assets/survival-guide/v1/images; no upstream illustration imported.",
        "medicalMapping": {"check": "overview and general safety", "cold": "shelter and weather", "heat": "shelter, water and weather",
                           "cpr": "held medical chapter", "bleeding": "held medical chapter", "choking": "held medical chapter",
                           "allergy": "held medical chapter", "fracture": "held medical chapter", "burns": "held medical chapter",
                           "altitude": "held medical chapter", "snake": "held medical chapter", "sugar": "held medical chapter",
                           "seizure": "held medical chapter"},
    }
    path = ROOT / "third_party/survival-guide-inventory.json"
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("command", choices=["generate", "check", "inventory"])
    args = parser.parse_args()
    if args.command == "inventory":
        inventory()
        return 0
    pack = read()
    if args.command == "generate":
        images()
        (PACK / "guide.txt").write_text(export(pack) + "\n", encoding="utf-8")
        (PACK / "LICENSE.txt").write_bytes((ROOT / "third_party/licenses/CC-BY-SA-4.0.txt").read_bytes())
        (PACK / "COPYING.txt").write_text(
            "Wilderness survival guide adaptations\n"
            "Written by Kyle Corry, Trail Sense; adapted by Ridgeline GPS.\n"
            f"Source revision: {REVISION}\n"
            "License: Creative Commons Attribution-ShareAlike 4.0\n"
            "https://creativecommons.org/licenses/by-sa/4.0/\n"
            "Changes: general preparedness summaries; procedural and medical material excluded.\n"
            "Illustrations: Ridgeline-created, distributed under the same CC BY-SA 4.0 pack license.\n",
            encoding="utf-8",
        )
        return 0
    errors = validate(pack)
    if not (PACK / "guide.txt").is_file() or (PACK / "guide.txt").read_text(encoding="utf-8") != export(pack) + "\n":
        errors.append("accessible guide text is stale")
    if not (PACK / "LICENSE.txt").is_file() or (PACK / "LICENSE.txt").read_bytes() != (ROOT / "third_party/licenses/CC-BY-SA-4.0.txt").read_bytes():
        errors.append("offline CC BY-SA license is missing or stale")
    if errors:
        print("\n".join(errors))
        return 1
    print(f"Survival guide verified ({len(pack['topics'])} reviewed topics).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
