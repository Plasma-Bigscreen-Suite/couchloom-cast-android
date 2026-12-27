# Device checks

Everything below is **untested-on-device**. These behaviours depend on the Android framework, the hardware or a real TV, so the JVM tests cannot prove them.

Each entry gives the exact manual check to run. Record the device, Android/GrapheneOS build and result next to the check when it is done.

Setup for all checks:

- A phone with the debug APK (`adb install -r app/build/outputs/apk/debug/app-debug.apk`).
- A TV running the Couchloom Cast receiver on the same Wi-Fi.
- `adb logcat` open. Confirm that no token, signed URL or file path ever appears in it.

## Install and platform

| # | Behaviour | Status | Manual check |
| --- | --- | --- | --- |
| D01 | Installs and runs without Play services | untested-on-device | On GrapheneOS with **no** sandboxed Play installed, install the APK and open it. Expect the welcome screen and no "Google Play services required" prompt. Then run `adb shell dumpsys package io.github.plasmabigscreensuite.couchloomcast` and confirm there is no `com.google.android.gms` in the uses-library list. |
| D02 | Launcher icon and monochrome icon | untested-on-device | Turn on themed icons (Pixel launcher: Wallpaper & style → Themed icons). Expect the Couchloom mark drawn in the theme colour, not a blank square. |
| D03 | Backup disabled | untested-on-device | `adb shell bmgr backupnow io.github.plasmabigscreensuite.couchloomcast`. Expect it to be skipped or to back up nothing. After a phone-to-phone transfer, expect the new phone to show the welcome screen with no paired TVs. |

## Discovery and pairing

| # | Behaviour | Status | Manual check |
| --- | --- | --- | --- |
| D10 | NSD discovery of `_couchloom-cast._tcp` | untested-on-device | Open **Find a TV**. Within 5 s, expect the TV listed as "Ready to pair". `adb shell dumpsys connectivity` should show NSD active only while that screen is open. Leave the screen and confirm the browse stops. |
| D11 | Android 17 local network permission | untested-on-device | On Android 17, a fresh install, open **Find a TV**. Expect the system *Local network* prompt once. Deny it: expect the "Allow local network access" message with a button that opens app settings. Allow it: discovery works. |
| D12 | GrapheneOS Network permission off | untested-on-device | Revoke **Network** for the app in Settings → Apps. Open **Find a TV**. Expect the message that names the Network permission, not a generic error or a crash. |
| D13 | Guest Wi-Fi with client isolation | untested-on-device | Put the phone on an isolated guest network. Expect "No TVs found" with the guest Wi-Fi hint, and **Enter address** still offered. |
| D14 | QR scan with CameraX and ZXing | untested-on-device | On the TV choose **Pair a phone**, then tap **Scan QR code** on the phone. Expect a camera permission prompt the first time, a live preview, and on success the **Waiting for approval** screen with the code shown on the TV. Also try a dark room and an inverted QR (dark mode on the TV). Turn airplane mode on but keep Wi-Fi: decoding must still work, because it is offline. |
| D15 | Camera denied | untested-on-device | Deny camera. Expect the scan screen to explain this and offer **Enter code instead**, with no crash. |
| D16 | Approval timer and cancel (P04) | untested-on-device | Start pairing and do not approve. Expect the countdown to tick each second. Tap **Cancel**: expect the TV's request to disappear within 2 s. Restart pairing and let it expire: expect "The code expired". |
| D17 | Share before pairing is resumed after approval | untested-on-device | On an unpaired phone, share a YouTube link from a browser to Couchloom Cast. Expect **Find a TV**. Pair and approve on the TV. Expect the Preview for that link to open by itself, exactly once. |
| D18 | Pin change prompts a re-pair | untested-on-device | Pair, then regenerate the TV's identity key on the receiver. Reopen the app. Expect the **TV identity changed** screen, nothing sent, and **Pair again** offered. |
| D19 | Revocation | untested-on-device | On the TV, remove this phone under Phones. Expect the phone to show "Removed this phone" within a few seconds while open, or on the next launch. The token must be deleted: re-pairing must work from scratch. |
| D20 | Keystore token storage | untested-on-device | After pairing, run `adb shell run-as io.github.plasmabigscreensuite.couchloomcast cat shared_prefs/*.xml`. Expect only base64 ciphertext, never the plain token. Clear the app's storage: expect pairing to be needed again. |

## Sharing

| # | Behaviour | Status | Manual check |
| --- | --- | --- | --- |
| D30 | Sharesheet registration (P06) | untested-on-device | Share a link from a browser, one photo from Photos/Gallery, one video, one audio file, and several photos at once. Expect one **Cast to TV** in the Sharesheet each time, and for photos and files the app opening on **Photos and files**. Share a PDF: expect it **not** listed. |
| D31 | Direct Share target for every TV | untested-on-device | Pair two TVs and open the Sharesheet from a browser. Expect one target per TV in the top row, named after the TV, the preferred TV first. Tap the second TV: the quick share sheet opens over the browser and names that TV. Make one TV need pairing again: expect its target to drop to the end. Forget a TV: expect its target gone the next time the Sharesheet opens. |
| D32 | Temporary URI grants | untested-on-device | Share a photo from a gallery app, then force-stop the gallery. Expect the transfer to still read the file within this share. Then reopen an old share from Recents: expect "The file is no longer available" rather than a crash. |
| D33 | Several links in one share | untested-on-device | Share text containing two YouTube links. Expect **Choose a link**, and nothing sent until one is picked. |
| D34 | Pinned shortcuts | untested-on-device | More → Setup help → **Add Remote to home screen**, and the same for **Send link** and **Living Room TV**. Expect the system pin dialog, and each icon opening the right screen. Unpair the TV: expect its room shortcut disabled with an explanation. |
| D35 | Quick share from the IMDb app | untested-on-device | With **Quick share** on and the TV paired, open a film in the IMDb app, tap Share, then **Cast to TV**. Expect a translucent sheet over IMDb (IMDb still visible behind it, no Couchloom Cast app screen), *Opening in Stremio TV…* and then *Opened in Stremio TV.*, and the film's page in Stremio TV, from one tap. The picture IMDb attaches must not open **Photos and files**. The sheet closes by itself about 8 s after *Opened* and IMDb is still there. Then share 20 links one after the other, each after the app was in the background for a while (5, 8, 10, 12 and 20 s, 1 min, 5 min; Android cuts an app's network about 5 s after it leaves the screen): none ends with "didn’t answer. Nothing was sent.", and `adb logcat -s CouchloomMirror` names what broke on the way (`POST resolve: … on a kept connection; trying once more`). |
| D36 | Quick share from Spotify | untested-on-device | Share a track, then a playlist, from the Spotify app. Expect each to start through Music Assistant on the TV from one tap, with no `si=` left in the URL the TV logs. With Music Assistant lacking Spotify, expect *Searching in Couchside.* on the sheet, the search open in Couchside and nothing playing; **Change** shows the search with any match from another service below it, and choosing that one plays it. |
| D37 | Quick share from Netflix, Disney+ and Prime Video | untested-on-device | Share a title from each app. Expect the title's page in Stremio TV, or, when the TV can't confirm the match, the preview with the candidates as choices and nothing sent until you pick one. |
| D38 | Undo | untested-on-device | Set the phone's interrupt level to *Ask on TV*, quick share a YouTube link, and tap **Undo** before answering on the TV: the TV's question disappears and the sheet says *Canceled on TV*. Quick share again with *Play now* and tap **Undo** while it plays: the TV stops (when the player reports *stop*) or the sheet says *Can't undo this one* and **Open remote** opens the Remote. |
| D39 | Change, Cancel and the fallbacks | untested-on-device | Tap **Change** on the sheet: the full app opens on the Preview for the same link and TV. Quick share with the TV switched off: after at most 6 s the sheet says the TV didn't answer and offers **Try again**; nothing is sent, also not to another paired TV. Turn **Quick share** off: the share opens the Preview as before. Share two links: **Choose a link** opens. Rotate the phone and press Back while the sheet is up: it survives rotation and Back closes it. |
| D39a | A link with your own photo | untested-on-device | In a gallery or chat app, share a photo with an IMDb link as its caption. Expect the sheet to ask, and nothing sent before you pick. Try both buttons. Share a photo with an ordinary web address as its caption: expect the photo to be sent without a question. |
| D39b | A failure after the TV accepted | untested-on-device | Share a film and stop Stremio TV while it opens. Expect *Opening…* first, then the reason it failed, and the sheet staying open. |
| D39c | Music without its screen | untested-on-device | With Couchside unable to open, share a Spotify track. Expect *Music is playing, but Couchside could not open.* and **Try opening it again**, which opens Couchside without restarting the track. |
| D39d | Artwork the phone may not read | untested-on-device | On GrapheneOS and on a stock phone, share from IMDb, Spotify, YouTube and YouTube Music with their pictures. Expect the link to open each time. If one of them shares only a picture, expect the sheet to say so; note which app and version. |
| D39e | The default TV is gone | untested-on-device | With two TVs paired, set one as **Default TV for sharing** and forget it. Expect *The TV you chose is no longer paired* under Sharing, and the next share to ask for a TV. |
| D39f | No app that can open it, and a cast the TV can't confirm | untested-on-device | With Stremio TV installed but without its control hook, share a film: expect the TV's reason on the sheet and nothing sent. Close Stremio TV so it is only not answering: **Change**, then **Add to queue** is accepted. Cut the network as you tap **Cast to TV**, restore it, and tap **Try again** if it is offered: the film opens once, never twice. If the app never reports back, expect *hasn't confirmed this* after about a minute, with no **Try again**. With Stremio TV not installed, share a film: *No installed app on this TV can open this*; tap the film: the next screen names the missing app too, not *Phone permissions*. |

## Casting, remote and queue

| # | Behaviour | Status | Manual check |
| --- | --- | --- | --- |
| D40 | Preview then play (P08) | untested-on-device | Share `https://www.youtube.com/watch?v=…&t=734`. Expect the Preview to show "Start at 12:14". Tap **Play now**: the TV starts at 12:14 and the Dashboard shows it playing. |
| D41 | Reconciliation after Wi-Fi drop (P22) | untested-on-device | On the Preview, turn Wi-Fi off and tap **Play now**. Expect **Connection lost** with the cast marked "Not confirmed". Turn Wi-Fi on and tap **Try again**. Expect exactly one playback on the TV, never two, and never on another TV. |
| D42 | Remote keys (P09) | untested-on-device | Use every D-pad, Back, Home and media key. Expect each to act on the TV once per tap, with no key repeat on a long press. |
| D43 | Text entry | untested-on-device | Focus a search field in a TV app that reports text input. Expect the keyboard button enabled. Type and send: text appears on the TV. With no focused field, the button stays disabled. |
| D44 | Power off confirmation | untested-on-device | Tap power while the TV is on. Expect a confirmation dialog. **Cancel** does nothing; **Turn off** puts the TV in standby over CEC. |
| D45 | Volume by mode | untested-on-device | With an absolute-volume TV, drag the slider: expect the TV level to follow. With a relative-only TV (soundbar over CEC): expect only − and + buttons. |
| D46 | Queue drag and accessible move (P10) | untested-on-device | Drag a queue item to a new position: expect the same order on the TV. With TalkBack, use the actions menu to **Move up** and **Move down**. Reorder at the same moment from a second phone: expect the notice "The queue changed on the TV. Showing the latest order." |

## Media controls and privacy

| # | Behaviour | Status | Manual check |
| --- | --- | --- | --- |
| D50 | Lock-screen and shade controls (P20) | untested-on-device | Cast a video, lock the phone. Expect a media notification titled with the TV name: play/pause, seek and next/previous act on the TV. Stop playback on the TV: expect the notification gone within a few seconds. |
| D51 | Lock-screen privacy | untested-on-device | Turn **Show details on lock screen** off. Lock the phone: expect "Playing on Living Room TV" with no title or artwork. Cast in a private session: expect no notification at all. |
| D52 | Headset and Bluetooth buttons | untested-on-device | While a cast plays, press play/pause on wired or Bluetooth headphones. Expect the TV to pause, not phone audio to start. |
| D53 | Teardown | untested-on-device | Turn **Media controls** off in More. Expect the notification and the foreground service gone (`adb shell dumpsys activity services couchloomcast` shows none). |

## Screen mirroring (P19)

| # | Behaviour | Status | Manual check |
| --- | --- | --- | --- |
| D60 | Fresh consent each time | untested-on-device | Tap **Continue to Android**. Expect the system MediaProjection dialog. Stop, then start again: expect the dialog again, never reused consent. Then start 20 times, each soon after a stop from the status bar chip on the home screen: every start goes live. A line `POST mirror: … on a kept connection; trying once more` in `adb logcat -s CouchloomMirror` names what broke and holds no address. |
| D61 | Foreground service and Stop | untested-on-device | While mirroring, expect an ongoing notification with **Stop**. Tap it: the TV leaves mirroring within 2 s, and the notification and service are gone. |
| D62 | Rotation and landscape | untested-on-device | Start mirroring in portrait, then rotate to landscape and back; also start once in landscape. Expect the TV picture to follow without restarting the session (landscape full screen, portrait with bars at the sides, never stretched), inside the chosen quality's limits (1280 × 720 for **Automatic**). On Android 14 and later the size follows the shared content, so try **Share one app** too. On the TV, `journalctl --user -u couchloom-castd` shows `picture now WxH` for each turn. Passed on the Android 16 emulator (arm64) against a receiver on the host, 2026-12-23. |
| D63 | WebRTC interop with the receiver | untested-on-device | Mirror for 60 s and check for picture within 3 s, and no audio while **Share device audio** is off. The TV's journal shows, in order: `offer with video codecs …` (never `none`; H264 first on a phone with a hardware H.264 encoder, else VP8), `answer with video codecs …`, `ICE completed`, `DTLS connected`, `first frame after …`; `adb logcat -s CouchloomMirror` shows the same steps from the phone. On the receiver, confirm only host candidates are used (no STUN or TURN traffic, checked with `tcpdump` on the TV). Passed on the Android 16 emulator (arm64, software VP8) against a receiver on the host, 2026-12-23, before H264 was put first. |
| D64 | No auto-restart after failure | untested-on-device | Start mirroring, then block the TV's WebRTC port. Expect, within 25 s, the reason the TV sent ("The phone and the TV could not reach each other on this network") or the phone's own ("The TV answered, but video couldn’t get through…"), and no new consent prompt or retry until you tap again. Mirror and stop it on the TV, 5 times: within 2 s the phone says "The TV closed the mirror." each time. Mirror again and turn off the phone's Wi-Fi: it says "The link to the TV was lost." |
| D65 | Secure windows | untested-on-device | While mirroring, open a banking app or a password field. Expect black frames on the TV for secure windows; the OS enforces this. |
| D66 | Smooth from the first moment after a still screen | untested-on-device | `adb shell setprop log.tag.CouchloomMirror DEBUG`, then `adb logcat -s CouchloomMirror`: one line of numbers a second while mirroring. With **Automatic** and with **Balanced**: leave a long text page still for 10 s, then scroll it steadily for 20 s; the same after 60 s still. Expect *Encoded* near 30 within 1 s of each scroll. In the log while still, from about 5 s on: `saved_kbit` stays near a quarter of `target_kbps` (about 2000 at 8000) and `told_kbps` is far below `target_kbps`. During the scroll: `told_kbps` reaches `target_kbps` within the first second, `out_kbit` in no second above about 1.5 times `target_kbps`, `offered` close to `new`, and `qp` above its value while still from the second second on. After the scroll stops the text is sharp within 2 s. *Encoder* says "Hardware (…)". |
| D67 | Fast panels are held to the chosen rate | untested-on-device | On a 90 or 120 Hz phone with smooth display on, scroll with **Automatic**: *Captured* stays at about 30. With **High quality** and a TV that supports it: about 60. |
| D68 | Every quality profile | untested-on-device | Mirror once with each profile. The *Quality* row while mirroring says what is really used; *Captured size* agrees. On a phone whose encoder can't do 1080p at 60, expect a lower number there rather than a stutter. The choice is still set after restarting the app. |
| D69 | Slow or lossy Wi-Fi | untested-on-device | Walk away from the access point while a video plays on the phone. Expect the picture to get softer or smaller, not to stop, and to recover within a minute of coming back. `adb logcat -s CouchloomMirror` shows `bitrate floor …` going down and up again. |
| D6A | Turning quickly, one app, split screen | untested-on-device | Turn the phone back and forth five times within two seconds: expect one or two picture changes on the TV and the right orientation at the end. Share one app and resize it in split screen: the shape follows, never stretched, and the session goes on. |
| D6B | Separate networks | untested-on-device | Phone and TV on two routed VLANs with UDP allowed: mirrors as on one network. Block UDP between them and leave TCP 8771 open: expect "The TV answered, but video couldn’t get through…". Repeat with mobile data on, and with a VPN on the phone; the TV's journal never lists more than local addresses. |
| D6C | Heat and battery | untested-on-device | Mirror for 30 minutes with **Automatic** and with **High quality**. Expect no steady drop in *Encoded* and no overheating warning. |
| D6D | Phone audio: permission | untested-on-device | Turn on **Share device audio** and tap **Continue to Android**: expect Android's own audio permission dialog, then the screen-sharing prompt. Deny it: mirroring starts without audio and the switch says why. On GrapheneOS, repeat with the system microphone toggle off. |
| D6E | Phone audio: music and video | untested-on-device | Mirror with the switch on and play a local music file, then a local video: expect stereo sound on the TV in step with the picture, while the phone keeps playing. Speak near the phone: nothing of it on the TV. Note whether Android shows its microphone indicator. |
| D6F | Phone audio: apps, rotation, a long session | untested-on-device | Play from an app that opts out of capture, or protected content: expect silence on the TV and the picture going on. With music, rotate, leave it playing for 30 minutes, then pause for a minute and resume: expect no dropouts, no growing delay and sound again at once. |
| D6G | Phone audio: switch and end | untested-on-device | Turn the switch off and on while mirroring: the TV goes silent and comes back without reconnecting. Stop from the app, the notification, the status bar chip and the TV, and lose the Wi-Fi: each time `adb shell dumpsys media.audio_flinger` lists no record track of the app. Start again: audio works. Then start and stop 30 times with music playing, some with the switch off: the app never closes (`adb logcat -b crash` stays empty). |
| D6H | Mirroring outlives the app's screen | untested-on-device | Mirror, go to the home screen and leave it for 5 minutes: the TV keeps the picture. Repeat after `adb shell am crash io.github.plasmabigscreensuite.couchloomcast` during a mirror and opening the app again. |
| D6I | Wi-Fi lock and scan pauses | untested-on-device | Mirror for at least 5 minutes with **another app** in front, with this build and with one without the lock, in the same place; then 5 minutes with Couchloom Cast in front. Compare the picture gaps over 97 ms in each Wi-Fi scan window. `adb logcat -s CouchloomMirror` shows `Wi-Fi lock held: low-latency` when the mirror goes live and `none` when it ends. `adb shell dumpsys wifi` lists `WifiLock{couchloom-mirror type=4 …}` under `Locks held:` only during the mirror. Held is not applied: on Android 17 `Current operation mode:` is 4 when applied and 0 when not (`isFg` in the uid watchlist says why); on 14 to 16, `lowLatencyActiveTimeMs` in `mWifiLockStats` grows, after the lock stops applying, by the time it was applied. Expect it applied only with Couchloom Cast in front. `adb shell dumpsys wifiscanner` lists who asked for each scan. |
| D6J | Phone audio: sound and picture together | untested-on-device | With a TV whose `capabilities.mirror` has `sound_ahead`, start a mirror with sound: `adb logcat -s CouchloomMirror` shows `sound ahead: output delay … s, assumed for the rest … s, says …`. Then play a flash and a beep timed by `AudioTrack.getTimestamp` and measure sound minus picture on the TV. The true `sound_ahead` is the value sent, plus `audio.drift` of the mirror's statistics, less the measured sound minus picture, whether pictures are held or not; `SoundAhead.REST` is the logged output delay less that (Pixel 10, own speaker: 158 − 71 = 87 ms). The TV aims at sound 35 ms after its window takes the picture, as the panel needs about 20 ms more: a median of 0 at the window is not the aim. Start five times: what it says stays within 10 ms. Repeat on Bluetooth: the output delay grows. Nothing is heard on the phone, and music that plays goes on. |

## Transfers and photos

| # | Behaviour | Status | Manual check |
| --- | --- | --- | --- |
| D70 | Chunked transfer (P15) | untested-on-device | Share a 300 MB video. Expect the percentage to rise steadily and playback to start on the TV when it finishes. Cancel halfway: the TV deletes its copy (check the receiver's temp folder). |
| D71 | Low space on the TV | untested-on-device | Fill the TV's disk, then send a file. Expect "The TV doesn't have enough space…", with nothing left behind on the TV. |
| D72 | Immich picker (P13) | untested-on-device | Open an album with photos and videos, select some, and send. Expect "Show N items on TV" and the slideshow in album order. **Live album** is offered only when the whole album is selected. |
| D73 | Photo controls (P14) | untested-on-device | Previous, next, pause and the thumbnail strip all act on the TV slideshow. Locations show only with private-album permission. |

## Accessibility and layout

| # | Behaviour | Status | Manual check |
| --- | --- | --- | --- |
| D80 | TalkBack | untested-on-device | Walk every screen with TalkBack. Expect every control to have a label, toggles to announce on/off, headings to be navigable, and the progress bar to announce a percentage. |
| D81 | 200% font | untested-on-device | Settings → Display → Font size at maximum plus Display size at maximum. Expect no clipped or overlapping text, scrolling where needed, and primary buttons still reachable. |
| D82 | RTL | untested-on-device | Developer options → Force RTL layout direction. Expect mirrored layouts, back arrows pointing right, and the queue drag handle on the left. |
| D83 | Reduced motion | untested-on-device | Turn on Remove animations. Expect no progress shimmer or pulsing; state changes are instant. |
| D84 | Landscape | untested-on-device | Rotate on the Remote, Preview and Queue screens. Expect usable layouts with nothing cut off, and the same state after rotating back. |
| D85 | 48 dp touch targets | untested-on-device | Developer options → Show layout bounds. Spot-check the icon buttons: each tappable area is at least 48×48 dp. |
| D86 | Buttons above the keyboard | untested-on-device | **Find a TV → Enter TV address**, tap the field. Expect **Connect** to rise with the keyboard and rest just above it, with no gap or jump, and to return when the keyboard closes. The same for **Pair with …** on the code screen and **Preview on phone** under **Send a link**, with the keyboard's Go or Done key doing the same as the button. Repeat in landscape: the field stays visible (**Paste from clipboard** hides there while the keyboard is open). When a tall keyboard leaves too little room, the title and the button scroll with the page: expect the field in view at once, still focused, and the button whole after a short swipe up. |

## Network security

| # | Behaviour | Status | Manual check |
| --- | --- | --- | --- |
| D90 | No cleartext | untested-on-device | Point the app at `http://` by entering an address with an `http://` prefix. Expect it to use HTTPS on 8771 anyway; cleartext is blocked by the network security config. |
| D91 | Man in the middle | untested-on-device | Put a TLS proxy with its own certificate between phone and TV (for example `mitmproxy` in transparent mode). Expect every request to fail with the identity warning. Nothing is sent. |
| D92 | Idle disconnect | untested-on-device | Open the app, then send it to the background. After 15 s, the TV's connected-devices list should drop this phone's events socket. |

## App updates

These need a **release** build signed with the release key (debug builds never update): install `couchloom-cast-X.Y.Z.apk` from an older release by hand, with a newer release published on GitHub. `adb logcat` must show no token, path or identifier being sent; `adb shell dumpsys jobscheduler | grep -A5 couchloomcast` shows the daily job.

| # | Behaviour | Status | Manual check |
| --- | --- | --- | --- |
| D100 | Daily job scheduled | untested-on-device | After the first launch, `adb shell dumpsys jobscheduler` lists one Couchloom Cast job with the idle, battery-not-low and unmetered constraints. Turn **Only on Wi-Fi** off: the job needs any network. Turn **Automatic updates** off: the job is gone. Force the job (`adb shell cmd jobscheduler run -f io.github.plasmabigscreensuite.couchloomcast <id>`) and expect App updates to show a new "Checked … at" time. |
| D101 | First update asks for Install unknown apps | untested-on-device | Fresh install of the older release from a browser or file manager. More → App updates → **Check for updates** → **Update now**. Expect **Allow installs from this app**; it opens Android's *Install unknown apps* page for Couchloom Cast. Allow, go back, tap **Update now**: expect the system's update confirmation, then the new version (More → App updates shows it). |
| D102 | Later updates are silent on Android 12+ | untested-on-device | After D101 (Couchloom Cast is now its own installer: `adb shell dumpsys package io.github.plasmabigscreensuite.couchloomcast \| grep installerPackageName`), publish another release and run the job (D100) with the app closed. Expect the update installed without a dialog; App updates says "Updated to version …" on the next launch. On Android 11 or older, expect a notification **Update ready** whose tap opens the system confirmation. |
| D103 | Notifications denied | untested-on-device | Deny notifications, close the app, run the job with a newer release available. Expect no crash and no install; App updates shows **Install version …** next time the app opens. |
| D104 | Never during mirroring, a transfer or use | untested-on-device | Start mirroring, open More → App updates and tap **Update now**: expect "Version … will install when screen mirroring stops." and nothing downloaded. Same during a file transfer. Run the job while the app is open: expect "… when the app isn't in use" and nothing installed. |
| D105 | Wrong key refused | untested-on-device | Point a test build's updater at a release signed with another key (or install a release over a debug build signed with the debug key and check): expect "This update isn't signed with the same key as the app you have, so it wasn't installed." and no system dialog. |
| D106 | Tampered download refused | untested-on-device | With a proxy that changes the APK bytes (mitmproxy with a user CA is not trusted by the app, so do this by publishing a release whose SHA256SUMS doesn't match its APK in a fork): expect "The download didn't match its checksum. Nothing was installed." |
| D107 | Offline and rate limit are quiet | untested-on-device | Airplane mode, tap **Check for updates**: expect "Couldn't reach GitHub. It will try again later." and no notification. Exhaust the anonymous API limit (60 requests an hour from the network): expect "GitHub asked to wait…". |
| D108 | Downloads cleaned up | untested-on-device | After any attempt, `adb shell run-as io.github.plasmabigscreensuite.couchloomcast ls no_backup/` shows no `updates` folder (or an empty one). |

