# Phone screens

Every phone screen the Android app implements is rendered by
`app/src/test/component/io/github/plasmabigscreensuite/couchloomcast/screens/ScreenshotTest.kt` at
390 × 844 dp, 3x (1170 × 2532 px), the size of the references in `design/Phone/`. The tests use
Robolectric native graphics and Roborazzi, and take their data from `contract/fixtures/` and
pictures from `design/Artwork/`.

```sh
./gradlew :app:testDebugUnitTest --tests '*ScreenshotTest*' -Proborazzi.test.record=true
uv run --no-project --with pillow python tools/compare_screens.py
```

The first command writes `docs/screens/Pxx-*.png` and `Uxx-*.png`. The second writes side-by-side sheets to
`docs/screens/compare/Pxx-*.png`, with the reference on the left and the app on the right. Pass
screen IDs (`… compare_screens.py P05 P09`) to rebuild only some of them.

## Screen map

Source paths are relative to `app/src/main/java/io/github/plasmabigscreensuite/couchloomcast/ui/`.

| ID | Screen | Composable | Source | Fixture | Test |
| --- | --- | --- | --- | --- | --- |
| P01 | Welcome (in-app equivalent of Android setup) | `WelcomeScreen` | `screens/ConnectScreens.kt` | `design/Artwork/alpine-light.jpg` | `p01Welcome` |
| P02 | Find a TV | `FindTvScreen` | `screens/ConnectScreens.kt` | `household.json` (TV name) | `p02FindTv` |
| P04 | Pairing approval | `PairingWaitScreen` | `screens/ConnectScreens.kt` | `pairing-pending.json` | `p04PairingWait` |
| P05 | Dashboard | `DashboardScreen`, `NowPlayingCard` | `screens/CastScreens.kt` | `household.json` | `p05Dashboard` |
| P08 | Media preview | `PreviewScreen` | `screens/CastScreens.kt` | `household.json` (now playing) | `p08Preview` |
| P09 | Remote | `RemoteScreen`, `VolumePanel` | `screens/ControlScreens.kt` | `household.json` | `p09Remote` |
| P10 | Shared queue | `QueueScreen` | `screens/ControlScreens.kt` | `household.json` | `p10Queue` |
| P11 | Cast history | `HistoryScreen` | `screens/MoreScreens.kt` | `household.json` | `p11History` |
| P12 | Your TVs | `YourTvsScreen` | `screens/MoreScreens.kt` | rows built in the test | `p12YourTvs` |
| P13 | Immich picker | `ImmichPickerScreen` | `screens/MoreScreens.kt` | `photos.json` (photo four selected) | `p13ImmichPicker` |
| P14 | Photo controls | `PhotoControlsScreen` | `screens/ControlScreens.kt` | `photos.json` | `p14PhotoControls` |
| P15 | Local transfer | `TransferScreen` | `screens/MoreScreens.kt` | `household.json` (queued file) | `p15Transfer` |
| P17 | Music controls | `MusicScreen` | `screens/ControlScreens.kt` | `music.json` | `p17Music` |
| P18 | Ready in Stremio | `ReadyInAppScreen` | `screens/CastScreens.kt` | `match.json` | `p18ReadyInStremio` |
| P19 | Screen mirroring | `MirrorScreen` | `screens/MoreScreens.kt` | none | `p19Mirror` |
| P19 | Screen mirroring: phone audio on; not available in this session | `MirrorScreen` | `screens/MoreScreens.kt` | `MirrorAudio.switch` states | `p19MirrorAudioOn`, `p19MirrorAudioUnavailable` |
| P21 | Preferences | `MoreScreen` | `screens/MoreScreens.kt` | none | `p21Preferences` |
| P22 | Offline recovery | `OfflineScreen` | `screens/CastScreens.kt` | `design/Artwork/alpine-light.jpg` | `p22Offline` |
| P23 | Player override | `PlayerOverrideScreen` | `screens/CastScreens.kt` | `household.json` (now playing) | `p23PlayerOverride` |
| P08 | Media preview of a search, with the other matches | `PreviewScreen` (`ChoiceList`) | `screens/CastScreens.kt` | `responses/resolve-music-search.json` | `p08Search` |
| P25 | Quick share sheet (over the app you shared from) | `QuickShareSheet` | `screens/ShareScreens.kt` | `share/payloads.json` (`netflix-title`), `resolve-matched.json` | `p25QuickShare` |
| P25 | Quick share: it failed on the TV | `QuickShareSheet` | `screens/ShareScreens.kt` | `resolve-matched.json` | `p25Failed` |
| P25 | Quick share: the TV didn't answer | `QuickShareSheet` | `screens/ShareScreens.kt` | `resolve-matched.json` | `p25Offline` |
| P25 | Quick share: music plays, its app didn't open | `QuickShareSheet` | `screens/ShareScreens.kt` | built in the test | `p25Partial` |
| P25 | Quick share: the TV hasn't confirmed | `QuickShareSheet` | `screens/ShareScreens.kt` | `resolve-matched.json` | `p25Unconfirmed` |
| P25 | Quick share: the link or the files | `QuickShareSheet` | `screens/ShareScreens.kt` | built in the test | `p25Choice` |
| P25 | Quick share: only a picture was shared | `QuickShareSheet` | `screens/ShareScreens.kt` | built in the test | `p25PictureOnly` |
| P26 | Media preview with choices | `PreviewScreen` (`PreviewChoices`) | `screens/CastScreens.kt` | `resolve-choices.json` | `p26PreviewChoices` |
| P27 | Default TV for sharing | `ShareTvScreen` | `screens/ShareScreens.kt` | rows built in the test | `p27ShareTv` |
| P28 | Mirroring quality | `MirrorQualityScreen` | `screens/MirrorScreens.kt` | none | `p28MirrorQuality` |
| P29 | Connection details while mirroring (the panel on its own) | `MirrorDetailsPanel` | `screens/MirrorScreens.kt` | values built in the test | `p29MirrorDetails` |
| U01 | App updates: up to date | `UpdatesScreen` | `screens/UpdateScreens.kt` | none | `u01UpToDate` |
| U02 | App updates: newer version found | `UpdatesScreen` | `screens/UpdateScreens.kt` | none | `u02Available` |
| U03 | App updates: downloading | `UpdatesScreen` | `screens/UpdateScreens.kt` | none | `u03Downloading` |
| U04 | App updates: waiting for Android's confirmation | `UpdatesScreen` | `screens/UpdateScreens.kt` | none | `u04Confirm` |
| U05 | App updates: installs from this app not allowed yet | `UpdatesScreen` | `screens/UpdateScreens.kt` | none | `u05AllowInstalls` |
| U06 | App updates: an update refused (other signing key) | `UpdatesScreen` | `screens/UpdateScreens.kt` | none | `u06Refused` |
| U07 | App updates: debug build | `UpdatesScreen` | `screens/UpdateScreens.kt` | none | `u07DevelopmentBuild` |
| V01–V12 | Assistant panel over the remote: listening after a tap, held, thinking, answered, asking back, typing, first use, microphone refused, not allowed, busy, connection lost, ready | `VoicePanel` | `screens/VoiceScreens.kt` | states built in the test | `v01Listening` … `v12Idle` |
| V13, V14 | Remote with the assistant's button: usable, and not | `RemoteScreen`, `MicButton` | `screens/ControlScreens.kt`, `components/MicButton.kt` | `household.json` | `v13Remote`, `v14RemoteUnavailable` |
| V15 | Dashboard with the assistant's tile | `DashboardScreen`, `MicTile` | `screens/CastScreens.kt`, `components/MicButton.kt` | `household.json` | `v15Dashboard` |
| V16 | Assistant section of More, and the same without permission | `AssistantSection` | `screens/VoiceScreens.kt` | states built in the test | `v16Settings` |
| V17, V18 | Assistant panel: its button was taken away during a hold; the request took too long to get through | `VoicePanel` | `screens/VoiceScreens.kt` | states built in the test | `v17Interrupted`, `v18TooSlow` |

The V pictures are not kept in `docs/screens/`: the test draws them (CI keeps them with the run, in
`files-component`), and they are shown in the pull request that changes them. P05, P09 and P21 show a
TV without the assistant, where these screens look as they did before it.

The P25 states with a spinner (connecting, opening, checking) have no image, because an endless
animation never lets the capture settle; their texts and buttons are tested in `ShareScreensTest`.

P25–P29 have no reference in `design/Phone/` yet, so `compare_screens.py` has nothing to put
next to them. They reuse the shared pieces below and the P08 and P12 layouts.

Shared pieces (header, title bar, room selector, panels, rows, buttons, slider, bottom bar) are in
`components/Components.kt` and `components/Scaffold.kt`. Colours, type and sizes are in
`theme/Theme.kt`.

Not drawn by the app:

- **P03, P07, P16, P24** belong to the iPhone and browser client in `web/`.
- **P06** (Android share sheet) and **P20** (lock-screen media controls) are system surfaces. The
  app registers a share target and publishes a media session. It never draws a copy of the chooser
  or the lock screen.

## Remaining differences

These are intentional, or come from native controls:

- **Status bar and gesture bar.** The references draw an iOS-style status bar and home indicator.
  The app draws nothing there. Android owns those areas, and the tests reserve 47 dp at the top and
  34 dp at the bottom so the layout lines up.
- **Typeface.** The app uses the platform sans (Roboto), not the reference face. Roboto is a little
  wider and lighter, so sizes are one step below the reference measurements and titles use the
  bold cut. Line breaks can differ by a word.
- **Icons.** Material Symbols stand in for the reference's line icons, for example QR scanner,
  replay, cast and devices. Shapes are close but not identical.
- **Switches** are Material 3 switches, drawn at 84 % so they match the reference's 44 × 26
  proportions. The whole row stays the touch target.
- **Sliders** use the Material slider for gestures and accessibility, with the reference's thin
  track and round thumb drawn under it.
- **P01** is the installed app's own welcome screen. It offers *Find your TV* and *Scan the TV
  code* rather than *Download Android app*, *Use this browser* and *Set up an iPhone*. Those
  belong to the web install page. The build version is shown in the Android card.
- **P05, P11.** The *Recent casts* row and the history list show what `household.json` contains,
  so P05 shows *Italian summer* where the reference shows *Violet Hour*.
- **P21** adds a *Sharing* section (*Quick share*, and *Default TV for sharing* when two or more
  TVs are paired) between *Privacy & controls* and *Help*, so *Help* starts lower than in the
  reference.
- **P05, P09, P21** gain an *Ask* tile, a microphone button beside the TV's name, and an *Assistant*
  section when a TV is connected (V13–V16). With text larger than 130 % the *Ask* tile has a row of its own.
- **P12** adds *Forget this TV* under the room settings.
- **P21** adds *App updates* under *Phone setup & shortcuts* (the section is *Help & updates*), so the
  panel continues below the fold. **U01–U07**, the App updates screen it opens, have no reference;
  they reuse the panel, toggle row, note and pinned-button parts of the other screens.
- **P13** keeps a visible *Show the whole album as a slideshow* action, as the brief requires, so
  the primary button sits higher than in the reference. *Live album* is shown disabled for a
  partial selection.
- **P14** shows the location from `photos.json` (*Riomaggiore*) where the reference shows
  *Vernazza, Italy*.
- **P02** is captured with discovery idle. While searching, a spinner replaces the refresh button.
  The spinner never settles, so it cannot be captured.
- **Pinned actions.** On screens with a footer (P01, P04, P08, P13, P15, P18, P19, P22, P23), the
  primary buttons are pinned above the gesture area so they stay within thumb reach when the
  content scrolls. In the references they sit slightly higher or lower, depending on content height.
