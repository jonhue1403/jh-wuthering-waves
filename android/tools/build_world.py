"""Builds app/src/main/assets/world.txt and the pictures next to it from Kuro's public interactive map.

    python android/tools/build_world.py        (needs Pillow)

The positions are game coordinates in centimetres; the game prints the same numbers in metres in
the corner of the screen. English names come from world_names.json next to this file.
Lines written, tab separated: `map id name`, `beacon map x y`, `mob|gather|chest english chinese picture`,
then for that entry one `at map x y x y ...` per map, in metres.
"""
import hashlib
import http.client
import io
import json
import shutil
import sys
import urllib.request
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from PIL import Image

HERE = Path(__file__).parent
ASSETS = HERE.parent / "app/src/main/assets"
DESKTOP_ASSETS = HERE.parents[1] / "assets/farming"
STATES = "https://api.kurobbs.com/map/core/position/getMapStateSelection"
POSITIONS = "https://web-static.kurobbs.com/mcmap/position/{}/position.json"
PICTURES = "https://web-static.kurobbs.com/"
PICTURE_SIZE = 96
BEACONS = {"CS_01", "CS_02"}
KINDS = ("mob", "gather", "chest")
# Players note on the map when a chest needs a challenge, a quest, a puzzle or a mech; walking there is not enough.
NOT_JUST_THERE = ("挑战", "机甲", "任务", "完成", "解锁", "解谜", "解密", "祭坛", "列车")

# The same for places under the ground, under water or inside a building, when they have no floor number.
NOT_OUTSIDE = ("地下", "洞穴", "山洞", "洞内", "水下", "屋内", "建筑内", "大楼内部", "塔内")


def fetch(url, tries=4):
    request = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
    try:
        with urllib.request.urlopen(request, timeout=15) as response:
            return response.read()
    except (OSError, http.client.HTTPException):
        if tries <= 1:
            raise
        return fetch(url, tries - 1)


def kind(item_id):
    # Echo ids, or the head icon the map uses for monsters without their own echo entry.
    if "MonsterHead" in item_id or (len(item_id) == 9 and item_id.isdigit() and item_id[0] == "3"):
        return "mob"
    # Plants, ores and small animals are named after their bag icon or item id.
    if item_id.startswith(("T_IconC_", "T_IconRup_", "T_IconTask_")) or (len(item_id) == 8 and item_id.startswith("426")):
        return "gather"
    return "chest" if item_id.startswith("qzx_") else None


def usable(place, item_id):
    note = place.get("description") or ""
    if kind(item_id) == "chest" and any(word in note for word in NOT_JUST_THERE):
        return False
    # Places inside a Nightmare nest are not world positions, and lower floors cannot be walked to.
    return (place.get("x") is not None and place.get("y") is not None
            and not place.get("floorId") and "坐标位置无关" not in note
            and not any(word in note for word in NOT_OUTSIDE))


def collect(items_by_state):
    beacons, entries, pictures = set(), defaultdict(lambda: defaultdict(set)), {}
    for state, items in items_by_state.items():
        for item in items:
            places = {(round(p["x"] / 100), round(p["y"] / 100)) for p in item.get("location", []) if usable(p, item["id"])}
            if item["id"] in BEACONS:
                beacons |= {(state, *place) for place in places}
            elif kind(item["id"]) and places:
                key = kind(item["id"]), item["name"].strip()
                entries[key][state] |= places
                if item.get("icon"):
                    pictures.setdefault(key, item["icon"])
    return sorted(beacons), entries, pictures


def file_name(picture):
    return hashlib.md5(picture.encode()).hexdigest()[:10] + ".webp"


def render(states, beacons, entries, pictures, names):
    used = {state for places in entries.values() for state in places}
    lines = [f"map\t{state}\t{names['maps'].get(str(state), title)}" for state, title in sorted(states.items()) if state in used]
    lines += ["beacon\t%d\t%d\t%d" % beacon for beacon in beacons if beacon[0] in used]
    for key in sorted(entries, key=lambda key: (KINDS.index(key[0]), key[1])):
        picture = file_name(pictures[key]) if key in pictures else ""
        lines.append(f"{key[0]}\t{names['names'].get(key[1], '')}\t{key[1]}\t{picture}")
        for state in sorted(entries[key]):
            lines.append(f"at\t{state}\t" + "\t".join(f"{x}\t{y}" for x, y in sorted(entries[key][state])))
    return "\n".join(lines) + "\n"


def save_picture(picture):
    target = ASSETS / "pictures" / file_name(picture)
    if not target.exists():
        image = Image.open(io.BytesIO(fetch(PICTURES + picture))).convert("RGBA")
        image.thumbnail((PICTURE_SIZE, PICTURE_SIZE))
        image.save(target, quality=80)
    return target.name


def main():
    states = {s["id"]: s["name"] for s in json.loads(fetch(STATES))["data"]["state"]}
    with ThreadPoolExecutor(4) as pool:
        items = dict(zip(states, pool.map(lambda state: json.loads(fetch(POSITIONS.format(state))), states)))
        beacons, entries, pictures = collect(items)
        (ASSETS / "pictures").mkdir(parents=True, exist_ok=True)
        saved = set(pool.map(save_picture, sorted(set(pictures.values()))))
    names = json.loads((HERE / "world_names.json").read_text("utf-8"))
    text = render(states, beacons, entries, pictures, names)
    (ASSETS / "world.txt").write_text(text, encoding="utf-8", newline="\n")
    # The desktop version reads its table of material drops directly; the phone needs it as a file.
    sys.path.insert(0, str(HERE.parents[1]))
    from src.overworld.farming.materials import MATERIALS
    (ASSETS / "materials.txt").write_text(
        "".join("\t".join((name, *mobs)) + "\n" for name, mobs in MATERIALS.items()), encoding="utf-8", newline="\n")
    (DESKTOP_ASSETS / "pictures").mkdir(parents=True, exist_ok=True)
    (DESKTOP_ASSETS / "world.txt").write_text(text, encoding="utf-8", newline="\n")
    for name in saved:
        target = DESKTOP_ASSETS / "pictures" / name
        if not target.exists():
            shutil.copy2(ASSETS / "pictures" / name, target)
    for wanted in KINDS:
        some = {key: places for key, places in entries.items() if key[0] == wanted}
        print(f"{wanted}: {len(some)} entries, {sum(len(p) for m in some.values() for p in m.values())} places, "
              f"without a picture {[key[1] for key in some if key not in pictures]}, "
              f"without an English name {[key[1] for key in some if not names['names'].get(key[1])]}")
    print(f"{len(beacons)} beacons, {len(saved)} pictures, "
          f"{sum(f.stat().st_size for f in (ASSETS / 'pictures').iterdir()) // 1024} KB")


if __name__ == "__main__":
    main()
