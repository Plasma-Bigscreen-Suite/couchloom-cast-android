# Couchloom Cast for Android

The phone sender for Couchloom Cast. It pairs with a Couchloom Cast TV on the same network. The TV side (the receiver, the TV app) and the wire contract live in [couchloom-cast](https://github.com/Plasma-Bigscreen-Suite/couchloom-cast). You can then:

- share links, photos, videos and music to the TV from the system Sharesheet
- control what is playing
- manage the shared queue
- mirror the screen

It works on GrapheneOS and other Android builds without Google Play services. There is no account, no cloud relay, no Firebase, no Google Cast SDK and no listener that runs in the background. The only background work is a once-a-day check for app updates, which you can turn off ([Updates](#updates)).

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

To use the released app instead, download `couchloom-cast-X.Y.Z.apk` from the [releases](https://github.com/Plasma-Bigscreen-Suite/couchloom-cast-android/releases) and open it on the phone, or `adb install` it. A debug build and a release build are signed with different keys: uninstall one before installing the other.

## Mirroring

**More → Mirror screen → Quality** sets what a mirror aims for, and the app remembers it:

| Quality | Picture, at most | Frames a second |
| --- | --- | --- |
| Automatic | 1280 × 720 | 30 |
| Low latency | 1280 × 720 | 30 |
| Balanced | 1920 × 1080 | 30 |
| High quality | 1920 × 1080 | 60, if the TV says it can |

A portrait screen uses the same limits turned. If the phone has no hardware encoder that keeps up, it sends 720p at 30 instead; while you mirror, the Quality row says what is really used. On a slow or lossy network the app lowers the bitrate first and the picture's size second, and goes back up when the network recovers. **Connection details**, off by default, shows the numbers while you mirror. The app measures its own connection once a second to do this; nothing leaves the two devices.

**Share device audio**, off by default, sends what the phone plays along with the picture (Android 10 and later, and a TV whose receiver supports it). Turning it off or on while you mirror takes effect at once; a session started without it needs a new start. The phone keeps playing too. Apps can opt out of being captured, and calls are never captured: those stay silent on the TV.

The phone and the TV talk to each other directly, with no STUN or TURN server. On separate networks (VLANs), the router must allow UDP between them as well as the TV's TCP port 8771. A VPN on the phone can block it too.

While a mirror is live the app holds Android's low-latency Wi-Fi lock (before Android 10 the high-performance one, on Android 10 to 13 both). Android 14 and later apply it only while the screen is on and Couchloom Cast itself is in front, so it doesn't help while you mirror another app; Android's own Wi-Fi scans can then still cause short pauses.

## Voice

A TV whose receiver offers its assistant takes requests from this phone, spoken or typed, once its owner allows the phone to on the TV. The speech goes straight to the TV over the same pinned connection as everything else, and the assistant there does the rest.

- **The microphone is off until you turn it on**, in the app and in Android. Allowing Android's permission for a mirror's sound does not turn it on.
- **Tap** and speak: the TV hears when you are done, or tap again. **Hold** (0.4 s or longer) and speak: letting go ends it. The phone records from the press on, and what you say before the TV is ready is sent first. If the TV has not answered after 2 s of speech, the request ends and says so.
- **It stops** when you cancel, leave the app or lock the phone, when a call or another app takes the microphone, when a permission is withdrawn, and when the connection breaks. There is no service: nothing listens in the background, and the answer to a question takes another press.
- **A request is never sent twice.** When the connection breaks after you finished speaking, the app says that the TV may have done it.
- **Nothing is kept.** The app writes no sound or text anywhere. For each request the log has one line with times and sizes (`adb logcat -s CouchloomVoice`).
- **Which microphone**: the phone's own, or that of a wired or USB headset. A Bluetooth headset's is not used: its call-like link takes a second or more to start.
- While you speak, other apps' playback pauses. A mirror with device audio goes on; its sound may be silent for that moment.

## Updates

A release build keeps itself up to date from this repository's GitHub releases.

- **When**: about once a day, overnight (first at 03:00, then every 24 hours), only while the phone is idle and the battery isn't low, and by default only on Wi-Fi. Android's job scheduler picks the exact time; the app sets no alarms. **More → App updates → Check for updates** (or **Update now** once a newer version was found) does it at once.
- **What is checked**: the newest release (`releases/latest` of this repository), over HTTPS, without a token. The app never installs an older or the same version (it compares the versionCode from the tag), never an `-unsigned` APK, and only an APK whose SHA-256 matches the release's `SHA256SUMS` and that Android reads as this app, signed with the same certificate as the app you have. Anything else is refused with a message on the App updates screen.
- **Never in the middle of something**: an update replaces the running app, so it waits while you mirror the screen or send a file, and an automatic update also waits while the app is open or its media controls are showing.
- **Silent or not**: Android asks you to confirm an update the first time, because the app you installed by hand did not come from this app. Android 12 and later then install later updates silently, once Couchloom Cast is the app that installed it (the permission `UPDATE_PACKAGES_WITHOUT_USER_ACTION`). On older Android, and whenever Android wants a confirmation, you get a notification (or, after **Update now**, the system's confirm screen right away).
- **One-time step**: the first update needs **Install unknown apps** allowed for Couchloom Cast. The App updates screen shows **Allow installs from this app**, which opens that Android setting (Settings → Apps → Special app access → Install unknown apps → Couchloom Cast → Allow from this source). Without it nothing is installed.
- **Turning it off**: More → App updates → **Automatic updates** off. Nothing runs in the background then; the button still checks when you tap it. **Only on Wi-Fi** off lets the daily check use mobile data.
- **Privacy**: the requests go only to `api.github.com`, `github.com` and GitHub's release download hosts (`objects.githubusercontent.com`, `release-assets.githubusercontent.com`; any other redirect is stopped). They carry no account, no token, no cookie and no device or user identifier; the user agent is the same for every phone (`CouchloomCast-Android-Updater`). GitHub sees the phone's IP address like for any download, and allows 60 anonymous API requests an hour per address; when that is used up the app waits for the next day. The downloaded APK is kept in the app's private storage only until Android has it, and deleted after every attempt.
- **Debug builds** never update themselves; their App updates screen says so.

### Verify a download

Every release is signed with the same key. Before installing an APK you downloaded yourself, check it:

```sh
sha256sum -c SHA256SUMS            # in the folder with the APK and SHA256SUMS
apksigner verify --print-certs couchloom-cast-X.Y.Z.apk
```

The signer's certificate SHA-256 digest must be:

```
7f1cddf2e14e4abf900f72d1e5251d67c1a1511256930cad35cc810827147ff9
```

(CN=Couchloom Cast, RSA 4096; read from the v0.1.1 release with `apksigner verify --print-certs`. CI prints it in the job summary of every release build.) v0.1.0 was published unsigned and cannot be updated to; install v0.1.1 or later by hand once.

## Sharing links to the TV

In any app with a Share button (IMDb, Spotify, Netflix, YouTube, a browser), tap **Share**, then **Cast to TV**. Each paired TV also shows up in the top row of the Sharesheet as a Direct Share target, so you can pick the TV in the same tap.

### Quick share

With **Quick share** on (*More → Sharing*, on by default), a link that needs no choice goes to the TV in that one tap. A small sheet opens over the app you shared from and follows the cast on the TV, for example *Opening in Stremio TV…* and then *Opened in Stremio TV.* It counts as done only when the TV says so: a cast the TV accepted can still fail, and then the sheet says why. The sheet closes by itself 8 s after the TV confirms; anything else stays until you close it. Meanwhile you can:

- **Undo**: cancels the request if the TV hasn't opened it yet, or stops it on the TV if it is playing and the player can stop. If it is already open and can't be stopped, the sheet says so and offers the remote.
- **Change**: cancels a request the TV is still holding and opens the full preview, where you can pick another player or action, or one of the matches the TV offers next to a search.

If music plays but its app could not open, the sheet says so, and **Try opening it again** opens the app without playing anything twice. If the answer from the TV gets lost, the phone asks the TV what became of the cast; it never sends one again by itself. If the TV doesn’t know the cast you can try again; the retry has the same id, so the TV can’t open it twice, and if the TV then can’t confirm it the sheet says so instead of offering another try.

A link goes straight to the TV only when all of these are true. Otherwise nothing is sent, and Couchloom Cast opens its preview or the sheet gives the reason:

1. Quick share is on and the share holds exactly one link.
2. The TV is known: the Direct Share TV you tapped, your only paired TV, or the **Default TV for sharing** (shown under *Sharing* when two or more TVs are paired; *Ask each time* opens the TV list instead). The TV must not need pairing again. If the TV you named is off or no longer paired, the cast never goes to another one.
3. The TV answers within 6 s.
4. The TV's resolver found exactly one title, without a problem and without asking to confirm a title match, and has a default player for it. A search that the TV puts first also counts: the TV shows it in Couchside and nothing plays until someone picks a result.
5. Your device is allowed to start it: the first of the TV's offered actions that your interrupt level allows (*Play now* if allowed, else *Ask on TV*). Guests and devices the TV blocks always get the preview.

When no app on the TV can open the title now, the sheet gives the TV’s reason (for example *Stremio TV is installed but cannot be controlled*); **Change** still lets you add it to the queue for an app that is only not answering. When the TV reports a problem but offers candidates (for example several titles with the same name), the preview lists them as choices; picking one sends it.

### Links that come with a picture

IMDb, Spotify, YouTube and others often attach a logo, poster or cover to the link they share. Couchloom Cast decides from the whole share, not from its type:

- A link that names something to play on a service it knows, with one small picture that isn't from your gallery or camera: the link opens on the TV and the picture is ignored.
- Photos, videos and audio, also with some web address in the caption: the files are sent.
- Anything unclear, such as your own photo together with an IMDb link: the sheet asks, **Open the link** or **Send the picture**.
- Only a picture from one of these apps: the sheet says there was no link. The picture is sent only if you ask for it.

Shares with photos, videos or music files still open the app.

### Supported links

The phone keeps the first link in the shared text, removes trailing punctuation, rewrites `spotify:` URIs to `open.spotify.com` and drops tracking parameters (`utm_*`, `fbclid`, `gclid`, `dclid`, `msclkid`, `mc_cid`, `mc_eid`, `igshid`, `igsh`, `si`, `ref_`, `trackId`, `trkid`, `tctx`, `_branch_match_id`, `_branch_referrer`). It reads `EXTRA_TEXT`, then `EXTRA_SUBJECT`, then `EXTRA_TITLE`. What the TV does with the link (from the contract's `share/payloads.json`):

| Links from | On the TV |
| --- | --- |
| IMDb title pages (`imdb.com`, `m.imdb.com`, `imdb.to`) | The title's page in Stremio TV. IMDb person pages are refused with a message. |
| Netflix, Disney+, Prime Video, Amazon Video, Apple TV, Max, Hulu, JustWatch, Rotten Tomatoes | The title's page in Stremio TV. |
| TMDB, Trakt, Letterboxd (and `boxd.it`) | The title in Stremio TV when the page names its IMDb id, else a title search offered as a choice. |
| Spotify (links, `spotify.link`, `spotify:` URIs, tracks, albums, playlists, episodes, shows), Apple Music, Tidal, Deezer, YouTube Music | Played through Music Assistant and Couchside, when Music Assistant has that service. |
| YouTube (`youtube.com`, `youtu.be`, with start time) | VacuumTube. |
| Apple Podcasts episodes, Pocket Casts, Overcast | The episode's audio in the video player. |
| Apple Podcasts shows, RSS feeds | The latest episodes, offered as a choice. |
| Twitch (channels, videos, clips), Vimeo | The stream in the TV's video player. When the TV finds none (offline channel, sign-in, a site change), the page in the TV's web browser, with the reason as a note; playback isn't checked there. |
| Any other web page | The page in the TV's web browser; playback isn't checked. |

Text without a link is refused on the phone with a message, and nothing is sent.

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

The same settings can come from the environment variables `SIGNING_STORE_FILE`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS` and `SIGNING_KEY_PASSWORD`, which is how CI's release build passes them. With neither, the release build is left unsigned (`app-release-unsigned.apk`). A keystore without the other three settings, or the other settings without a keystore, fails the build instead of quietly producing an unsigned APK. Release APKs carry APK Signature Scheme v2 and v3 signatures (v3 allows rotating the key later); no v1 JAR signature, which Android 7 and later don't need.

The version comes from `VERSION_NAME` and `VERSION_CODE` in the environment; a local build is `0.0.0-dev` with version code 1.

### Releases from CI

Every push to `main` that passes CI is released as `vX.Y.Z` (`.github/workflows/ci.yml`), with `versionCode = major * 1000000 + minor * 1000 + patch`. The release is signed when the repository has the four Actions secrets `SIGNING_KEYSTORE_BASE64` (the keystore file, base64), `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS` and `SIGNING_KEY_PASSWORD`, and carries `couchloom-cast-X.Y.Z.apk`. Without any of them the release carries `couchloom-cast-X.Y.Z-unsigned.apk`; Android will not install it until you sign it yourself:

```sh
zipalign -p -f 4 couchloom-cast-X.Y.Z-unsigned.apk aligned.apk
apksigner sign --ks /path/to/your-release.jks --out couchloom-cast-X.Y.Z.apk aligned.apk
```

Setting only some of the four secrets fails the release build. Keep using the same key: Android refuses an update signed with another one, and so does the in-app updater.

After the build, CI runs `apksigner verify --print-certs` on the APK. A signed build fails unless the APK verifies with a v2 or v3 signature, from exactly one certificate, that is not an Android debug certificate; an unsigned build fails if its APK is named like a signed one or carries a signature. The certificate's SHA-256 goes into the job summary ([Verify a download](#verify-a-download)). The release APK is built only for a release from main, alongside the tests, and is published only after they pass; pull requests run the tests and lint but do not build it.

## Tests

```sh
./gradlew :app:testDebugUnitTest :app:coverageReport    # every level, with the combined coverage report
./gradlew :app:testDebugUnitTest -Pcouchloom.testLevel=unit         # or component, or integration
```

The tests run on the JVM in three levels, each in its own directory under `app/src/test/`:

- **unit**: pure Kotlin. Link and start-time parsing (`t=734`, `start=`, `12m14s`), share intent validation and every case of the contract's share payloads, the quick share rules, the pairing QR, code entry and pairing state machine, SPKI pin checks, command reconciliation after a lost connection, queue conflicts, and the snapshot and event reducer.
- **component**: one part with its framework, under Robolectric or with real local sockets. Every screen and the navigation, the app controller, the pinned client and events socket against a local TLS server, the Activity's shares, pickers and permissions, the quick share sheet and its Activity, Direct Share targets, discovery, the Keystore token sealer, the media session, mirroring, QR scanning, file transfer, and the updater (its flow with faked platform edges, the release client against a local server, PackageManager signing info, PackageInstaller sessions, notifications and the WorkManager job).
- **integration**: the network stack and the app controller against a receiver on loopback that speaks the contract's JSON over real TLS and WebSocket: pair, cast, quick share and undo, reconnect and reconcile, queue conflict, file transfer, mirror signalling and revocation; and the updater against a local stand-in for GitHub's release API and downloads.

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
screens, copied from couchloom-cast's `design/`). P25–P27 (the quick share sheet, the preview's
choices and the default TV for sharing), P28 and P29 (mirroring quality and connection details) are
recorded too; they have no design reference yet. CI renders the screens on every run (into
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
| `RECORD_AUDIO` | For two separate things, each off until you turn it on. **Share device audio** while mirroring: Android requires it to capture what the phone plays (Android 10 and later) and asks when you start mirroring with the switch on. That is never the microphone; denied, the TV shows the picture without audio. **Talking to the TV's assistant**: the microphone, only from the press of its button to the end of what you say ([Voice](#voice)). Denied: you can still type. |
| `POST_NOTIFICATIONS` | Those two notifications, and the update notifications (an update waits for your confirmation, or for installs from this app to be allowed). Asked for on Android 13 and later right before mirroring starts. If it is denied, those notifications do not appear, but the app keeps working; App updates shows the same state. |
| `REQUEST_INSTALL_PACKAGES` | Install a verified update from this app's GitHub releases ([Updates](#updates)). Android also needs you to allow **Install unknown apps** for Couchloom Cast once. |
| `UPDATE_PACKAGES_WITHOUT_USER_ACTION` | Android 12 and later: install those updates without asking each time, once Couchloom Cast installed itself. |

The app does not request location, contacts, storage or accessibility access. Photos and files come through the system photo picker or document picker, which grants access only to the items you choose.

## How it talks to the TV

- **Discovery**: `NsdManager` browses `_couchloom-cast._tcp` only while the *Find a TV* screen is open. You can also enter an address or scan the QR code.
- **Identity**: every connection is TLS, pinned to the SHA-256 of the TV's public key (SPKI). The pin comes from the QR code or from the fingerprint you confirm on screen. If the TV's key ever changes, the app stops and asks you to pair again. It never trusts the new key silently.
- **Tokens**: the device token from pairing is encrypted with an AES-GCM key held in Android Keystore. App backup and device transfer are turned off.
- **Commands**: each cast gets a stable `command_id`. After a dropped connection the app asks the TV what happened before it sends anything again. It never redirects a cast to a different TV without your choice.
- **Live state**: one WebSocket on `/api/v1/events` while the app is in use. It is closed 15 s after the app leaves the foreground.

See couchloom-cast's `protocol/CONTRACT.md` for the wire format.

## Contract fixtures

The tests decode the contract's sample messages from `contract/fixtures/` (and `responses/`): a copy of couchloom-cast's `protocol/fixtures`. `contract/STAMP` records the contract version, protocol number and couchloom-cast commit it came from, and `contract/SHA256SUMS` lists every file's checksum. `ContractCopyTest` fails if the copy and the manifest disagree or if a fixture claims another protocol number than the stamp (and the app's `PROTOCOL_VERSION`). To refresh the copy after the contract changes:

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
| `app/src/main/java/…/mirror/audio` | What the phone plays, as a stereo Opus track of the same WebRTC session. libwebrtc can only open the microphone, so `PlaybackRecordTransform` in `app/build.gradle.kts` points its recorder at the playback capture instead. |
| `app/src/main/java/…/voice` | Requests to the TV's assistant: the microphone, one turn at a time, and its socket. Shares nothing with `mirror/audio` (`VoiceSeparationTest`). |
| `app/src/main/java/…/transfer` | Chunked local file transfer. |
| `app/src/main/java/…/qr` | CameraX and ZXing QR scanning. |
| `app/src/main/java/…/update` | Self-update: GitHub release check, checksum and signer verification, PackageInstaller session, daily WorkManager job. |
| `docs/COVERAGE.md` | Test levels, the coverage gate and its exclusions. |
| `docs/DEVICE-CHECKS.md` | Behaviour that only a real phone can confirm, with the manual check for each. |
| `docs/screens/` | Recorded phone screens (`-Proborazzi.test.record=true`) and `compare/` sheets against the references. |
| `docs/SCREENS.md` | Screen ID → composable, fixture and test, and the remaining differences. |
| `tools/compare_screens.py` | Builds the side-by-side comparison sheets. |
| `tools/refresh-contract.sh` | Refreshes `contract/` from a couchloom-cast checkout. |
| `tools/check_codeql_fingerprints.py` | CI check that workflow edits don't bring back dismissed CodeQL alerts ([CI notes](#ci-notes)). |
| `contract/` | The stamped copy of the contract fixtures the tests decode. |
| `design/` | Sample pictures the screens render (`Artwork/`) and the design references (`Phone/`). |

## CI notes

CI uses the owner's shared workflows at `shreyasajj/ci/...@latest` on purpose. CodeQL reports each of those references as `actions/unpinned-tag`; those alerts are dismissed as "won't fix". GitHub recognises a dismissed alert by a hash of the first 100 non-blank characters from its `uses:` line on, so editing that line or the lines right after it brings the alert back as a new one (and the CodeQL fix PRs workflow opens a new issue for it). CI's lint job runs `tools/check_codeql_fingerprints.py`, which fails such an edit and names the line; the known hashes are in `.github/codeql-dismissed-fingerprints.txt`.

CodeQL analyses only the workflows for now: CodeQL 2.27.7 supports Kotlin up to 2.4.2x, and the app uses Kotlin 2.5.0 (`.github/workflows/codeql.yml`).
