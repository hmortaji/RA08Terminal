# Gateway Terminal (RA08)

Android app for the HF RA08 face door terminal. Kotlin and Jetpack Compose, FacePass face engine, `smdt.jar` for the relay and board services.
The design it follows is in `docs/ui-sketch.html`. The gateway calls it makes are described in `docs/GATEWAY_ENDPOINTS_SPEC.md`.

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
- The debug build has a hook for previewing result cards: `adb shell am broadcast -a com.diba.gateway.terminal.DEBUG_SCAN --es state ok|bad|hours|live -n com.diba.gateway.terminal/.DebugReceiver`. It never opens the door.
- Settings, Device, Android system opens the Android settings app (all settings, Wi-Fi, network, date and time, display, language, sound). The navigation bar comes back while you are there and hides again when you return.
- Exit button, tamper and Wiegand output are saved as settings but not wired, until the manufacturer gives the pin map.
- User photos (a small copy for the screens) and a face snapshot for each access event are kept in the app's files folder. Log entries and their snapshots are deleted after the number of days set under Logs, Keep logs (30 by default), whether or not they were uploaded.
- The signing key `app/terminal.jks` is a test key. Make a proper one before shipping.
