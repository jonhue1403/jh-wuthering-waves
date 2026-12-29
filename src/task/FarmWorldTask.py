"""One-time task that farms a chosen mob, plant, ore or chest from the world catalogue."""

from __future__ import annotations

import math
import re
import time

import cv2
from ok import TaskDisabledException

from src.overworld.farming import coord_digits, coordinates, map_view, minimap_camera, planner
from src.overworld.farming.catalog import Place, WorldCatalog, WorldEntry
from src.overworld.farming.walker import ARRIVED, NEAR_ITEM, Step, Walker
from src.overworld.farming.way_around import WayAround
from src.task.BaseCombatTask import BaseCombatTask, CharDeadException, CharRevivedException
from src.task.WWOneTimeTask import WWOneTimeTask
from src.task.task_icons import task_icon

KIND_LABELS = {"Materials": "material", "Mobs": "mob", "Plants & Ores": "gather", "Chests": "chest"}
KIND_LISTS = {"Materials": "Material", "Mobs": "Mob", "Plants & Ores": "Plant or Ore", "Chests": "Chest"}
COORD_BOX = (0.0, 0.955, 0.25, 1.0)
MAP_ICON_AREA = (0.1, 0.1, 0.9, 0.9)
MAP_ZOOM_SLIDER = (0.943, 0.515)
# Pixels per metre at MAP_ZOOM_SLIDER on a 1080p screen. ponytail: other maps are unmeasured and use the main map's.
MAP_SCALE_1080 = 1.10
MAP_SCALES_1080 = {906: 0.993}
MAP_OPEN_GRACE_SECONDS = 3.0
CLEAR_X = (0.28, 0.85)  # The task banners at the left take clicks.
CLEAR_Y = (0.2, 0.85)
BANNERS_Y = (0.36, 0.85)  # Between these heights the left side of the map is free too.
MAP_CLOSE_PANEL = (0.365, 0.278)
SPARE_PANS = 8
ICON_CLEARANCE = 45.0
MAX_DETOURS = 4  # Clicks on beacons in a row that bring the map no nearer.
MAX_MAP_MISSES = 6
TRAVEL_BUTTON_AREA = (0.66, 0.88, 1.0, 1.0)
NOT_TRAVEL = re.compile("add|remove|添加|删除", re.IGNORECASE)
MAX_BAD_BEACONS = 4
FIRST_READS = 3
MAX_DURATION_SECONDS = 3600.0
UNREADABLE_SECONDS = 15.0
COVERED_SECONDS = 5.0
TURN_AFTER_BLANKS = 4
MAP_OPEN_SECONDS = 15.0
PANEL_SECONDS = 3.0
TRAVEL_TIMEOUT_SECONDS = 60.0
MAP_STAYS_SECONDS = 6.0
ARRIVE_CHECK_SECONDS = 10.0
ARRIVAL_METERS = 60.0
SPRINT_DISTANCE = 15.0
ENGAGE_DISTANCE = 25.0
FIGHT_SECONDS = 90.0  # Real fights with these mobs took up to 66 s.
AVOID_DISTANCE = 40.0
PICK_RADIUS = 3.0
MAX_STEPS = 9
MAX_TAPS = 8
ORE_CLICKS = 3
GAINED_AREA = (0.0, 0.55, 0.2, 0.8)
LOOKS = 6


def _turn(degrees: float) -> float:
    return (degrees % 360.0 + 540.0) % 360.0 - 180.0


def _normalize(text: str) -> str:
    return "".join(text.split()).casefold()


def _prompt_names(entry: WorldEntry) -> tuple[str, ...]:
    return tuple(norm for name in (entry.english, entry.chinese) if (norm := _normalize(name)))


LOCKED = "locked"


class _StopRun(Exception):
    """Internal signal for clean task termination."""


class FarmWorldTask(WWOneTimeTask, BaseCombatTask):
    """Fast travel near a chosen entry, walk to each place, and fight or collect."""

    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.name = "Farm World"
        self.description = "Choose a kind, then what to farm. It travels, fights and collects until you stop it."
        self.icon = task_icon("map")
        self.default_config["Kind"] = "Materials"
        self.config_type["Kind"] = {
            "type": "drop_down",
            "options": list(KIND_LABELS),
            "sub_configs": {label: [key] for label, key in KIND_LISTS.items()},
        }
        entries = WorldCatalog.load().entries
        for label, key in KIND_LISTS.items():
            titles = sorted(entry.title for entry in entries if entry.kind == KIND_LABELS[label])
            self.default_config[key] = titles[0]
            self.config_type[key] = {"type": "drop_down", "options": titles}
        self._page_choice: tuple[str, int, int] | None = None
        self._hud_at = 0.0
        self._map_scale = MAP_SCALE_1080
        self._fight_at = 0.0
        self._esc_at = 0.0
        self._won_at: Place | None = None
        self._open_map: tuple[map_view.MapView, list[tuple[float, float]]] | None = None
        self._avoid: list[Place] = []
        self._map_misses = 0  # Clicks on bare ground in a row that did not move the map.
        self._walking_w = False
        self._sprinting = False

    def validate_config(self, key, value):
        if key == "Kind" and value not in KIND_LABELS:
            return f"Kind must be one of {', '.join(KIND_LABELS)}."

    def choose(self, title: str, kind: str, map_id: int, stops: int) -> None:
        """What the Farming page picked. The map and the number of places are for the next run only."""
        label = next(label for label, value in KIND_LABELS.items() if value == kind)
        self.config["Kind"] = label
        self.config[KIND_LISTS[label]] = title
        self._page_choice = title, map_id, stops

    def _map_and_stops(self, title: str) -> tuple[int, float]:
        """Map 0 is detected from the coordinates."""
        choice, self._page_choice = self._page_choice, None
        return choice[1:] if choice and choice[0] == title else (0, math.inf)

    def run(self):
        label = self.config["Kind"]
        kind = KIND_LABELS[label]
        target = self.config[KIND_LISTS[label]]
        map_id, stops = self._map_and_stops(target)

        done = empty = unreached = 0
        self._avoid = []
        self._open_map = None
        self._map_misses = 0
        self._walking_w = False
        self._sprinting = False
        catalog = WorldCatalog.load()
        entry = catalog.find(target, kind=kind)
        if entry is None:
            self._report(f"Target not found: {target}", kind, done, empty, unreached)
            self.log_error(f"Target not found: {target}")
            return
        if kind == "material":
            kind = "mob"  # From here on it is a mob with more places.
        if map_id != 0 and map_id not in entry.places:
            self._report(f"{entry.title} has no places on map {map_id}", kind, done, empty, unreached)
            self.log_error(f"{entry.title} has no places on map {map_id}")
            return

        names = _prompt_names(entry)
        deadline = time.monotonic() + MAX_DURATION_SECONDS
        self._hud_at = time.monotonic()
        self._report("Starting", kind, done, empty, unreached)

        try:
            WWOneTimeTask.run(self)
            if not self.wait_in_team_and_world(time_out=10, raise_if_not_found=False, esc=True):
                message = "Not in the open world; close every menu and start again"
                self._report(message, kind, done, empty, unreached)
                # Notifying also saves a screenshot of what was in the way.
                self.log_error(message, notify=True)
                return
            if not self._take_team_character():
                message = "Switch to a team character and start again"
                self._report(message, kind, done, empty, unreached)
                self.log_error(message, notify=True)
                return
            self._hud_at = time.monotonic()
            known = self._known_places(catalog, entry, map_id)
            located = self._locate(known, deadline)
            if located is None:
                return
            here, height, readings = located
            if map_id == 0:
                map_id = catalog.likely_map(readings[-1], next(iter(entry.places)))
                if map_id not in entry.places:
                    maps = " or ".join(catalog.maps[other] for other in entry.places)
                    message = f"{entry.title} is not on this map ({catalog.maps[map_id]}). Travel to {maps} and start again"
                    self._report(message, kind, done, empty, unreached)
                    self.log_error(message)
                    return
                known = self._known_places(catalog, entry, map_id)
                here = coordinates.first(readings[-(FIRST_READS + 2):], known) or here

            self.log_info(f"on map {map_id} at {here.x},{here.y},{height}")
            too_far = f"Could not get to {entry.title} from here. Fast travel to a beacon near it yourself and start again"
            self._map_scale = MAP_SCALES_1080.get(map_id, MAP_SCALE_1080)
            beacons = list(catalog.beacons.get(map_id, ()))
            radius = planner.CAMP_RADIUS if kind == "mob" else 0.0
            remaining = planner.camps(entry.places[map_id], radius)
            walker = Walker(WayAround())
            bad_beacons = 0

            # Only a place that gave something counts; the time limit ends a run through empty ones.
            while done < stops:
                self._check_stop(deadline)
                leg = planner.next_leg(here, remaining, beacons)
                if self._open_map and (leg is None or leg.beacon is None):
                    self._open_map = None
                    self._close_map()
                if leg is None:
                    tried = done + empty + unreached
                    self._report("No reachable places left" if tried else too_far, kind, done, empty, unreached)
                    break
                if leg.beacon is not None:
                    self._report("Fast travelling", kind, done, empty, unreached)
                    arrived = self._travel(leg.beacon, here, beacons, deadline)
                    if arrived == LOCKED:
                        # The bare map looks the same, when the map did not follow the clicks.
                        self.log_info(f"locked or unseen beacon {leg.beacon.x},{leg.beacon.y}")
                        beacons.remove(leg.beacon)
                        continue
                    if arrived is None:
                        beacons.remove(leg.beacon)
                        bad_beacons += 1
                        if bad_beacons >= MAX_BAD_BEACONS:
                            tried = done + empty + unreached
                            self._report("Too many failed beacons; stopped" if tried else too_far, kind, done, empty, unreached)
                            break
                        located = self._locate(known, deadline)
                        if located is None:
                            break
                        here, height, _ = located
                        continue
                    bad_beacons = 0
                    here, height = arrived
                    self._hud_at = time.monotonic()

                self._report(f"Walking to {entry.title}", kind, done, empty, unreached)
                status = self._walk(walker, here, height, leg.camp, kind, names, known, deadline)
                here, height = walker.here, walker.height
                if status == "give_up":
                    unreached += 1
                    remaining.remove(leg.camp)
                    self._report("Could not reach place", kind, done, empty, unreached)
                    continue

                if kind == "mob":
                    self._report(f"Clearing {entry.title}", kind, done, empty, unreached)
                    outcome = self._clear_camp(walker.here, deadline, in_combat=status == "combat")
                else:
                    self._report(f"Collecting {entry.title}", kind, done, empty, unreached)
                    outcome = self._collect_camp(entry, names, walker, leg.camp, known, deadline, status == "prompt")
                    here, height = walker.here, walker.height
                self.log_info(f"{outcome}: place {leg.camp.x},{leg.camp.y}, stood at {here.x},{here.y},{height}")
                remaining.remove(leg.camp)
                if outcome in ("cleared", "collected"):
                    done += 1
                elif outcome == "empty":
                    empty += 1
                else:
                    unreached += 1
                self._report(f"Finished place ({outcome})", kind, done, empty, unreached)
                if outcome == "cleared" and done < stops:
                    located = self._locate(known, deadline)
                    if located is None:
                        break
                    here, height, _ = located

            if done >= stops:
                self._report(f"Reached {stops} places", kind, done, empty, unreached)
        except CharDeadException as exc:
            self._release_inputs()
            if not isinstance(exc, CharRevivedException):
                self.revive_action()
            self._report("A character was defeated; stopped", kind, done, empty, unreached)
        except TaskDisabledException:
            self._report("Stopped", kind, done, empty, unreached)
        except _StopRun as exc:
            self._report(str(exc), kind, done, empty, unreached)
        finally:
            self._release_inputs()

    def _report(self, action: str, kind: str, done: int, empty: int, unreached: int) -> None:
        self.info_set("Cleared" if kind == "mob" else "Collected", done)
        self.info_set("Empty", empty)
        self.info_set("Not reached", unreached)
        self.info_set("Action", action)

    def _known_places(self, catalog: WorldCatalog, entry: WorldEntry, map_id: int) -> list[Place]:
        if map_id != 0:
            return list(entry.places[map_id]) + list(catalog.beacons.get(map_id, ()))
        places = [place for group in entry.places.values() for place in group]
        beacons = [beacon for group in catalog.beacons.values() for beacon in group]
        return places + beacons

    def _check_stop(self, deadline: float) -> None:
        if not self.enabled:
            raise TaskDisabledException()
        if time.monotonic() >= deadline:
            raise _StopRun("Time limit reached")

    def _check_hud(self, text: str) -> None:
        now = time.monotonic()
        if coordinates.shown(text):
            self._hud_at = now
        elif now - self._hud_at > UNREADABLE_SECONDS:
            raise _StopRun("Coordinates disappeared; stopped")
        elif min(now - self._hud_at, now - self._esc_at) > COVERED_SECONDS and not self.in_team_and_world():
            # The game explains new things in a window over the world, and Esc closes it.
            self._stop_walking()
            self.send_key("esc", after_sleep=2.0)
            self._esc_at = time.monotonic()

    def in_team_and_world(self):
        # The team list is not always recognised, and pressing Esc then opens the menu over the world. Every menu
        # hides the printed coordinates, so they prove the world as well.
        return super().in_team_and_world() or coordinates.shown(self._read_coord_text())

    def _take_team_character(self) -> bool:
        """The robot of the New Federation is no team member: all three slots show their number, and no fight starts."""
        for key in ("1", "2", "3"):
            if self.in_team()[2] < 4:
                return True
            self.send_key(key, after_sleep=1.0)
            self.next_frame()
        return self.in_team()[2] < 4

    def _read_coord_text(self) -> str:
        boxes = sorted(self.ocr(*COORD_BOX) or [], key=lambda box: box.x)
        text = " ".join(str(box.name).strip() for box in boxes if str(box.name).strip())
        if coordinates.parse(text) is None and self.frame is not None:
            return coord_digits.read(self.frame) or text
        return text

    def _read_camera(self) -> float | None:
        frame = self.frame
        if frame is None:
            return None
        box = self.get_box_by_name("box_minimap")
        if box is None:
            return None
        gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY) if frame.ndim == 3 else frame
        return minimap_camera.read_camera(gray, box.center(), box.width / 2.0)

    def _turn_for_reading(self, blanks: int) -> int:
        """Bright ground can hide the coordinates; after a few blank readings another view shows them again."""
        if blanks < TURN_AFTER_BLANKS or not self.in_team_and_world():
            return blanks
        self.send_key("d", down_time=0.12, after_sleep=0.15)
        self.middle_click(down_time=0.1, after_sleep=0.65)
        return 0

    def _locate(self, known: list[Place], deadline: float) -> tuple[Place, int, list[tuple[int, int, int]]] | None:
        readings: list[tuple[int, int, int]] = []
        blanks = 0
        while True:
            self._check_stop(deadline)
            blanks = self._turn_for_reading(blanks)
            self.next_frame()
            text = self._read_coord_text()
            self._check_hud(text)
            parsed = coordinates.parse(text)
            blanks = blanks + 1 if parsed is None else 0
            if parsed is not None:
                readings.append(parsed)
                if len(readings) >= FIRST_READS:
                    place = coordinates.first(readings[-(FIRST_READS + 2):], known)
                    if place is not None:
                        return place, readings[-1][2], readings
            self.sleep(0.2)

    def _find_map_icons(self) -> list[tuple[float, float]]:
        area = self.box_of_screen(*MAP_ICON_AREA)
        icons: list[tuple[float, float]] = []
        for name in ("map_way_point", "map_way_point_big"):
            for box in self.find_feature(name, box=area, threshold=0.6) or []:
                cx, cy = box.center()
                if all(abs(cx - ox) > 20 or abs(cy - oy) > 20 for ox, oy in icons):
                    icons.append((cx, cy))
        return icons

    def _is_locked(self, x: float, y: float) -> bool:
        return map_view.looks_locked(self.frame, x, y)

    def _pan_map(self, x: float, y: float) -> None:
        # The game takes a background drag for a click, but a click on a beacon centres the map there and opens its
        # panel. So does a click on an empty point, on days when the game reacts to one. A second click only closes
        # that panel; without one it would move the map.
        self.click(int(round(x)), int(round(y)), after_sleep=0.8)
        if self.wait_feature("gray_teleport", raise_if_not_found=False, time_out=0.6):
            self.click_relative(*MAP_CLOSE_PANEL, after_sleep=0.8)

    def _stepping_stone(
        self, view: map_view.MapView, here: Place, goal: Place, beacons: list[Place], icons: list[tuple[float, float]]
    ) -> tuple[Place, tuple[float, float]] | None:
        """The visible beacon nearest to ``goal``, with the point to click."""
        for beacon in sorted(beacons, key=goal.distance_to):
            spot = map_view.on_screen(view, here, beacon)
            near = [icon for icon in icons if math.dist(icon, spot) < ICON_CLEARANCE]
            # Icons close together open a list instead.
            if (len(near) == 1 and math.dist(near[0], spot) < ICON_CLEARANCE / 3
                    and not (spot[0] < self.width * CLEAR_X[0] and not BANNERS_Y[0] < spot[1] / self.height < BANNERS_Y[1])
                    and not self._is_locked(*spot)):
                return beacon, near[0]
        return None

    def _close_map(self) -> None:
        self.wait_in_team_and_world(time_out=MAP_OPEN_SECONDS, raise_if_not_found=False, esc=True)
        self._hud_at = time.monotonic()

    def _travel_button(self, time_out: float = PANEL_SECONDS):
        button = self.wait_feature("gray_teleport", raise_if_not_found=False, time_out=time_out)
        # The Add button of the marker panel looks the same.
        if button and any(NOT_TRAVEL.search(str(box.name)) for box in self.ocr(*TRAVEL_BUTTON_AREA) or []):
            return None
        return button

    def _wait_map_open(self, deadline: float) -> bool:
        limit = time.monotonic() + MAP_OPEN_SECONDS
        left_world_at = None
        while time.monotonic() < limit:
            self._check_stop(deadline)
            self.next_frame()
            if self.in_team_and_world():
                left_world_at = None
            else:
                if left_world_at is None:
                    left_world_at = time.monotonic()
                if self._find_map_icons() or time.monotonic() - left_world_at >= MAP_OPEN_GRACE_SECONDS:
                    return True
            self.sleep(0.2)
        return False

    def _travel(
        self, beacon: Place, here: Place, beacons: list[Place], deadline: float
    ) -> tuple[Place, int] | str | None:
        self._check_stop(deadline)
        center = (self.width / 2.0, self.height / 2.0)
        if self._open_map:
            (view, icons), self._open_map = self._open_map, None
        else:
            self.send_key("m", after_sleep=1.0)
            if not self._wait_map_open(deadline):
                self._close_map()
                return None
            self.click_relative(*MAP_ZOOM_SLIDER, after_sleep=0.5)
            self.next_frame()
            guess = map_view.MapView(self._map_scale * self.height / 1080.0, center)
            icons = self._find_map_icons()
            view = (
                map_view.fit(icons, beacons, here, center, guess=guess)
                or map_view.fit(icons, beacons, here, center)
                or guess
            )
        min_x, max_x = self.width * CLEAR_X[0], self.width * CLEAR_X[1]
        min_y, max_y = self.height * CLEAR_Y[0], self.height * CLEAR_Y[1]
        bx, by = map_view.on_screen(view, here, beacon)
        max_pans = SPARE_PANS + math.ceil(
            max(abs(bx - center[0]) / (center[0] - min_x), abs(by - center[1]) / (center[1] - min_y))
        )
        reach, pans, missed = 1.0, 0, False
        stones, detours, nearest = list(beacons), 0, math.inf
        while True:
            self._check_stop(deadline)
            bx, by = map_view.on_screen(view, here, beacon)
            if min_x <= bx <= max_x and min_y <= by <= max_y:
                break
            if pans >= max_pans or missed and self._map_misses >= MAX_MAP_MISSES:
                self._close_map()
                return None
            px, py = max(min_x, min(max_x, bx)), max(min_y, min(max_y, by))
            px, py = center[0] + (px - center[0]) * reach, center[1] + (py - center[1]) * reach
            # Beacons take more and shorter steps, so they are only for a map that ignores clicks on bare ground.
            stone = (missed or self._map_misses > 1) and detours < MAX_DETOURS and self._stepping_stone(
                view, here, beacon, stones, icons)
            if stone:
                stones.remove(stone[0])
                left = stone[0].distance_to(beacon)
                detours = 0 if left < nearest else detours + 1
                nearest = min(nearest, left)
                px, py = stone[1]
            # An icon under the pointer would open its own panel, so step towards the middle until it is clear.
            for _ in range(0 if stone else 6):
                if all(math.dist((px, py), icon) >= ICON_CLEARANCE for icon in icons):
                    break
                px, py = px + (center[0] - px) * 0.12, py + (center[1] - py) * 0.12
            self._pan_map(px, py)
            self.next_frame()
            icons = self._find_map_icons()
            moved = map_view.MapView(view.scale, (view.origin[0] + center[0] - px, view.origin[1] + center[1] - py))
            before, view = view, map_view.fit(icons, beacons, here, center, guess=moved) or moved
            # Something of the game's own lay under that point if the map stayed, so click nearer to the middle.
            missed = not stone and math.dist(before.origin, view.origin) < 5.0
            if missed:
                reach *= 0.7
            if not stone:
                pans += 1
                self._map_misses = self._map_misses + 1 if missed else 0
        if self._is_locked(bx, by):
            # The next beacon is mostly near, and closing the map would cost the whole way over it again.
            self._open_map = view, icons
            return LOCKED
        # The first click may only close a panel that was still open.
        for _ in range(2):
            self.click(int(round(bx)), int(round(by)), after_sleep=0.8)
            travel = self._travel_button()
            pop_up = not travel and self.find_feature("map_way_point", box="map_way_point_pop_up_box")
            if pop_up:
                self.click(pop_up[0], after_sleep=1.0)
                travel = self._travel_button()
            if travel:
                break
        if not travel:
            self._close_map()
            return None
        # Never click any map button other than the teleport button.
        self.click(travel, after_sleep=1.0)
        limit = time.monotonic() + TRAVEL_TIMEOUT_SECONDS
        while not self.wait_in_team_and_world(time_out=MAP_STAYS_SECONDS, raise_if_not_found=False):
            self._check_stop(deadline)
            # A map that is still open is no trip.
            if self._find_map_icons() or time.monotonic() >= limit:
                self._close_map()
                return None
        self._hud_at = time.monotonic()
        return self._verify_arrival(beacon, deadline)

    def _verify_arrival(self, beacon: Place, deadline: float) -> tuple[Place, int] | None:
        limit = time.monotonic() + ARRIVE_CHECK_SECONDS
        blanks = 0
        while time.monotonic() < limit:
            self._check_stop(deadline)
            blanks = self._turn_for_reading(blanks)
            self.next_frame()
            text = self._read_coord_text()
            if coordinates.shown(text):
                self._hud_at = time.monotonic()
            parsed = coordinates.parse(text)
            blanks = blanks + 1 if parsed is None else 0
            if parsed is not None:
                place = coordinates.near(beacon, parsed[0], parsed[1])
                if place.distance_to(beacon) <= ARRIVAL_METERS:
                    return place, parsed[2]
            self.sleep(0.3)
        return None

    def _walk(
        self,
        walker: Walker,
        here: Place,
        height: int,
        camp: Place,
        kind: str,
        names: tuple[str, ...],
        known: list[Place],
        deadline: float,
    ) -> str:
        arrived_radius = ARRIVED if kind == "mob" else PICK_RADIUS
        walker.start(here, height, camp, time.monotonic(), arrived=arrived_radius)
        self._won_at = None
        # A trip or a fight turned the camera since the last walk.
        walker.camera = self._read_camera()
        try:
            while True:
                self._check_stop(deadline)
                self.next_frame()
                text = self._read_coord_text()
                self._check_hud(text)
                camera = self._read_camera()
                now = time.monotonic()
                walker.saw(text, camera, now)
                if kind != "mob" and walker.distance < NEAR_ITEM and self._has_wanted_prompt(names):
                    return "prompt"
                if self._meets_enemy(walker.here):
                    if kind == "mob" and walker.distance <= ENGAGE_DISTANCE:
                        return "combat"
                    self._stop_walking()
                    # A fresh limit after every fight would never end below a cliff with mobs at its foot.
                    time_left = walker.time_left(now)
                    self._fight(walker.here, wait_combat_time=1)
                    located = self._locate(known, deadline)
                    if located is None:
                        return "give_up"
                    walker.start(*located[:2], camp, time.monotonic(), arrived=arrived_radius, limit=time_left)
                    walker.camera = self._read_camera()
                    continue
                step = walker.step(now)
                if step.kind in ("arrived", "give_up"):
                    return step.kind
                self._apply_step(step, walker)
        finally:
            self._stop_walking()

    def _apply_step(self, step: Step, walker: Walker) -> None:
        camera, distance = walker.camera, walker.distance
        if step.kind == "wait":
            self._stop_walking()
            self.sleep(0.2)
            return
        if step.kind == "jump":
            self.send_key(self.key_config.get("Jump Key", "space"), down_time=0.05, after_sleep=0.1)
            return
        if step.kind == "release":
            self._stop_walking()
            self.send_key_down("s")
            try:
                self.sleep(0.3)
            finally:
                self.send_key_up("s")
            return
        can_sprint = distance >= SPRINT_DISTANCE
        if camera is not None:
            turn = _turn(step.heading - camera)
            if abs(turn) > 80.0:
                self._stop_walking()
                # Measured in the game: such a tap turns this far, and the camera takes 0.65 s to follow. Walking
                # before that would go on the old way.
                key, turned = ("s", 150) if abs(turn) > 135.0 else ("d", 70) if turn > 0 else ("a", -70)
                self.send_key(key, down_time=0.12, after_sleep=0.15)
                self.middle_click(down_time=0.1, after_sleep=0.65)
                self.next_frame()
                # The walker doubts sudden turns, but this one was made here.
                seen = self._read_camera()
                walker.camera = _turn(camera + turned if seen is None else seen)
                self._set_walking(True, sprint=False)
            else:
                self._set_walking(True, sprint=can_sprint and abs(turn) <= 45.0)
                # One tap turns up to 45 degrees, so correcting less than half of that would swing to and fro.
                if abs(turn) >= 22.5:
                    adjust, turned = ("d", 25) if turn > 0 else ("a", -25)
                    self.send_key_down(adjust)
                    try:
                        self.sleep(0.1)
                        self.middle_click(down_time=0.1)
                    finally:
                        self.send_key_up(adjust)
                    walker.camera = _turn(camera + turned)
        else:
            self._set_walking(True, sprint=can_sprint)
        if step.seconds > 0:
            self.sleep(step.seconds)

    def _set_walking(self, moving: bool, sprint: bool) -> None:
        want_sprint = moving and sprint
        if not want_sprint and self._sprinting:
            self.mouse_up(key="right")
            self._sprinting = False
        if not moving and self._walking_w:
            self.send_key_up("w")
            self._walking_w = False
        if moving and not self._walking_w:
            self.send_key_down("w")
            self._walking_w = True
        if want_sprint and not self._sprinting:
            self.mouse_down(key="right")
            self._sprinting = True

    def _stop_walking(self) -> None:
        self._set_walking(False, False)

    def _meets_enemy(self, here: Place) -> bool:
        return all(here.distance_to(place) > AVOID_DISTANCE for place in self._avoid) and bool(self.in_combat())

    def on_combat_check(self):
        return time.monotonic() - self._fight_at < FIGHT_SECONDS

    def _fight(self, here: Place, wait_combat_time: int) -> bool:
        """Fight until the mobs are gone; False when they could not be hit, for example deep under water."""
        self._fight_at = time.monotonic()
        self.combat_once(wait_combat_time=wait_combat_time, raise_if_not_found=False, target=False)
        self._hud_at = time.monotonic()
        if self.on_combat_check():
            self._won_at = here
            return True
        self.log_info("The fight does not end; leaving it")
        # The game would lock on to the same mob again right away.
        self._avoid.append(here)
        return False

    def _clear_camp(self, here: Place, deadline: float, in_combat: bool = False) -> str:
        seen = in_combat
        if not seen:
            for look in range(LOOKS):
                self._check_stop(deadline)
                self.next_frame()
                self._check_hud(self._read_coord_text())
                if self._meets_enemy(here):
                    seen = True
                    break
                if look < LOOKS - 1:
                    self.send_key("a", down_time=0.05, after_sleep=0.1)
                    self.center_camera()
        if not seen:
            # Its mobs may have come running and lost already.
            return "cleared" if self._won_at and here.distance_to(self._won_at) <= AVOID_DISTANCE else "empty"
        if not self._fight(here, wait_combat_time=5):
            return "unbeaten"
        # A second echo may lie behind the player, so look around again after each one.
        for _ in range(4):
            self._check_stop(deadline)
            if not self.yolo_find_echo(use_color=False, turn=True)[0]:
                break
        return "cleared"

    def _has_wanted_prompt(self, names: tuple[str, ...], allow_scroll: bool = True) -> bool:
        if not names:
            return False
        for attempt in range(2 if allow_scroll else 1):
            prompt = self.find_one("pick_up_f_hcenter_vcenter", box=self.f_search_box, threshold=0.8)
            if not prompt:
                return False
            # Text starts ~6.2 F-widths right of the F icon; scan 5..19 F-widths across nearby rows.
            text_box = prompt.copy(
                x_offset=prompt.width * 5,
                width_offset=prompt.width * 13,
                y_offset=-prompt.height * 3,
                height_offset=prompt.height * 6,
                name="farm_f_text",
            )
            f_cy = prompt.center()[1]
            other_cy = None
            for box in self.ocr(box=text_box) or []:
                text = _normalize(str(getattr(box, "name", "")))
                if not any(name in text for name in names):
                    continue
                box_cy = box.center()[1]
                if abs(box_cy - f_cy) <= prompt.height:
                    return True
                if other_cy is None:
                    other_cy = box_cy
            if other_cy is None or attempt > 0 or not allow_scroll:
                return False
            self.scroll_relative(0.5, 0.5, 1 if other_cy > f_cy else -1)
            self.sleep(0.2)
            self.next_frame()
        return False

    def _gained(self, names: tuple[str, ...]) -> bool:
        """Whether the game's pick-up list at the left edge shows a wanted name."""
        texts = [_normalize(str(box.name)) for box in self.ocr(*GAINED_AREA) or []]
        return any(name in text for text in texts for name in names)

    def _collect_camp(
        self,
        entry: WorldEntry,
        names: tuple[str, ...],
        walker: Walker,
        camp: Place,
        known: list[Place],
        deadline: float,
        found_prompt: bool,
    ) -> str:
        steps = taps = 0
        pressed = mined = False
        prompt_here = found_prompt
        # The list still shows what the place before gave for a few seconds.
        stale = entry.kind == "gather" and self._gained(names)
        try:
            while True:
                self._check_stop(deadline)
                if not prompt_here:
                    self.next_frame()
                    text = self._read_coord_text()
                    self._check_hud(text)
                    camera = self._read_camera()
                    if coordinates.parse(text) is not None:
                        walker.saw(text, camera, time.monotonic())
                if self._meets_enemy(walker.here):
                    self._stop_walking()
                    self._fight(walker.here, wait_combat_time=1)
                    located = self._locate(known, deadline)
                    if located is not None:
                        walker.start(located[0], located[1], camp, time.monotonic(), arrived=PICK_RADIUS)
                    prompt_here = False
                    continue
                if prompt_here or self._has_wanted_prompt(names):
                    prompt_here = False
                    if taps >= MAX_TAPS:
                        return "unreached"
                    taps += 1
                    pressed = True
                    self.send_key("f", after_sleep=0.5)
                    continue
                if pressed:
                    self.sleep(0.3)
                    self.next_frame()
                    if not self._has_wanted_prompt(names, allow_scroll=False):
                        return "collected"
                    continue
                if steps >= MAX_STEPS:
                    return "collected" if mined else "empty"
                if walker.camera is not None and walker.distance >= 2.0:
                    heading = math.degrees(math.atan2(camp.x - walker.here.x, walker.here.y - camp.y))
                else:
                    heading = _turn((walker.camera or 0.0) + steps * 100.0)
                duration = 0.25 if walker.distance <= PICK_RADIUS else 0.5
                self._apply_step(Step("walk", heading, duration), walker)
                self._stop_walking()
                if entry.kind == "gather":
                    for _ in range(ORE_CLICKS):
                        self.click(key="left", after_sleep=0.25)
                    # Ore has no F prompt: it breaks in stages, and each one goes straight into the bag.
                    self.sleep(0.4)
                    self.next_frame()
                    gained = self._gained(names)
                    stale = stale and gained
                    if mined and not gained:
                        return "collected"
                    mined = gained and not stale
                steps += 1
        finally:
            self._stop_walking()

    def _release_inputs(self) -> None:
        keys = {
            "w", "a", "s", "d", "space",
            self.key_config.get("Jump Key", "space"),
            self.key_config.get("Dodge Key", "lshift"),
            self.key_config.get("Resonance Key", "e"),
            self.key_config.get("Liberation Key", "r"),
            self.key_config.get("Echo Key", "q"),
            self.key_config.get("Tool Key", "t"),
            "1", "2", "3",
        }
        for key in sorted(keys):
            try:
                self.send_key_up(key)
            except Exception as error:
                self.log_error(f"Failed to release key {key}: {error}")
        for button in ("left", "right", "middle"):
            try:
                self.mouse_up(key=button)
            except Exception as error:
                self.log_error(f"Failed to release mouse button {button}: {error}")
