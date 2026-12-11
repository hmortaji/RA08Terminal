# Gateway Terminal (RA08)

Android app for the HF RA08 face door terminal. Kotlin and Jetpack Compose, FacePass face engine, `smdt.jar` for the relay and board services.
The design it follows is in `docs/ui-sketch.html`. The gateway calls it makes are described in `docs/GATEWAY_ENDPOINTS_SPEC.md`.

## Cloud link (Azure IoT Hub)
The terminal connects to IoT Hub as its own device, so the web app shows it as Connected and can send it commands.
It needs nothing beyond the Gateway ID: `acu/configuration` returns the hub host (`host`) and the device key (`secretKey`, which the gateway service registers as the device's secondary key); the device id is the Gateway ID.
It connects over MQTT on port 8883 and switches to WebSockets on port 443 if 8883 is blocked. Tokens are signed on the terminal and renewed every hour.

Commands handled: `open_door` and `relay` open the door; `sync_users` fetches the users; `delete_person` removes the people it names; `empty_persons` removes everyone; `restart` reboots the board (or restarts the app if the board refuses).
A door command that was waiting in the hub while the terminal was offline is not run.
The gateway service's own "Sync users" sends per-person messages (`create_person`, `merge_face`, ...) instead of `sync_users`; the terminal takes each burst of these as one sync request.

Users are fetched when the app starts, when a sync arrives from the cloud, and with "Sync users now" on the Connection page. Events are uploaded and photos enrolled in the background as before.

## Screens
Loading, screensaver, scanning (live camera and result card) and PIN protected settings. Settings open on a grid of tiles (Connection, Users, Logs, Door, Recognition, Display, Voice, General, System) and each tile opens its own section with a back arrow.
The scanning screen shows the date above the clock, a green dot while the gateway link is up (the pill says Reconnecting or Offline in words when it is not), and a plain Wi-Fi icon in front of the date for the internet: the icon is struck through when the network has no working internet. Android checks the internet itself; on a network where that check cannot run, a working gateway link also counts as internet.
To open settings, tap the gear at the top right of the scanning screen and enter the PIN. The default PIN is 1234. Change it on the Device tab.

## First setup on a terminal
While no Gateway ID is set, the app opens the PIN pad by itself when it has finished loading; the correct PIN leads straight to Settings, Connection. Cancel leaves the scanning screen, which says the terminal is not set up.
1. Install the APK (see below) and open the app. Allow the camera when asked.
2. Tap the gear, enter the PIN, open Connection.
3. Enter the Gateway ID. Device serial is read-only and shows the serial the terminal sends as `x-device-serial`; register that serial on the gateway. Tap Test connection. Each time the app starts it fetches the gateway configuration and switches to the server the gateway reports as `api_endpoint`; "Use default server" goes back to that server.

## Build
Use the Java 21 that Gradle already downloaded, because Android Studio's bundled Java is too new for Gradle 8.7.

```bash
export JAVA_HOME="$(ls -d ~/.gradle/jdks/jetbrains_s_r_o_-21-x86_64-os_x.2/*/Contents/Home | head -1)"
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk
./gradlew testDebugUnitTest # access rule tests
```

## Install on the RA08
```bash
adb install -r app/build/outputs/apk/release/app-release.apk
```

## Screen sizes
The whole UI scales to the short side of the screen, so it looks the same on the RA08 panel (800 x 1280 at 320 dpi), a 1024 x 720 landscape monitor at 160 dpi, or a 1024 x 1280 portrait one. Wide screens get their own layouts: the face guide on the left and the result card on the right, a two-column loading screen, and the PIN keys beside the heading. The camera turns with the display rotation.

## Notes
- The face engine only runs on arm64. On an x86 emulator the UI works and the engine reports it is unavailable.
- The debug build has a hook for previewing result cards: `adb shell am broadcast -a com.diba.gateway.terminal.DEBUG_SCAN --es state ok|bad|hours|live|repeat -n com.diba.gateway.terminal/.DebugReceiver`. It never opens the door.
- Settings, Device, Android system opens the Android settings app (all settings, Wi-Fi, network, date and time, display, language, sound). The navigation bar comes back while you are there and hides again when you return.
- Sounds: each result plays a chime (rising for granted, falling for not recognised, a repeated note for outside hours, ended, inactive or a failed live check, a soft note for already recognised), then the line set for that result under Settings, Voice. A door opened from the gateway plays the granted chime and, if switched on, the remote open line. Buttons, switches and PIN keys click, and the PIN pad has its own right and wrong sounds. All of it can be switched off, and the volume set, under Display, Sounds, which also has a Test sounds button. The chimes are made by the app, so there are no sound files. Test sounds plays the chimes and then speaks the granted line. The Speaker volume slider sets the terminal's media volume itself (70% at first start), so 100% is as loud as the speaker goes; it is set again each time the app starts.
- Unknown faces: the face engine tries to match a face a set number of times before it answers "Not recognised" (Recognition, "Attempts before not recognised", 3 by default, applied after the app restarts). A frame is sent for matching every 250 ms, so an unknown face is answered in about 1 to 1.5 seconds; a registered person is usually matched on the first attempt. If a face stays in view with no answer, it is called not recognised after 3 seconds (longer with more attempts).
- Voice: Settings, Voice switches spoken results on or off, picks English or Arabic, a female or male voice, pitch and speed, and has a Preview button. Each result (granted, not recognised, outside hours, ended, not yet valid, access revoked, already recognised, live check failed, remote open) has its own line in each language, which can be edited (with `{name}`, `{door}` and `{time}` filled in when spoken), reset or switched off on its own. A line is spoken right after its chime, at the Speaker volume. It uses Android's text to speech; the Voice section says when the language or a voice of the chosen kind is not installed.
- Screensaver background: Display, Screensaver has a Background image URL (empty by default, plain black). An `https://` image is downloaded once, scaled and kept on the terminal, then shown dimmed behind the clock; if it cannot be loaded it is tried again every 5 minutes.
- Startup sound: three notes rising from low to high play once when the app starts (`app/src/main/res/raw/startup.wav`). Turn it off with "Startup sound" under Display, Sounds; it plays at the Speaker volume.
- Repeat time: under Recognition, "Ignore the same person again for" (10 s by default, 0 turns it off) makes the terminal ignore a person for that long after their last result, granted or denied. The door does not open again, no light comes on and no event is logged; a blue "Already recognised" card shows the person's name (if names are shown) and counts down until they can scan again. Other people are recognised as usual.
- Lights: the green light shows while access is granted and the red light for every other result (unknown face, failed live check, outside hours, expired, inactive), for as long as the result card is shown. The white light comes on when the camera picture is darker than the level set under Display, Lights. Because the white light brightens the picture itself, it stays on and is switched off for about four seconds every five minutes, when no one is in front of the terminal, to measure the room again. The same page shows the measured level, to help pick the threshold, and has a Test lights button. When no face or touch has been seen for the time set under "Turn white light off when no one is seen for" (30 s by default, 0 keeps it on), the white light goes off and comes back on as soon as a face is seen or the screen is touched. While green or red is showing, the white light is off so the colour is easy to see; it comes back when the result card goes. All lights go off when the app leaves the screen.
- Exit button, tamper and Wiegand output are saved as settings but not wired, until the manufacturer gives the pin map.
- User photos (a small copy for the screens) and a face snapshot for each access event are kept in the app's files folder. Log entries and their snapshots are deleted after the number of days set under Logs, Keep logs (30 by default), whether or not they were uploaded.
- The signing key `app/terminal.jks` is a shared test key kept in the repo, so every build signs the same way and installs over the previous version. Make a proper one before shipping.
