# Bed Sync

An Android remote for two Richmat adjustable beds, such as SVEN & SON bases with the GGRM / HJH89
handset. It keeps track of a left and a right bed, controls either one or both at once, and can sync
them so that moving one bed moves the other. It can also listen for snoring through the night, move
the snorer's bed when it hears it, and keep a record of each night.

## Install

1. Copy `app-release.apk` to the phone and open it. Allow installing from that source if Android
   asks.
2. Close the SVEN & SON app: a bed accepts one phone at a time.
3. Open Bed Sync, allow Bluetooth ("Nearby devices"), tap **Beds**, and choose the left and the
   right bed. Beds usually appear with a name that starts with a remote code such as `QRRM`.

Android 8.0 or later with Bluetooth Low Energy is required.

## Use

- **Left / Both / Right** picks the bed the buttons control.
- **Sync beds** copies every command to the other bed at the same moment. With Left selected, the
  right bed copies the left one. Sync stays on until you turn it off.
- **Move**: hold an arrow to move, let go to stop.
- **Positions**: tap to go there. Hold for 3 seconds to save the bed's current position into
  Zero G, Anti-snore or Memory.
- **STOP** stops both beds, whatever is selected.

A command goes to all its beds or to none, so synced beds stay level. A button pressed while a bed
is still connecting shows a spinner and runs as soon as the bed is ready, for up to 10 seconds; let
go of a move first and it never starts. A bed that can't be reached is refused at once, with the
reason. If one bed drops out during a move, both stop.

## Quick controls

Move the beds without opening the app, even from the lock screen:

- **Quick Settings tiles**: Flat, Zero G, Anti-snore, Memory, Light and Stop. Each shows which
  beds it moves.
- **Home-screen widget**: Flat, Zero G, Light and STOP, with a line saying which beds they move
  and how the last press went.

They move the beds the remote has selected, with Sync as it is set, and go to all those beds or to
none. Stop stops both, and never waits: a bed that is connected stops at once, and the other as
soon as it connects. Add them from **Beds > Quick controls** (the widget on Android 8 and later,
tiles on Android 13 and later), or from the launcher's widget list and the Quick Settings editor.

Each press connects to the beds, sends the action, and lets go of them about 8 seconds after the
last press, so a STOP right after still lands quickly. Android needs a short foreground service for
that; when it finishes within 10 seconds, Android 12 and later show no notification.

Sync copies commands sent from this app. The handheld remote talks to the bed directly, and the bed
does not report those moves over Bluetooth, so they cannot be copied.

## Snore response

Tap the moon at the top of the remote. Choose the bed to move and what to do, then tap
**Start listening** at bedtime and leave the phone near the bed, charging. Bed Sync listens until
you tap **Stop**, with a notification while it does; the screen can be off.

- **Move this bed**: one phone can't tell who is snoring, so you choose. Only this bed moves, even
  with Sync on.
- **What to do**: go to the Anti-snore position, or raise the head for a few seconds of motor
  time. A raised head can be lowered again by as much once it has been quiet for a while.
- **Wait after starting** (20 minutes by default), **time between responses** (15 minutes) and
  **most responses a night** (4) keep it from moving the bed too soon or too often. A response that
  fails, for example because the bed is out of reach, is tried again two minutes later.
- **Sensitivity**: higher hears quieter snoring sooner but is easier to fool.

The chosen bed stays connected while listening, so another phone can't connect to it then.

The **snore tracker** below keeps every night: when you listened, each spell of snoring (when, how
long, how many snores, how loud), and every response or failure, with a timeline of the night.

Sound is analysed on the phone as it arrives. It is never recorded, saved or sent anywhere; the
tracker keeps only times and loudness.

### How it hears snoring

1. A sound is a candidate when it is 10 dB louder than the room (14 or 7 dB for Low or High
   sensitivity), lasts a quarter of a second to three seconds, and keeps enough of its energy
   below 2 kHz, which a hiss doesn't.
2. Google's YAMNet sound classifier (in `assets/yamnet.tflite`) listens to the second around the
   candidate's loudest moment. Only a sound it scores as snoring counts.
3. Snoring is confirmed after 4 such sounds (5 or 3) at a steady breathing pace, 2 to 10 seconds
   apart, and of similar length. It ends after 40 quiet seconds.

On recordings of two people snoring, 7 pieces of music, read speech and a spoken word, it heard
both snorers and nothing else. Without the classifier's check, three of the pieces of music and one
of the speech clips were taken for snoring. If the model can't load on a phone, the app says so and
listens with the other rules alone.

## Build

```console
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk
./gradlew testDebugUnitTest # logic tests, plus screenshots of the screens in app/build/screenshots
```

Needs JDK 17 or later and the Android SDK (platform 35); set `ANDROID_HOME` or `local.properties`.
The screenshot tests download Robolectric's Android runtime on first use; pass
`-ProbolectricDeps=<dir>` to run them offline from jars already in `<dir>`.

`-PsnoreRecordings=<dir>` also runs the snore detector on real recordings; see
`SnoreRecordingsTest` for the file layout, including YAMNet's precomputed scores.

The signing key is not in this repository. Put `bedsync-release.jks` and `keystore.properties` in
`signing/` to sign releases with it (see [signing/README.md](signing/README.md)); without them the
release is signed with the local debug key. Android only installs an update over the app when both
are signed with the same key, so a build signed with another key must replace the app instead.

## Releases

Publishing a release on GitHub builds the signed APK and attaches it to the release, with its
SHA-256 checksum ([release.yml](.github/workflows/release.yml)). Tag the release like `v1.1` or
`v1.1.2`: the version the app shows and its version code come from the tag, so each release
installs as an update over the one before.

To create a release without the web form, run **Release APK** from the Actions tab with a tag: the
workflow creates the release once the APK is built.

The workflow signs with the release key, which it reads from two repository secrets (see
[signing/README.md](signing/README.md)). It refuses to publish an APK signed with any other key.

## How it talks to the beds

The protocol is the one the SVEN & SON app (`com.richmat.svenson` 2.0.1) uses:

- Services tried in order: `FEE9` (two variants), Nordic UART, `FFF0`, then `FFE0`, `E0FF` and the
  legacy `8EBD4F76` service.
- A command is `6E 01 00 <code> <sum>`, where `<sum>` is the low byte of the first four bytes.
  Nordic UART takes the bare code. STOP is code `6E`.
- A held button repeats its code every 150 ms (110 ms for TWRM/MLRM names, 170 ms for Nordic 6BRM)
  and is followed by STOP 50 ms after release. One-press buttons are followed by STOP after 150 ms.
- After connecting, WiLinke services get `6E 02 01 00 71`, as the vendor app sends.

| Button | Code | | Button | Code |
|---|---|---|---|---|
| Head up / down | `24` / `25` | | Flat | `31` |
| Feet up / down | `26` / `27` | | Zero G (save) | `45` (`66`) |
| Pillow tilt up / down | `3F` / `40` | | Anti-snore (save) | `46` (`69`) |
| Lumbar up / down | `41` / `42` | | Memory (save) | `2E` (`2B`) |
| Massage head / foot / mode | `4C` / `4E` / `48` | | Light | `3C` |
| Massage timer / all off | `5F` | | 10 / 20 / 30 min | `5F` / `63` / `61` |

The Bluetooth log (Beds, then Bluetooth log) shows every frame sent and received.

## Code

```
app/src/main/java/app/bedsync/
  protocol/Richmat.kt        codes, services, frames and timing
  control/BedController.kt   selection, sync, hold / tap / save, safety; no Android code
  ble/BedLink.kt             one bed's connection: discovery, serialized writes, reconnects
  ble/BedScanner.kt          finding beds
  data/                      saved beds and settings; BedRepository ties it together
  snore/SnoreDetector.kt     hearing snoring in 50 ms frames; no Android code
  snore/SnoreResponder.kt    when to move the bed: start delay, cooldown, nightly limit, lowering
  snore/SnoreLog.kt          the snore tracker's records and file
  snore/SnoreService.kt      the microphone, through the night, in a foreground service
  snore/SnoreMonitor.kt      ties the service, responder, tracker and settings together
  quick/                     Quick Settings tiles, the widget, and the service and runner for their presses
  ui/                        Compose screens
app/src/test/                controller, protocol, snore, quick-action and screenshot tests
```

## Licences

Bed Sync is under the MIT License: see [LICENSE](LICENSE).

It includes work under other licences, which keep them:

- `app/src/main/assets/yamnet.tflite` is Google's YAMNet model, from MediaPipe's model library,
  under the Apache License 2.0. A copy of that licence,
  [`LICENSE-yamnet.txt`](app/src/main/assets/LICENSE-yamnet.txt), sits beside it and ships in the
  APK with it.
- TensorFlow Lite, AndroidX, Jetpack Compose and Kotlin's libraries come from Maven under the
  Apache License 2.0.
