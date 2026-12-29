# Farming page

Choose **Materials**, **Mobs**, **Plants & ores** or **Chests**, pick a map, search by English or Chinese name, select a row and press **Start**.
The app fast travels to the unlocked beacon nearest to one of its places, walks there, and fights and picks up the
echo, or presses F to collect. It then goes on to the next place.

- **Materials** lists what mobs drop, such as Exoswarm Core. The row names the mobs that drop it on the chosen map, and the
  task goes to the nearest of them each time. All four grades (LF, MF, HF and FF) drop from the same mobs.
- The chosen map can be another one than you are on. The task then uses the game's **Switch Map**.
- Which mob drops what is in `src/overworld/farming/materials.py`, from the game's data of version 4.0.
- The game must be in English or Chinese, and in the open world. The position is read from the coordinates that the
  game prints bottom left, so they must be visible.
- It stops after the chosen number of cleared or collected places, after an hour, when a character is defeated, or when the
  coordinates are gone for 15 seconds. Empty and unreached places do not count.
- It leaves a fight after 90 seconds, for example with a mob under water that nothing hits. That place counts as not
  reached. **Stop** releases every key.
- Outside fights, F is pressed only to absorb an echo or beside the name of the chosen thing. In a fight, the app's
  usual fight routine may press F for finishing moves. It never spends Waveplates or Astrite.
- Places under the ground and chests that need a puzzle are left out of the list where the map says so. Chests that you
  already opened count as empty.

The list (`assets/farming/`) comes from Kuro's public map and is shared with the Android app. Update both with
`python android/tools/build_world.py`.

## Farm World on the Tasks page

It starts the same task with two choices: the **Kind**, and one thing from the list of that kind. It finds the map from
your coordinates and farms until you stop it, for an hour at most.

Start it anywhere in the open world. When the target is on another map or far away, it presses the game's **Switch
Map**, chooses the region, and clicks through the areas until it recognises the beacon it wants. Something that is on
several maps is farmed on the one you are on, or else on the one with the most places. Where the coordinates of maps
overlap, the task first opens the map and compares the beacons around you.

- This needs the game in English. In other languages, travel near the target yourself first.
- The regions and their beacons are in `src/overworld/farming/regions.py`, checked against screenshots of all nine lists
  from 29 December 2026. A new region of the game has to be added there.
- The Chronorift Metropolis has a single beacon, which is too few to recognise. In the Fabricatorium of the Deep the
  beacons are far apart, so it may not reach all of them.

## Tried in the game

On 26 December 2026, on a 1920x1080 PC client in English, on the Huanglong and Black Shores map:

- Mobs near by and after fast travel were fought, and dropped echoes were absorbed.
- Fast travel reached the right beacon, also 2.3 km away across the sea.
- Berries were picked with F, ore was mined, and chests were opened. Other F prompts beside them were left alone.

Good to know:

- The game must run and be controlled with the same rights. If the game runs as administrator, start the app as
  administrator too.
- The game takes a background drag on its map for a click. The task therefore moves the map by clicking an empty point,
  which centres it there and opens the marker panel, and then closes the panel. It never presses **Add**.
- On 27 December 2026 the map ignored clicks on bare ground, with ok-script 3.0.4 and 3.0.34 alike, so it did not move.
  After two such clicks the task moves the map from beacon to beacon instead. That cannot cross a wide stretch without
  unlocked beacons, such as the sea.
- Ore has no F prompt. It counts when the game's pick-up list at the left edge shows its name.
- The task presses Esc only while it sees neither the team list nor the coordinates. If it cannot get back to the open
  world within 10 seconds, it stops, says so and saves a screenshot.
- Played as the robot of the New Federation, no team slot is active and no fight would start. The task therefore first
  switches back to a team character.
- A grey beacon is locked. The task skips it and moves the open map on to the next one.
- Bright ground can hide the coordinates from OCR. The task then compares the shapes of the digits themselves. If that fails too, it turns the camera until it can read them.
- A place counts as empty when it was already defeated, mined or opened, and also when the thing is out of reach, for
  example on a cliff above.

Not tried yet: the other maps, other screen sizes, the game in Chinese, and starting it from the page's own button.
