# Bed Sync

An Android remote for two Richmat adjustable beds, such as SVEN & SON bases with the GGRM / HJH89
handset. It keeps track of a left and a right bed, controls either one or both at once, and can sync
them so that moving one bed moves the other.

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

When a command is meant for both beds, both must be connected, or nothing moves. This keeps synced
beds level. If one bed drops out during a move, both stop.

Sync copies commands sent from this app. The handheld remote talks to the bed directly, and the bed
does not report those moves over Bluetooth, so they cannot be copied.

## Build

```console
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk
./gradlew testDebugUnitTest # logic tests, plus screenshots of the screens in app/build/screenshots
```

Needs JDK 17 or later and the Android SDK (platform 35); set `ANDROID_HOME` or `local.properties`.
The screenshot tests download Robolectric's Android runtime on first use; pass
`-ProbolectricDeps=<dir>` to run them offline from jars already in `<dir>`.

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
  ui/                        Compose screens
app/src/test/                controller and protocol tests, screenshot tests
```
