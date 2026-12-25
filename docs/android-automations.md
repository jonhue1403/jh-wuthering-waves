# Android Automations guide

Automations run on the phone alone. A flow is a list of steps that repeats for a set
number of loops. The app reads the screen with the same text recognition models as the
desktop version, without any internet permission.

**Only these have been run in the real mobile game**, on one phone with game version 4.0 in
English: Fast travel, Daily rewards, Map position check, and the fight of Boss echo farm in a Tactical Hologram (won in
19 seconds; that arena has no echo and no Restart button, so those steps are untested). Reading a whole screen takes that phone 1.3
to 3.5 seconds, so choose **Where to look** for steps on busy pages. Start with one loop and watch what happens. Kuro Games can ban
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
3. **Open flows → Set game controls**: pick a control, tap where it is on the image.
   *Joystick pushed fully up* is where your thumb is at full forward tilt.

The phone shows only the two characters who are not fighting, and they move up or down after each
switch. Place *Team slot 1* and *Team slot 2* on the upper portrait and *Team slot 3* on the lower
one; rotations that switch in the order 2, 3, 1 then reach everyone.

*Minimap* belongs on the exact centre of the round map, where the yellow arrow is. Only the map step
needs it.

The app also remembers how each button looks while ready. Set the controls again if you
move them in the game's settings, change your team's icons, or change phone.

## Set up a flow

1. Tap **Add** on a starter, then **Edit** on the new flow.
2. Text steps are already filled in for English and Chinese. If your game words something
   differently, change the text; separate alternatives with `|`.
3. For steps that need an image, show that screen in the game, return, and tap **Select
   image**. Drag a tight box around distinctive text or an icon.
4. When the list shows **Ready to run**, set loops to 1 and tap **Run**.

Stop from the notification, or by leaving the game. The status line shows the current step
and what it reads, which is the quickest way to see why a step is waiting.

## Starters

| Starter | Desktop task | You still set up |
| --- | --- | --- |
| Domain challenge, Tacet Suppression | Forgery, Simulation, Tacet | Controls, the claim button |
| Boss echo farm | Farm Echo | Controls |
| Nightmare nest | Nightmare Nest | Controls, the menu icon |
| Guidebook travel, Fast travel | Fast Travel | The place name |
| Daily rewards, Mail, Battle pass | Daily Task | Menu icons |
| Daily routine | Daily Task | Runs the three above; add your farming flow |
| Merge discarded echoes | Merge Echo | Two buttons |
| Enhance and tune one echo | Enhance Echo | One button, your wanted stats |
| Switch account, Log in | Multi Account | Icons, the account name |
| Auto combat, Auto pick-up, Skip dialogue | Same names | Images |
| Map position check | First part of Farm Map | The minimap |

Domain and Tacet flows read your stamina before every claim and stop when it is too low or
unreadable, so they never reach the offer to refill it.

Guidebook travel works for rows with a **Go** button. A **Challenge** button opens a team page and
starts a fight, so the flow leaves those rows alone.

Not available: overworld hunt and map farming (they need the phone's own minimap), the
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
| Walk to a dropped echo | Looks around, turns and walks to an echo until the given prompt appears |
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
2 seconds. Other map zooms, caves and maps with floors are untested. It is the first part of map farming;
walking a path is not built.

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
