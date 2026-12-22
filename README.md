# Couchloom Cast for Android

The phone sender for Couchloom Cast. It pairs with a Couchloom Cast TV on the same network. The TV side (the receiver, the TV app) and the wire contract live in [couchloom-cast](https://github.com/Plasma-Bigscreen-Suite/couchloom-cast). You can then:

- share links, photos, videos and music to the TV from the system Sharesheet
- control what is playing
- manage the shared queue
- mirror the screen

It works on GrapheneOS and other Android builds without Google Play services. There is no account, no cloud relay, no Firebase, no Google Cast SDK and no listener that runs in the background.

- Application id: `io.github.plasmabigscreensuite.couchloomcast`
- minSdk 26, targetSdk 37
- Kotlin with Jetpack Compose and Material 3

## Build

You need JDK 17 or newer and the Android SDK with:

- `platforms;android-37.2`
- `build-tools;37.0.0`
- `platform-tools`

Put the SDK path in `local.properties` (`sdk.dir=…`), which git ignores, or set `ANDROID_HOME`.

```sh
./gradlew :app:assembleDebug
# app/build/outputs/apk/debug/app-debug.apk
```

The Gradle wrapper version and its checksum are pinned in `gradle/wrapper/gradle-wrapper.properties`. Library versions are pinned in `gradle/libs.versions.toml`.

The APK ships native WebRTC code for `arm64-v8a` (phones) and `x86_64` (emulators) only.

## Install

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On GrapheneOS, install it like any other app. Play services are neither needed nor used.

## Release signing

No signing key is committed and none ever should be. Release builds are signed with the owner's own keystore. Locally, pass it through Gradle properties, kept in `~/.gradle/gradle.properties` or on the command line, never in this repository:

```properties
couchloom.release.storeFile=/path/to/your-release.jks
couchloom.release.storePassword=…
couchloom.release.keyAlias=couchloom-cast
couchloom.release.keyPassword=…
```

```sh
./gradlew :app:assembleRelease
apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```

The same settings can come from the environment variables `SIGNING_STORE_FILE`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS` and `SIGNING_KEY_PASSWORD`, which is how CI's release build passes them. With neither, the release build is left unsigned (`app-release-unsigned.apk`).

The version comes from `VERSION_NAME` and `VERSION_CODE` in the environment; a local build is `0.0.0-dev` with version code 1.

### Releases from CI

Every push to `main` that passes CI is released as `vX.Y.Z` (`.github/workflows/ci.yml`), with `versionCode = major * 1000000 + minor * 1000 + patch`. The release is signed when the repository has the four Actions secrets `SIGNING_KEYSTORE_BASE64` (the keystore file, base64), `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS` and `SIGNING_KEY_PASSWORD`, and carries `couchloom-cast-X.Y.Z.apk`. Without any of them the release carries `couchloom-cast-X.Y.Z-unsigned.apk`; Android will not install it until you sign it yourself:

```sh
zipalign -p -f 4 couchloom-cast-X.Y.Z-unsigned.apk aligned.apk
apksigner sign --ks /path/to/your-release.jks --out couchloom-cast-X.Y.Z.apk aligned.apk
```

Setting only some of the four secrets fails the release build. Keep using the same key: Android refuses an update signed with another one.

## Tests

```sh
./gradlew :app:testDebugUnitTest :app:coverageReport    # every level, with the combined coverage report
./gradlew :app:testDebugUnitTest -Pcouchloom.testLevel=unit         # or component, or integration
```

The tests run on the JVM in three levels, each in its own directory under `app/src/test/`:

- **unit**: pure Kotlin. Link and start-time parsing (`t=734`, `start=`, `12m14s`), share intent validation, the pairing QR, code entry and pairing state machine, SPKI pin checks, command reconciliation after a lost connection, queue conflicts, and the snapshot and event reducer.
- **component**: one part with its framework, under Robolectric or with real local sockets. Every screen and the navigation, the app controller, the pinned client and events socket against a local TLS server, the Activity's shares, pickers and permissions, discovery, the Keystore token sealer, the media session, mirroring, QR scanning and file transfer.
- **integration**: the network stack and the app controller against a receiver on loopback that speaks the contract's JSON over real TLS and WebSocket: pair, cast, reconnect and reconcile, queue conflict, file transfer, mirror signalling and revocation.

CI gates the combined line coverage of the three at 100%. `docs/COVERAGE.md` describes the levels and lists the few files left out (code that needs a real camera or libwebrtc) with the reason for each.

The network tests use a local TLS server with its own certificate, so pin checks run against a real handshake. No test uses the machine's session bus, display, home directory or services.

Screenshot tests render every phone screen from `contract/fixtures` and `design/Artwork` at 390×844 dp, 3x. They use Robolectric with native graphics and Roborazzi:

```sh
./gradlew :app:testDebugUnitTest --tests '*ScreenshotTest*' -Proborazzi.test.record=true
# writes docs/screens/Pxx-*.png
uv run --no-project --with pillow python tools/compare_screens.py
# writes docs/screens/compare/Pxx-*.png: reference left, app right
```

The recorded screens for P01, P02, P04, P05, P08–P15, P17–P19 and P21–P23 are committed in
`docs/screens/`, with comparison sheets against `design/Phone/` (the design references for those
screens, copied from couchloom-cast's `design/`). CI renders the screens on every run (into
`app/build/ci-screens`, kept with the run) but does not compare pixels: Robolectric's native
graphics renders slightly differently on macOS and Linux (0.3–1.9% of each screen's pixels). `docs/SCREENS.md` maps each
screen ID to its composable, fixture and test, and lists the remaining differences from the
references.

Robolectric downloads its Android runtime jars (API 29, 33 and 34) the first time. To run offline, point it at a folder that already holds the matching `android-all-instrumented-*` jars:

```sh
-Pcouchloom.robolectricDir=/path/to/folder
```

## Permissions

| Permission | Why |
| --- | --- |
| `INTERNET` | Talk to the TV over HTTPS on your local network (port 8771). |
| `ACCESS_NETWORK_STATE` | Know when Wi-Fi drops so a cast is never silently retried on another network. |
| `ACCESS_LOCAL_NETWORK` | Android 17 and later: find and reach TVs on the local network. Asked for only when you search for a TV. On GrapheneOS, the *Network* permission must also be allowed. |
| `CAMERA` | Scan the pairing QR code on the TV. It is decoded on the phone with ZXing; no image leaves the phone. Optional: you can type the code instead. |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Show TV playback controls on the lock screen and in the notification shade while something you cast is playing. It stops when playback ends, when you turn off *Media controls*, or after the app has been idle. |
| `FOREGROUND_SERVICE_MEDIA_PROJECTION` | Screen mirroring. Android asks for consent every time, and a notification with **Stop** stays up while mirroring. |
| `POST_NOTIFICATIONS` | Those two notifications. Asked for on Android 13 and later right before mirroring starts. If it is denied, the media-controls notification does not appear, but the app keeps working. |

The app does not request location, contacts, storage or accessibility access. Photos and files come through the system photo picker or document picker, which grants access only to the items you choose.

## How it talks to the TV

- **Discovery**: `NsdManager` browses `_couchloom-cast._tcp` only while the *Find a TV* screen is open. You can also enter an address or scan the QR code.
- **Identity**: every connection is TLS, pinned to the SHA-256 of the TV's public key (SPKI). The pin comes from the QR code or from the fingerprint you confirm on screen. If the TV's key ever changes, the app stops and asks you to pair again. It never trusts the new key silently.
- **Tokens**: the device token from pairing is encrypted with an AES-GCM key held in Android Keystore. App backup and device transfer are turned off.
- **Commands**: each cast gets a stable `command_id`. After a dropped connection the app asks the TV what happened before it sends anything again. It never redirects a cast to a different TV without your choice.
- **Live state**: one WebSocket on `/api/v1/events` while the app is in use. It is closed 15 s after the app leaves the foreground.

See couchloom-cast's `protocol/CONTRACT.md` for the wire format.

## Contract fixtures

The tests decode the contract's sample messages from `contract/fixtures/` (and `responses/`): a copy of couchloom-cast's `protocol/fixtures`. `contract/STAMP` records the contract version, protocol number and couchloom-cast commit it came from, and `contract/SHA256SUMS` lists every file's checksum. `ContractCopyTest` fails if the copy and the manifest disagree or if a fixture claims another protocol number than the stamp (and the app's `PROTOCOL_VERSION`). To refresh it after the contract changes:

```sh
sh tools/refresh-contract.sh ../couchloom-cast   # path to a couchloom-cast checkout
./gradlew :app:testDebugUnitTest
```

## GrapheneOS notes

- Allow the **Network** permission when asked. Without it, discovery and connections fail with a message that says so.
- On Android 17, also allow **Local network access**.
- Wi-Fi networks with client isolation (many guest networks) block TV discovery. Use the TV's address or put both devices on the same main network.
- Sandboxed Google Play is not needed. The app ships no Google libraries that would look for it.

## Layout

| Path | Contents |
| --- | --- |
| `app/src/main/java/…/core` | Pure Kotlin: wire models, links, pairing, commands, queue, reducer. |
| `app/src/main/java/…/net` | Pinned OkHttp client, REST calls, events socket, discovery. |
| `app/src/main/java/…/store` | Paired TVs and Keystore-sealed tokens. |
| `app/src/main/java/…/ui` | Compose theme, components, screens and navigation. |
| `app/src/main/java/…/media` | Media3 session that mirrors TV playback onto the phone's controls. |
| `app/src/main/java/…/mirror` | MediaProjection plus WebRTC screen mirroring. |
| `app/src/main/java/…/transfer` | Chunked local file transfer. |
| `app/src/main/java/…/qr` | CameraX and ZXing QR scanning. |
| `docs/COVERAGE.md` | Test levels, the coverage gate and its exclusions. |
| `docs/DEVICE-CHECKS.md` | Behaviour that only a real phone can confirm, with the manual check for each. |
| `docs/screens/` | Recorded phone screens (`-Proborazzi.test.record=true`) and `compare/` sheets against the references. |
| `docs/SCREENS.md` | Screen ID → composable, fixture and test, and the remaining differences. |
| `tools/compare_screens.py` | Builds the side-by-side comparison sheets. |
| `tools/refresh-contract.sh` | Refreshes `contract/` from a couchloom-cast checkout. |
| `contract/` | The stamped copy of the contract fixtures the tests decode. |
| `design/` | Sample pictures the screens render (`Artwork/`) and the design references (`Phone/`). |
