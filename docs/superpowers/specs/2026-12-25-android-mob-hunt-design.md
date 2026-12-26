# Android mob hunt: design

Goal: pick a mob from a list; the app fast travels close to it, walks there, fights, picks up the
echo, and goes on to the next place. Approved in chat on 2026-12-25 ("With fast travel").

## Measured on the phone (Infinix X6873, 2720x1224, game 4.0.0, English)

| Fact | Value |
| --- | --- |
| The game prints `x,y,z date time` bottom left, in metres | digits right in every saved world shot; a minus sign is sometimes lost |
| Kuro's public map uses the same x and y, in centimetres | beacons land on the game's icons |
| Full map scale at the default zoom | 1.70 px per metre, player at 50.1% / 49.5% |
| Map drag, 700 ms | moves the map 1:1 within 3%; quicker drags overshoot by 30% |
| Open sea on the map | shows nothing to measure a drag by; six 15 km trips ended exact sideways and 78 to 240 px off up or down |
| Fast travel | lands within 10 m of the beacon in 4 to 8 s, and heals the team |
| Stick up with an unturned camera | -y; stick right: +x |
| Enemy health bars | solid RGB 207,75,60 under a level label; own bar turns 197,43,41 when low |

## Parts

- `tools/build_world.py` writes `assets/world.txt` and the pictures from Kuro's map and `world_names.json`.
- `WorldCatalog` reads it: maps, beacons, mobs, plants, ores, chests, places. `HuntPlanner` groups places into camps and picks
  the next one by estimated time, on foot or through a beacon.
- `PlayerCoordinates` turns the printed text into a position. `HealthBars` finds enemies and low health.
  `MapShift` measures how far the full map really moved. Over the sea the usual length of a drag is used instead, and when
  the tap then misses the beacon (the game offers a custom marker), the runner closes that panel and taps a little above
  and below.
- `HuntRunner` is an `AutomationRunner` like `FlowRunner`: locate, travel, walk, look, fight, loot.
- `FarmActivity` lists them with pictures for one map, with a search box, and starts the hunt.
- Collecting is the same runner with a `prompt`: at each place it steps around until a button with the item's name
  shows, taps it, and counts the place once the button is gone.
  Map points are a few metres off, so it already looks for the button on the last ten metres. Ores show no button until
  they are broken, so it also swings the weapon. Enemies far away are left alone.
- `ShellActivity` is the frame of all main pages, after the desktop window: session and one main button on top, menu
  on the left, list and details beside it.

## Safety

- Taps **Fast Travel** only on a Resonance Beacon or Nexus panel. Spends nothing.
- Low health: switch character; if the team stays low, travel to a beacon, which heals.
- Stops when the coordinates cannot be read for 15 s, when the map will not open, or after an hour.
- A place that cannot be reached is skipped and counted in the result.

## Not covered

Lower floors, caves, travelling between maps, gliding and climbing routes, party wipes (the hunt just stops).
