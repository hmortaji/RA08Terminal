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
Loading, screensaver, scanning (live camera and result card) and PIN protected settings. Settings open on a grid of tiles (Connection, Users, Logs, Door, Recognition, Display, Device) and each tile opens its own section with a back arrow.
To open settings, tap the gear at the top right of the scanning screen and enter the PIN. The default PIN is 1234. Change it on the Device tab.

## First setup on a terminal
1. Install the APK (see below) and open the app. Allow the camera when asked.
2. Tap the gear, enter the PIN, open Connection.
3. Enter the Gateway ID. If the gateway knows this terminal by another serial, enter it in Device serial (leave it empty to use the board serial). Tap Test connection. Each time the app starts it fetches the gateway configuration and switches to the server the gateway reports as `api_endpoint`; "Use default server" goes back to that server.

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
- The debug build has a hook for previewing result cards: `adb shell am broadcast -a com.diba.gateway.terminal.DEBUG_SCAN --es state ok|bad|hours|expired|notyet|inactive|live|remote -n com.diba.gateway.terminal/.DebugReceiver`. It never opens the door. Each state also speaks its voice line when voice and that message are on.
- Settings, Device, Android system opens the Android settings app (all settings, Wi-Fi, network, date and time, display, language, sound). The navigation bar comes back while you are there and hides again when you return.
- Settings, Voice speaks a short line after each decision through Android's text-to-speech: access granted, not recognised, outside hours, access ended, not started, not allowed, live check failed and door opened remotely. Each message has its own switch and editable text in English and Arabic, with `{name}`, `{door}` and `{time}` filled in. `{name}` is left out when "Show name when access is granted" is off. Female or male voice depends on the voices installed on the board; if the chosen one is missing, the engine's default voice is used and the Voice page says so.
- Settings, Display, Background image URL puts a picture behind the screensaver clock (empty by default: plain black). It is downloaded once, scaled to 1280 px and kept on the terminal, so it still shows while offline. A failed download is tried again every 5 minutes.
- LEDs: while the green or red LED is lit, the white LED is kept off. The board lights green and red itself; the app checks their state every 150 ms and switches white off, and also switches it off at each decision (for the door-open time, or 3.5 s after a denial). White comes back on afterwards only if it was on before. The first LED states read are written to logcat (tag `Leds`) to check what the board reports.
- Device serial on the Connection page is read-only. It shows the serial sent to the gateway.
- Exit button, tamper and Wiegand output are saved as settings but not wired, until the manufacturer gives the pin map.
- User photos (a small copy for the screens) and a face snapshot for each access event are kept in the app's files folder. Log entries and their snapshots are deleted after the number of days set under Logs, Keep logs (30 by default), whether or not they were uploaded.
- The signing key `app/terminal.jks` is a test key. Make a proper one before shipping.
