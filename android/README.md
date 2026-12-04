# JH WuWa Mobile

The Android app runs English text recognition, screen capture and accessibility gestures on the phone. The English model is bundled in the APK. A PC is needed to build from source. The game and companion can run on the phone after installation.

## Material domain farming

1. Use the English interface in WuWa. Rotate the phone to landscape. On the companion home screen enable **touch control**, then **Start screen capture**, and select **Entire screen**. On Android 16, a force-stop may disconnect touch control. Re-enable the service in Accessibility settings if needed.
2. Choose **Open touch lab → Test domain OCR → Run two OCR trials**. The exercise runs two simulated domains on the phone. A successful run ends with **four attack hits, two claims and four simulated items**. These numbers describe the exercise's expected output.
3. Open **Set up domain farming**. Choose a material from the desktop catalog or type its complete English name. Set the ordinary Waveplates per claim, a total session budget and the maximum number of runs. Start with one run and enough ordinary Waveplates for one claim.
4. Play a domain manually to teach its screens. At each stage show the screen in WuWa, return to the companion using Recents, and open the corresponding **Teach** control. Type the exact English line and drag over the whole line. Choose **Use text area**. For stages with a touch action, mark the button separately before saving. Teach all six cues in the same landscape layout.

| Stage | What to mark |
|---|---|
| Enter domain | The unique domain title and the button that starts the challenge |
| Combat | A persistent combat objective that disappears when combat ends, and the basic attack button |
| Claim reward | The ordinary reward claim label and its button |
| Waveplate cost | The complete text line stating the ordinary cost, such as `Waveplates 40` or `40 Waveplates` |
| Material reward | The selected item and quantity on the same reward line. Use `Presto Helix ×{n}` to accept a positive quantity, or a fixed quantity for an exact match |
| Repeat domain | The repeat label on the reward screen and the button that starts the next run |

5. Return to the entry screen in WuWa, switch back to the companion, then choose **Review and start**. The app will switch back to the game. Keep it visible and unlocked. The Android notification has a stop action.
6. After one run, check the in-game item count and Waveplate balance. A counted run means the app saw the selected reward on the result screen. If you interrupt a claim, reconcile the balance and inventory in the game before clearing the pending claim in the companion.

The combat action uses calibrated basic attacks. A run that needs navigation, dodging or character rotations may require manual play. The current profile expects a readable ordinary-cost line and a reward line with the selected material and quantity alongside a repeat control. Icon-only costs, unsupported result layouts and ambiguous OCR leave the claim or repeat unavailable. The 27 desktop material names are selection suggestions. No live mobile domain has been verified on this branch.

## Try it

1. Install the prototype APK on Android 8.0 or newer.
2. Enable **JH WuWa touch control** in Android Accessibility settings.
3. Rotate the companion to landscape **before** starting capture when testing
   the landscape game. Enable system auto-rotate if needed.
4. Tap **Start screen capture** and choose **Entire screen** in Android's prompt.
5. Open **Touch lab**. Try **Tap**, **Swipe**, **2 fingers**, then **Run 3 visual
   taps**. Check the target counter, movement events and maximum finger count.
6. To test a game button, open the game, show the desired menu, return here, and
   choose **Calibrate from game image**. Drag around its distinctive text/icon.
7. Save the calibration, keep maximum taps at **1**, and run it. Check the result
   in the game before increasing the limit.

Keep the phone unlocked and the target app visible. Opening another app stops a
running routine. Capture stops on lock, screen-off or orientation changes; start
a fresh session afterward. A stop prevents new touches immediately; an already
dispatched gesture can finish within 750 ms.

The selected image must disappear and reappear before a repeat tap. The routine
ends after its tap limit, timeout or an interruption. Successful touch callbacks
are **not** proof that a game reward was collected.

Use **Export session report** to save diagnostic metadata. Images stay in memory;
the report contains no screenshots, credentials or game text. Calibration is
stored locally and bound to its target package and capture dimensions.

## Build and verify

Install JDK 17 and Android SDK platform 35/build-tools 35.0.0. From this directory:

```sh
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

On Windows use `gradlew.bat`. Set `ANDROID_HOME` or your local `local.properties`
to the SDK location. The Gradle wrapper downloads the pinned Gradle 8.11.1
distribution and verifies its checksum.

APK: `app/build/outputs/apk/debug/app-debug.apk`. This is a debug-signed prototype;
builds from different machines may have different signing keys and require
uninstalling an earlier prototype before installation (which clears calibration).
Do not commit signing keys.

The APK and verification reports can be produced with the local Gradle command above.

See [implementation and device checks](../docs/android-prototype.md) for exact
scope, limitations and the remaining physical-device acceptance tests.

The [local verification record](../docs/android-verification-2026-11-03.md) lists
the 62 passing tests, lint warnings, source review and delivered APK checksum.
