"""Build the bundled DTT SVG packs from local, pinned upstream checkouts."""

import argparse
import json
from pathlib import Path
import re
import subprocess
import zipfile
import xml.etree.ElementTree as ET


FOOD_COMMIT = "4f1b6ee602b0f038f7b897cd09b17629478ac7bd"
FLUENT_COMMIT = "1ffb34c752ecf5d402f04cfb4b392c77f57c54bc"
DESTINATION = Path(__file__).resolve().parents[1] / "src/main/resources/META-INF/icon-packs"
NAME = re.compile(r"[a-z0-9][a-z0-9-]{0,79}")
SVG_NS = "{http://www.w3.org/2000/svg}"
DRAWING_TAGS = {"svg", "path", "rect", "circle", "ellipse", "g", "defs", "linearGradient",
                "radialGradient", "stop", "clipPath", "polygon", "polyline", "line"}
BUILDINGS = {"house", "houses", "house with garden", "office building", "school", "hospital",
             "convenience store", "department store", "post office", "hotel", "factory", "bank"}
KEYWORDS = {
    "apple": "elma", "red apple": "elma", "green apple": "elma", "banana": "muz",
    "bread": "ekmek", "hot beverage": "kahve çay içecek", "coffee": "kahve",
    "teacup without handle": "çay", "cheese": "peynir", "egg": "yumurta",
    "broom": "süpürge temizlik", "sponge": "sünger bulaşık temizlik",
    "soap": "sabun temizlik", "bucket": "kova temizlik", "basket": "sepet çamaşır",
    "toothbrush": "diş fırçası", "roll of paper": "tuvalet kağıdı",
    "fork and knife": "çatal bıçak", "cooking": "yemek pişirme tava",
    "shopping cart": "alışveriş market araba", "shopping bags": "alışveriş çanta",
    "chair": "sandalye", "bed": "yatak", "house": "ev", "house with garden": "ev bahçe",
    "hammer": "çekiç tamirat", "wrench": "anahtar tamirat", "toolbox": "alet kutusu tamirat",
}


def verify_checkout(path, expected):
    head = subprocess.check_output(["git", "-C", str(path), "rev-parse", "HEAD"], text=True).strip()
    if head != expected or subprocess.check_output(
            ["git", "-C", str(path), "status", "--porcelain", "--untracked-files=all"]):
        raise ValueError(f"{path} must be a clean checkout of {expected}")


def food_rows(root):
    categories = {
        "ingredients": "ingredients pantry produce malzeme gıda",
        "dishes": "dishes meals food yemek",
        "beverages": "beverages drinks içecek",
        "utensils": "utensils kitchen cookware mutfak",
    }
    for category, keywords in categories.items():
        for path in sorted((root / "icons" / category / "svg").glob("*.svg")):
            slug = path.stem.replace("_", "-")
            name = slug.replace("-", " ")
            yield f"{category}-{slug}", f"{name.capitalize()} · {category}", (
                f"{keywords} {KEYWORDS.get(name, '')}".strip()), path


def fluent_rows(root):
    for metadata in sorted((root / "assets").glob("*/metadata.json")):
        data = json.loads(metadata.read_text(encoding="utf-8"))
        name = data.get("cldr", "")
        group = data.get("group")
        if group not in {"Food & Drink", "Objects"} and name not in BUILDINGS:
            continue
        path, = (metadata.parent / "Flat").glob("*.svg")
        categories = {
            "Objects": "objects everyday ev eşya",
            "Food & Drink": "food drink gıda içecek",
            "Travel & Places": "buildings places bina yer",
        }
        keywords = [*data["keywords"], categories.get(group, group), KEYWORDS.get(name, "")]
        yield "-".join(data["unicode"].lower().split()), name.capitalize(), " ".join(keywords).strip(), path


def checked_svg(path):
    source = path.read_bytes()
    if len(source) > 256 * 1024 or re.search(br"<!\s*(?:DOCTYPE|ENTITY)|<\?xml-stylesheet", source, re.I):
        raise ValueError(f"Unsupported SVG: {path}")
    elements = ET.fromstring(source)
    if elements.tag != SVG_NS + "svg" or "viewBox" not in elements.attrib:
        raise ValueError(f"Missing SVG view box: {path}")
    for element in elements.iter():
        if not element.tag.startswith(SVG_NS) or element.tag[len(SVG_NS):] not in DRAWING_TAGS:
            raise ValueError(f"Unsupported SVG element: {path}: {element.tag}")
        for attribute, value in element.attrib.items():
            if (attribute.lower().startswith("on") or attribute.rsplit("}", 1)[-1] in {"href", "src"}
                    or re.search(r"url\s*\(\s*(?!#)", value, re.I)):
                raise ValueError(f"Unsupported SVG reference: {path}: {attribute}")
    return source


def bundle(pack, source, rows):
    files = {}
    manifest = []
    for key, label, keywords, path in sorted(rows):
        if not NAME.fullmatch(key) or key + ".svg" in files or any(c in label + keywords for c in "\t\r\n"):
            raise ValueError(f"Invalid icon catalog entry: {key}")
        files[key + ".svg"] = checked_svg(path)
        manifest.append(f"{key}\t{label}\t{keywords}\n")
    if not manifest:
        raise ValueError(f"Empty pack: {pack}")
    with zipfile.ZipFile(DESTINATION / (pack + ".zip"), "w") as out:
        for name, contents in [("catalog.tsv", "".join(manifest).encode("utf-8")),
                               ("LICENSE.txt", (source / "LICENSE").read_bytes()), *files.items()]:
            out.writestr(zipfile.ZipInfo(name), contents, compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
    print(f"{pack}: {len(manifest)} icons")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("food_icons", type=Path, help=f"food-icons checkout at {FOOD_COMMIT}")
    parser.add_argument("fluent_emoji", type=Path, help=f"fluentui-emoji checkout at {FLUENT_COMMIT}")
    args = parser.parse_args()
    verify_checkout(args.food_icons, FOOD_COMMIT)
    verify_checkout(args.fluent_emoji, FLUENT_COMMIT)
    DESTINATION.mkdir(parents=True, exist_ok=True)
    bundle("food-classic", args.food_icons, food_rows(args.food_icons))
    bundle("fluent-flat", args.fluent_emoji, fluent_rows(args.fluent_emoji))


if __name__ == "__main__":
    main()
