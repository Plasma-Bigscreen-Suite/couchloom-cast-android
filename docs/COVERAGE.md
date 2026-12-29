# Test levels and coverage

CI gates the combined line coverage of the three test levels at 100% (`gates: combined=100` in
`.github/workflows/ci.yml`). The report merges the levels' JaCoCo reports as a union of covered
lines, so a line counts once any level runs it.

## Levels

All three are JVM tests run by `:app:testDebugUnitTest`. `-Pcouchloom.testLevel=<level>` compiles
only that level's directory (plus `app/src/test/support`), so each CI job runs and reports one
level. Without the property every level runs.

| Level | Directory | What it tests |
| --- | --- | --- |
| unit | `app/src/test/unit` | Pure Kotlin with no Android framework: wire models and fixtures, links and start times, share intake (every case of `share/payloads.json`, tracking-parameter removal, a link with its artwork against real files, unclear shares), which links name something to play, the quick share rules and sheet text, the words for every stage of a cast, pairing codes and the pairing state machine, the snapshot reducer, command reconciliation, queue sync, pin checks, UI text helpers, release tags and version codes (never a downgrade), `SHA256SUMS` parsing, the 03:00 schedule, the mirroring quality profiles, frame pacing, bitrate floor and connection details, the update texts and the updater's preferences, and a request to the TV's assistant: every flow of `contract/fixtures/voice/flows` on a virtual clock with a stand-in microphone and socket, tap and hold, the start buffer, each way it stops, conversion of the sound, and that `voice/` and `mirror/` don't know each other. |
| component | `app/src/test/component` | One part with its framework, under Robolectric or with real local sockets: every Compose screen and the navigation graph (`createComposeRule`, clicks, text input, semantics), the screens with a text field while the on-screen keyboard is open, upright and sideways (`KeyboardTest`), the app controller against a scripted receiver API, the pinned OkHttp client and the events socket against a local TLS server, the Activity's share, picker, permission and shortcut handling, the quick share Activity and sheet, shares as IMDb, Spotify, YouTube and gallery apps deliver them (`ShareFromAppsTest`), the quick share flow in the controller (undo, change, timeouts, refusals, a failure after acceptance, missed events, half a success), Direct Share targets, discovery with `ShadowNsdManager`, the Keystore token sealer with a stand-in `AndroidKeyStore` provider, the Media3 session service, the mirroring service with a fake transport (signalling order, failure reasons, rotation on Android 13 and 14, quality, a lossy link, the Wi-Fi lock on every end path), the phone audio of a mirror (permission, switch, teardown; libwebrtc's own Java recorder, as the build rewrites it, reading a playback capture with only its native calls and Android's audio server replaced; the record is released only after that recorder's thread has ended; the output delay measured with a stand-in audio output), the phone's encoder list, the QR pipeline with generated camera frames, the transfer uploader and content reader, the updater (its whole flow with faked release server, PackageManager, PackageInstaller and notifications; the GitHub release client against a local server, including redirects, rate limits and size limits; `AndroidPackageFacts` with Robolectric's signing info, `SessionInstaller` with `ShadowPackageInstaller`, the notifier with `ShadowNotificationManager`, the daily job with WorkManager's test helper), voice (when the microphone may open; the recorder against Android's `AudioRecord` and audio focus with only the audio server replaced, also beside a mirror's capture; the session socket against a local TLS server), the assistant's button and panel in every state, its settings and its way through the app (`VoiceScreensTest`, `AppNavVoiceTest`), and the screenshot test. |
| integration | `app/src/test/integration` | The network stack and the controller end to end against `FakeReceiver`: a receiver on loopback with its own TLS key, the contract's JSON from `contract/fixtures` and a real events WebSocket. In the real Activity on a phone-sized screen, a phone pairs by address and code with the keyboard open (`PairByAddressFlowTest`). There too, a link no app on the TV can open says so on both preview steps (`NoAppForLinkFlowTest`). One phone pairs by QR offer, previews and queues a link, quick shares (one step for a matched title, a question on the TV cancelled by Undo, an unconfirmed match never sent, a choice picked then sent, a failure after the TV accepted, a lost answer looked up without sending again, music whose app is opened again), loses the link mid-cast and reconciles after reconnecting, meets a queue changed on the TV (`stale_revision`), sends a file in chunks, exchanges mirror signals, mirrors to a released receiver that refuses unknown keys and to a new one, agrees on phone audio with it, and is revoked; a stale token and a changed TV key are refused. The updater against a local stand-in for GitHub (latest-release JSON, a download that redirects to its asset host, `SHA256SUMS`): a newer signed release is installed and nothing is left behind; a tampered download, an older release, a rate limit and no network install nothing. A request to the assistant by tap, hold and text, a follow-up, a cancel, a busy TV, a revoked phone, a connection lost before and after the speech ended, an older receiver and a phone that is not allowed (`VoiceFlowTest`). |

```sh
./gradlew :app:testDebugUnitTest :app:coverageReport -Pcouchloom.testLevel=unit
./gradlew :app:testDebugUnitTest :app:coverageReport -Pcouchloom.testLevel=component
./gradlew :app:testDebugUnitTest :app:coverageReport -Pcouchloom.testLevel=integration
./gradlew :app:testDebugUnitTest :app:coverageReport    # all levels: the combined number
```

The report is `app/build/reports/jacoco/coverageReport/coverageReport.xml` (HTML next to it).

### Why the integration level uses a fake receiver

The real receiver is a Python daemon in couchloom-cast. Starting it here would tie this
repository's CI to a second language toolchain and to the receiver's own build, and it can't
produce the faults the phone has to survive (a response lost after the TV acted on it, a queue
changed between two moves) on demand. `FakeReceiver` answers with the stamped contract fixtures,
so a contract change shows up as a fixture refresh (`tools/refresh-contract.sh`) and a failing
test here. couchloom-cast's own end-to-end suite runs the real receiver against scripted clients.

## Exclusions

Only code that cannot run off a device is left out, listed in `coverageExcludes` in
`app/build.gradle.kts` with its reason:

| Excluded | Lines | Reason |
| --- | --- | --- |
| `R`, `BuildConfig` | 0 | Generated by the build. |
| `mirror/WebRtcMirrorTransport.kt` | 113 | libwebrtc's native peer connection and encoder load only on an Android device. It only carries the steps of `core/MirrorLink` and the numbers of `core/MirrorQuality` and `core/MirrorRateControl` (tested) to the peer connection; `MirrorService` reaches it through the `MirrorTransport` interface, which the tests fake. |
| `mirror/ProjectionCapturer.kt` | 49 | MediaProjection's virtual display and libwebrtc's texture helper exist only on a device. The sizes it is given come from `MirrorSizing` and `MirrorService`, and which frames it passes on from `core/MirrorPacing` (all tested). |
| `qr/CameraXQrCamera.kt` | 12 | CameraX needs a real camera and its HAL. The scan screen takes frames through `QrCamera`, which the tests feed with generated QR frames. |

That is 174 of 7,160 executable lines (2.4%). The other 6,986 lines are covered.

## Keeping it at 100%

- Every new line needs a test at the level that fits it; a test asserts behaviour, never just runs code.
- Code that cannot run on the JVM goes behind an interface with a small device-only implementation,
  added to `coverageExcludes` with a one-line reason and to the table above.
- Code no path reaches is deleted, not covered.
- Two Kotlin patterns compile to instructions that never run: a `collect` that ends only by
  cancellation inside `launch { }` (use `onEach { }.launchIn(scope)`), and the fallback of an
  exhaustive `when` used as a statement. Write them so no line consists only of that code.
