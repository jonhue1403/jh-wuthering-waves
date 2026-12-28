# Android Automations guide

Automations run on the phone alone. A flow is a list of steps that repeats for a set
number of loops. The app reads the screen with the same text recognition models as the
desktop version, without any internet permission. **Farming** finds materials, mobs, plants, ores and chests in
the open world and farms them.

**Only these have been run in the real mobile game**, on one phone with game version 4.0 in
English: Farming (see its results below), Fast travel, Mail, Daily rewards, Battle pass, Daily Forgery Challenge, both
nest flows, Leave a challenge, Map position check, and the fight of Boss echo farm in a Tactical Hologram (won in
19 seconds; that arena has no echo and no Restart button, so those steps are untested). Reading a whole screen takes that phone 1.3
to 3.5 seconds and a part of it about half a second, so choose **Where to look** for steps on busy pages. Start with one loop and watch what happens. Kuro Games can ban
accounts that use automation.

The phone needs Android 8 or newer and a 64-bit ARM processor. The APK is about 95 MB
because the recognition models are inside.

## Set up once

1. Install the APK, enable **JH WuWa touch control** in Accessibility, then tap
   **Start screen capture** and choose **Entire screen**. The app stays in landscape like the game.
2. Open the game with your battle controls visible **and every skill ready**, then return
   to the app by tapping its notification. The home and recent-apps screens turn the display
   to portrait on some phones, which ends the capture. Be quick: some
   phones close the game after about 20 seconds in the background.
3. Tap **Controls** in the menu on the left: pick a control, tap where it is on the image.
   *Joystick pushed fully up* is where your thumb is at full forward tilt.

The phone shows only the two characters who are not fighting, and they move up or down after each
switch. Place *Team slot 1* and *Team slot 2* on the upper portrait and *Team slot 3* on the lower
one; rotations that switch in the order 2, 3, 1 then reach everyone.

*Minimap* belongs on the exact centre of the round map, where the yellow arrow is. Farming and the map
step need it.

The app also remembers how each button looks while ready. Set the controls again if you
move them in the game's settings, change your team's icons, or change phone.

## Farming: materials, mobs, plants, ores and chests

1. In the open world, return to the app and open **Farming**. It reads your coordinates from the corner of
   the game, picks the map you are on, and sorts the list by distance.
2. Choose **Materials**, **Mobs**, **Plants & ores** or **Chests**, then tap a picture. Search works in English and Chinese.
   A material, such as *Mech Core*, stands for every mob that drops it, the same ones as in the desktop version.
3. Set how many places to visit and how to fight, tap **Start hunting** or **Start collecting**, and confirm.

The app opens the full map, fast travels to the unlocked beacon closest to a place, walks there, and fights
and picks up the echo, or taps the button with the item's name. Then it goes on to the next place. When it
stops, the line at the top says how many places worked; tap it to read all of it.

It checks every step against the coordinates the game prints, and touches nothing while they are
hidden by a menu or a dialogue. It needs the joystick, *Minimap*, *Normal attack* and your rotation's controls.
If a character runs low on health it switches, then travels to a beacon to heal. It stops after an hour, and it
never spends Waveplates or Astrite.

Limits:

- It cannot see the ground ahead. It walks straight, remembers where it got stuck or fell off a wall, and then tries
  another way around, for about two to three minutes per place. Cliffs are climbed as far as the stamina lasts; a rock
  that hangs over cannot be. A character in a flying form is hard to steer. Places it does not get to are counted as
  *not reached*. Places the map marks as underground or indoors are left out, but not all of them are marked. It does
  not glide or enter caves.
- It reads the camera direction from the lighter wedge on the minimap. That was measured on a 2720x1224 screen; where it
  cannot be read, the direction is learned from walking, which is slower around obstacles.
- A beacon you have not unlocked is skipped. Change maps yourself; it stays on one map.
- Some places start a timed event when you walk in. The app fights back, but a hard one can defeat the team. It then
  stops without touching anything, and the game revives you for free.
- A hot phone reads the screen slowly, which makes everything slower. Recording the screen at the same time makes it worse.
- Over pale grass or sand the game's small coordinates can be unreadable. After 15 seconds the hunt stops, because it cannot
  tell that from a menu. Walk a few steps and start again.
- It stops where the last place was. A mob that stands near can attack your character there, so do not leave the game alone.
- If the hunt stops while the full map is open, close the map before you start again.
- Opened chests do not come back, and the app cannot know which ones you opened, so expect *not there*.
  Chests that players marked as needing a challenge, a quest or a mech are left out.
- Places and pictures come from Kuro Games' public interactive map (December 2026) and belong to them. Rebuild
  them with `python android/tools/build_world.py` after a game update.

Results on one phone (December 2026, game version 4.0, English):

| Tried | Result |
| --- | --- |
| Boomie Zoomie, 3 places with fast travel | 2 cleared, 1 not reached (inside a building) |
| Boomie Zoomie from 15 km away, across the sea | first misses of the beacon led to a fix, then it arrived and cleared 1; the run then stood still looking for the echo, which is also fixed |
| Boomie Zoomie, two more runs in rocky country | 0 cleared, 3 not reached (rock walls and water); both ended early because the coordinates were not followed or not readable |
| Thundstaff Outcast, 1 place | 1 cleared |
| Vanguard Junrock, 10 places with fast travel | 5 cleared, 2 empty, 3 not reached; 2 echoes picked up, in 12 and 4 seconds |
| The same again, minutes later | 2 cleared, 6 empty, 2 not reached |
| The same with the way around obstacles | 1 cleared, 9 empty, none not reached; most mobs had not come back yet. The first 3 places were reached on foot, 2 of them missed before. At the other 7 a character was in a flying form, which made it easier |
| Three more starts, ended early | one ended when a level 120 elite next to a place defeated the team, two were stopped by hand. On foot, a place behind overhanging rock was reached in 1 of 3 tries; the others on the way were all reached |
| Pilgrim's Shell and Devotee's Flesh, 3 places each | none cleared: cliffs, a temple with several floors, sewers |
| Butterfruit, 3 places | 3 collected |
| Luminous Calendula, 3 places | 2 places counted (3 plants picked), then stopped by a bug that is now fixed |
| Stone Rose, 3 places with fast travel | 3 collected |
| Amber Halite (an ore) | broken and picked up, then the run was stopped during an attack |
| Exoswarm Core (material), 3 places | 2 cleared, 1 empty, a drop seen |
| Mech Core (material) | 2 fights won, 1 not reached, then stopped by hand; 4 cores seen |
| Warborn Core (material), three runs | 4 cleared, 5 empty; the third run ended early because the position could not be read |
| Basic Supply Chest, two trips | none opened: places in town buildings, or the chest was gone |

Now and then the player is mistaken for a dropped echo. The app then looks around for about 20 seconds and goes on.

Not seen working on a phone: opening a chest, and the portrait layout.

## Set up a flow

1. On **Tasks**, choose a starter and tap **Add**, then **Edit**.
2. Text steps are already filled in for English and Chinese. If your game words something
   differently, change the text; separate alternatives with `|`.
3. For steps that need an image, show that screen in the game, return, and tap **Select
   image**. Drag a tight box around distinctive text or an icon.
4. When the flow shows **Ready to run**, set loops to 1 and tap **Run**.

Stop from the notification, or by leaving the game. The status line shows the current step
and what it reads, which is the quickest way to see why a step is waiting.

## Starters

| Starter | Desktop task | You still set up |
| --- | --- | --- |
| Domain challenge, Tacet Suppression | Forgery, Simulation, Tacet | Controls |
| Daily Forgery Challenge | Daily Task, *Which to Farm* | Controls, menu icons, the name of your Forgery |
| Forgery until the stamina is used | The fights of the row above | Controls; start it inside the challenge |
| Tacet Discord nests, Nightmare nests | Daily Task, *Auto Farm all Nightmare Nest* | Controls, menu icons |
| Leave a challenge | | The door icon |
| Boss echo farm | Farm Echo | Controls |
| Guidebook travel, Fast travel | Fast Travel | The place name |
| Daily rewards, Mail, Battle pass | Daily Task | Menu icons |
| Daily routine | Daily Task | Runs mail, Forgery, both kinds of nests, daily rewards and battle pass |
| Merge discarded echoes | Merge Echo | Two buttons |
| Enhance and tune one echo | Enhance Echo | One button, your wanted stats |
| Switch account, Log in | Multi Account | Icons, the account name |
| Auto combat, Auto pick-up, Skip dialogue | Same names | Images |
| Map position check | First part of Farm Map | The minimap |

Daily Forgery Challenge opens the list with **Go** on the Waveplates row of the Guidebook's Activity page, so it only
works until you have spent 180 Waveplates that day. It then repeats the fight, claiming twice at a time, until fewer than
40 Waveplates are left. To farm another Forgery, change the row's name in its step 6. The nests cost no Waveplates.
Each takes 4 to 6 minutes, so all of them take about an hour; remove those two steps from Daily routine for a short one.
The nightmare bosses below the Nightmare nests are left out.

When a routine ends, its message names every part that stopped early and why. *Untouched nest: time limit reached* only
means that no nest was left. Do not touch the phone meanwhile: your finger gets in the way of the app's.

Domain, Forgery and Tacet flows read your stamina before every claim and stop when it is too low or
unreadable, so they never reach the offer to refill it.

Guidebook travel works for rows with a **Go** button. A **Challenge** button opens a team page and
starts a fight, so that flow leaves those rows alone. The nest flows are the opposite: they use **Challenge** and skip
nests that only have **Go**.

Not available as flows: overworld hunt and map farming (use **Farming**), the
weekly Garden (icons only), cultivation planning, changing an echo's main stat, reviving
after death, and combat that reacts to energy or forte gauges.

## Step types

| Step | What it does |
| --- | --- |
| Tap text | Finds words, taps them once, waits for them to go. *On the same row as* picks a row in a list |
| Wait for text | Waits for words |
| Repeat controls until text | Fights or walks until words appear |
| Check a number | Reads the number next to a text, such as `/240`, and continues only from a minimum |
| Count matching texts | Continues when enough of the listed words are visible, such as echo stats |
| Walk to the reward marker | After a won fight, follows the game's chest marker until the given prompt appears |
| Walk to a dropped echo | Looks around and walks straight to an echo until the given prompt appears |
| Find my position on the map | Opens the full map, learns its zoom, closes it, then follows your position on it until the time limit. It only looks: it does not walk or fight |
| Tap when seen, Wait until seen, Repeat controls until seen | The same with a taught image |
| Run controls once, Pause | |
| Run another flow | Runs a saved flow as one step |

Words must make up at least half of a line, so `Confirm` finds the button and not a sentence
about confirming. Start with `*` to accept any line containing them.

When something is not found in time the flow stops, unless the step is set to continue. It
can then also skip the steps that depend on it. Nothing is ever tapped twice in one step.

### Finding your position

The step compares the minimap with one picture of the full map, so it knows your position only while
you stay inside that picture. On screenshots from one phone, taken at five places in two areas, it was
within 15 of 2,720 pixels each time and refused every wrong place. In the real game on that phone the
step found the position in all 31 looks during three short walks, and its moves agreed with the game's own
coordinates to about one map pixel (2.5 m). Learning the map took 18 seconds, then each look took about
2 seconds. Other map zooms, caves and maps with floors are untested. Farming
uses the printed coordinates instead.

## Rotations

```text
attack*4, skill?, char2, wait 300, hold attack 700, move forward 1500, look right 20
```

- Controls: `attack skill liberation echo dodge jump char1 char2 char3 interact lock`
- `skill?` presses only while the button looks as it did when you set the controls. Icons differ
  per character, so use it only in rotations that never switch
- `name*4` presses up to 20 times, `hold name 700` holds up to 750 ms
- `move forward|back|left|right 1500` and `wait 300` take up to 10000 ms
- `look left|right|up|down 20` turns the camera, `scroll down 30` or `scroll down 30 at 25`
  moves a list; numbers are percent of the screen

**Build from team** writes a rotation for up to three characters, condensed from the desktop
combat code. Characters that depend on gauges are only roughly represented, among them
Camellya, Carlotta, Cartethyia, Douling, Hiyuki, Hsin, Iuno, Jinhsi, Lily, Lucilla, Mornye,
Phoebe, Qingxiao, Roccia, Rover, Suisui and Zani. Tune those by hand.

## Backup

**Export flows** saves flows, images and control positions to a file. Export before
reinstalling: an APK signed by another machine requires uninstalling the old one, which
deletes local data. Images and controls only fit the screen size they were captured on.

## Check your phone from a PC

With USB debugging on and the phone plugged in, run this from the repository root:

```sh
python android/tools/phone_check.py --apk jh-wuwa-mobile-0.3.0.apk
```

It checks the phone, installs the app and captures the game screens you confirm. The result,
`phone-check/report.txt`, lists the recognised words and app errors without any images. It can
contain names shown on screen, such as your player name or UID.
