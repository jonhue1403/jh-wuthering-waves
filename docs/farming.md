# Farming page

Choose **Mobs**, **Plants & ores** or **Chests**, pick a map, search by English or Chinese name, select a row and press **Start**.
The app fast travels to the unlocked beacon nearest to one of its places, walks there, and fights and picks up the
echo, or presses F to collect. It then goes on to the next place.

- The game must be in English or Chinese, and in the open world. The position is read from the coordinates that the
  game prints bottom left, so they must be visible.
- It stops after the chosen number of places, after an hour, when the team is defeated, or when the coordinates are
  gone for 15 seconds. **Stop** releases every key.
- F is pressed only beside the name of the chosen thing. It never spends Waveplates or Astrite.
- Places under the ground and chests that need a puzzle are left out of the list where the map says so. Chests that you
  already opened count as empty.

The list (`assets/farming/`) comes from Kuro's public map and is shared with the Android app. Update both with
`python android/tools/build_world.py`.

## Not yet proven in the game

The parts are tested with real PC screenshots and a simulated world. Before relying on it, check these once with
**Places to visit** set to 1, and watch the screen:

1. A mob close by, without fast travel: does the character walk towards it without circling?
2. A mob near an unlocked beacon: is the right beacon clicked, and does the zoom slider move to the middle?
3. A place far away: does the map follow the drag?
4. A plant, then an ore, then a chest: is F pressed beside the right name?
