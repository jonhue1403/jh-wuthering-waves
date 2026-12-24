# Android Automations guide

Automations run on the phone alone. A flow is a list of steps that repeats for a set
number of loops. Nothing here has been verified in the real game: start with one loop
and watch what happens. Kuro Games can ban accounts that use automation.

## Set up once

1. Install the APK, enable **JH WuWa touch control** in Accessibility, turn the phone to
   landscape, then tap **Start screen capture** and choose **Entire screen**.
2. Open the game with your battle controls visible, then return to the app.
3. **Open flows → Set game controls**: pick a control, tap where it is on the image.
   *Joystick pushed fully up* is where your thumb is at full forward tilt.

Set the controls again if you move them in the game's settings or change phone.

## Set up a flow

1. Tap **Add** on a starter, then **Edit** on the new flow.
2. For each image step, show that screen in the game, return, and tap **Select image**.
   Drag a tight box around distinctive text or an icon. Tap steps touch the box centre.
3. An image taught for a "repeat until seen" step is also used for a tap step right after it.
4. When the list shows **Ready to run**, set loops to 1 and tap **Run**.

Stop from the notification, or by leaving the game. The status line shows the current step
and, for images, how well the screen matches. If a visible button never reaches its needed
percentage, select it again with less background, or lower the percentage slightly.

## Starters and the desktop tasks they follow

| Starter | Desktop task | Not covered on the phone |
| --- | --- | --- |
| Domain challenge | Tacet, Forgery, Simulation | Teleporting there, reading stamina, recovery after death |
| Boss echo farm | Farm Echo | Teleporting, finding a dropped echo by its look |
| Daily rewards | Daily Task (reward claiming) | Choosing and farming the day's activities, mail, battle pass |
| Auto pick-up | Auto Pick | White list and black list |
| Skip dialogue | Skip Dialog | |
| Auto combat | Auto Combat | Reading cooldowns and energy, per-character logic |

Not available on the phone: Nightmare Nest, multi-account, echo merge/enhance/change,
Garden, cultivation, overworld hunt, map farming and fast travel. They need text
recognition, navigation or detection models that the app does not have.

## Step types

| Step | What it does |
| --- | --- |
| Tap when seen | Waits for the image in three fresh frames, taps it once, waits for it to go |
| Wait until seen | Waits for the image |
| Repeat controls until seen | Repeats a rotation (fighting, walking) until the image appears |
| Run controls once | Runs a rotation once |
| Pause | Waits |

When an image is not seen in time the flow stops, unless the step is set to continue.
An image is never tapped twice in one step, so a slow game cannot confirm a purchase twice.

## Rotations

Separate actions with commas:

```text
attack*4, skill, char2, wait 300, hold attack 700, move forward 1500
```

- Controls: `attack skill liberation echo dodge jump char1 char2 char3 interact lock`
- `name*4` presses up to 20 times, `hold name 700` holds up to 750 ms
- `move forward|back|left|right 1500` and `wait 300` take up to 10000 ms

## Backup

**Export flows** saves flows, images and control positions to a file. Export before
reinstalling: an APK signed by another machine requires uninstalling the old one, which
deletes local data. Images only fit the screen size they were captured on.
