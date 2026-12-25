# Desktop Farming: mobs, plants, ores and chests

Port of the Android **Farming** page to the desktop app. The player picks something from a searchable list with
pictures; the app fast travels to the unlocked beacon nearest to one of its places, walks there, and fights and
picks up the echo, or presses F to collect. Then it goes on to the next place.

The reference is the Kotlin code, which works in the real game:
`android/core/src/main/kotlin/com/jh/wuwa/core/{WorldCatalog,PlayerCoordinates,WayAround,MinimapCamera,HuntRunner}.kt`
and its tests in `android/core/src/test/kotlin/com/jh/wuwa/core/`.

## Facts

- The PC game prints `x,y,height  date time` bottom left at about x 0.02..0.20, y 0.965..0.995 of the screen while no
  menu covers the world, e.g. `-1175,2126,7   2025-04-09 09:24`. Metres; north is -y, east is +x. OCR can lose a minus sign
  or a comma but does not invent them. Screenshots: `tests/images/*.png` (mini_map, in_combat, con_full, all_cd_1080p, ...).
- The minimap always points north. A lighter wedge of about 68 degrees on it shows where the camera looks.
- `m` opens the full map centred on the player, north up. Beacon icons are the features `map_way_point` and
  `map_way_point_big`. With the zoom slider at (0.943, 0.515) one metre is 1.10 pixels on a 1080-line screen. Screenshots: `tests/images/big_map.png`, `path.png`.
- `world.txt` lists every map, beacon and place. Overlapping coordinates are used by different maps.

## Parts and owners

| Part | Files | Knows the game? |
| --- | --- | --- |
| A core | `src/overworld/farming/*.py`, `assets/farming/` (world.txt, pictures), `tests/TestFarmingCore.py` | no: pure Python, numpy and cv2 only |
| B task | `src/task/FarmWorldTask.py`, `tests/TestFarmWorldTask.py` | yes, through BaseWWTask/BaseCombatTask helpers |
| C page | `src/gui/FarmingTab.py`, `tests/TestFarmingTab.py` | only shows the catalogue and starts B |

`config.py` (registering task and tab) and docs are changed by the coordinator.

## Contract

```python
# src/overworld/farming/catalog.py
class Place(NamedTuple): x: int; y: int          # method distance_to(other) -> float
KINDS = ("mob", "gather", "chest")
@dataclass(frozen=True)
class WorldEntry: kind: str; english: str; chinese: str; picture: str; places: dict[int, tuple[Place, ...]]   # property title
class WorldCatalog:                               # maps: dict[int, str], beacons: dict[int, tuple[Place, ...]], entries: tuple
    @classmethod
    def load(cls, folder="assets/farming") -> "WorldCatalog"
    def on(self, map_id, search="", kind=None) -> list[WorldEntry]
    def find(self, title, kind=None) -> WorldEntry | None      # by English or Chinese name, exact
    def likely_map(self, reading, used) -> int

# planner.py
class Leg(NamedTuple): camp: Place; beacon: Place | None
def camps(places, radius=20.0) -> list[Place]
def next_leg(here, camps, beacons) -> Leg | None

# coordinates.py
def parse(text) -> tuple[int, int, int] | None
def shown(text) -> bool
def near(expected, x, y) -> Place
def first(readings, known) -> Place | None

# way_around.py
class WayAround: stuck(at, degrees); next(start, goal) -> Place

# minimap_camera.py
def read_camera(gray, center, unit) -> float | None   # degrees from north; center (x, y) and the minimap radius in pixels

# walker.py: the walking decisions of HuntRunner (walk, follow, seeCamera, detour), without any input
class Step(NamedTuple): kind: str; heading: float; seconds: float   # kind: walk | jump | release | wait | arrived | give_up
class Walker:
    def __init__(self, way: WayAround): ...
    def start(self, here, height, camp, now, arrived=6.0)
    def saw(self, text, camera, now) -> bool           # one look; False when the coordinates made no sense
    def step(self, now) -> Step                        # heading is in the world, 0 north, 90 east
    here: Place; height: int; distance: float; camera: float | None

# map_view.py
class MapView(NamedTuple): scale: float; origin: tuple[float, float]     # screen = origin + scale * (place - here)
def fit(icons, beacons, here, center, guess=None) -> MapView | None      # icons: pixel centres of the beacon icons seen
def on_screen(view, here, place) -> tuple[float, float]
```

## Rules

- It never spends Waveplates or Astrite, never opens shops, and never confirms a dialogue that it did not open itself.
  F is pressed only for the wanted item's own name, the echo prompt, or, for chests, the chest prompt.
- Every key and mouse button held down is released in `finally`.
- Every walk and every travel is checked against the printed coordinates. When they are gone for 15 seconds it stops.
- It stops after an hour, after `Places to Visit`, when the team is defeated, and on cancel.
- The result counts cleared (or collected), empty and not reached.
