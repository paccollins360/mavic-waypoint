# Mavic Waypoint App — Zero-Experience Setup Guide

This complete Android app lets you tap waypoints on a free map and fly your **original DJI Mavic Pro** autonomously (with Pause, Resume, Stop, Return-to-Home, and a safe indoors Simulator mode).

No Google Maps API key or credit card is required—only one free **DJI App Key**.

## Map and speech settings

The flight screen opens in map view. Use **Mission** to show the altitude, speed, mission and flight controls (scroll the controls horizontally on smaller screens), and **Hide** to return to the map. The left toolbar centers the aircraft or reported home point, clears waypoints, toggles the simulator, and starts return-to-home. The top map controls reset north-up and select a map layer. The top bar shows available telemetry including remote-control uplink (RC) and video downlink (HD) quality; the lower-left compass shows the aircraft's reported heading. Missing readings are shown as `--`.

Open **Settings** for General and Speech options. The map can use OpenStreetMap streets, USGS National Map aerial imagery (United States coverage), or Mapbox satellite imagery. To use Mapbox, select **Mapbox satellite**, enter your Mapbox **public** (`pk.`) token in **Mapbox public token**, and save. The token is stored in the app's private preferences on the device, not in the repository; paste it again to replace it. Mapbox usage is subject to its account limits, pricing and terms. All map sources require internet for uncached tiles.

Auto zoom periodically fits the aircraft and its reported home point. The safe-area radius draws an informational circle around the reported home point; **it does not prevent flight or replace DJI's safety limits**. Home orientation draws a line between the aircraft and home. Both need a valid home point from the aircraft.

The green **RC** map pin shows the phone's location as an approximate controller position; keep the phone with the controller and enable location permission and location services. Tap **RC** above the map to center it, or tap the pin for its label. The pin disappears when the location is inaccurate or more than 30 seconds old. The HOME button, safe-area circle, and home orientation always use the aircraft-reported home point, not the RC pin.

Open **Mission → Home** to keep the aircraft's existing home, select a fixed mission home on the map, or follow the controller phone. The purple house marks a selected fixed home; it is not applied until upload. The app asks for confirmation and requires DJI to accept the requested home before starting the mission. Controller-following requires a phone GPS fix accurate to 25 m, a connected aircraft, and the app in the foreground. It updates the aircraft home at most every five seconds when the phone moves at least 10 m, continuing after mission completion while the aircraft is flying. The status banner reports lost fixes or rejected updates; updates can be stopped from the Home menu, though an in-flight update may still finish. If the app is backgrounded, the phone loses GPS, the connection is lost, or DJI rejects an update, the aircraft keeps its last accepted home point. **Always verify the aircraft-reported home point and test in the simulator before flight**; the phone's position is only an approximation of the controller position.

The Mapbox logo in `app/src/main/res/drawable-xhdpi/mapbox_logo_icon.png` is from [Mapbox Maps SDK for Android](https://github.com/mapbox/mapbox-maps-android) and is subject to the [Mapbox terms of service](https://www.mapbox.com/legal/tos/).

Units affect displayed telemetry, the radius, and speech; mission altitude and speed inputs remain in meters and m/s. Optional spoken feedback and battery/satellite warnings use Android text-to-speech while the app is in the foreground. Warnings are also shown on screen. They depend on current aircraft telemetry and are not a substitute for the aircraft's own alerts. Test them with your device and simulator before flight.

## Build tools
The project builds with Android SDK Platform 35, Android Build Tools 35.0.0, JDK 17, and Gradle 8.7. These are build-computer requirements; they do not need to match your phone's Android version. The GitHub Actions workflow installs these automatically.

---

## Step 1: Install Android Studio (once)
1. Download **Android Studio** (free) from: https://developer.android.com/studio
2. Run the installer and accept all default settings.

## Step 2: Get your free DJI App Key (2 minutes)
1. Go to https://developer.dji.com/ and create a free account.
2. Open the Developer Center → **Apps** → **Create App**.
3. Fill in:
   - **App Type:** Mobile SDK
   - **Platform:** Android
   - **App Name:** Mavic Waypoint
   - **Package Name:** `com.mavicwaypoint`  *(must match exactly!)*
   - **Category:** Hobby / Other
4. Copy the generated **App Key** string.

## Step 3: Configure your DJI App Key
For a local build, add `DJI_SDK_APP_KEY=YOUR_ACTUAL_KEY_HERE` to the project's root `local.properties` file. Alternatively, pass it as a Gradle property or set it as an environment variable named `DJI_SDK_APP_KEY`. Do not commit the key.

For GitHub Actions builds, add a repository Actions secret named `DJI_SDK_APP_KEY` under **Settings → Secrets and variables → Actions**. The build workflow reads this secret automatically.

Release builds use the debug signing key unless all four release-signing environment variables are set: `MAVIC_KEYSTORE_PATH`, `MAVIC_KEYSTORE_PASSWORD`, `MAVIC_KEY_ALIAS`, and `MAVIC_KEY_PASSWORD`.

Do not embed a GitHub personal access token in the Android app; APK contents are extractable. Public releases need no token, while private Actions artifacts should be accessed through a trusted token provider.

## Step 4: Turn on USB Debugging on your Android phone
1. Open **Settings → About phone** and tap **Build number** 7 times until it says you're a developer.
2. Go back to **Settings → System → Developer options** and turn **USB debugging** ON.
3. Connect your phone to your computer with a USB cable and tap **Allow** when asked.

## Step 5: Open & Install the App
1. Open **Android Studio** → **Open** → select the unzipped `MavicWaypointApp` folder.
2. Wait 2–5 minutes while the bottom progress bar downloads dependencies ("Gradle sync").
3. At the top bar, make sure your Android phone is selected in the device dropdown, then click the green **▶ Run** button.
4. The app will install and open directly on your phone!

If the app reports a DJI SDK class-loading error, the installer returning without an error does not guarantee that the SDK loaded. Use a physical ARM device, install the complete APK, and check `adb logcat` for `MApplication`, `MainActivity`, and DJI loader errors. If deploying from Android Studio, try enabling **Always install with package manager** in the Run/Debug configuration. DJI SDK v4 compatibility can also depend on the Android device and OS version.

## Step 6: First Flight (Test in Simulator first!)
1. **Force-close DJI GO 4** on your phone so it doesn't block the USB connection.
2. Power on your **Mavic Pro** and remote controller, and connect your phone to the controller.
3. Keep the phone on Wi-Fi or cellular data the very first time so DJI can activate the SDK key.
4. Wait until the top bar reads `Connected: Mavic Pro`.
5. **Indoors test:** Tap **SIM**, confirm it changes to **ON**, drop 2–3 waypoints on the map, open **Mission**, and tap **Upload & Fly** — the app will fly virtually with **no propellers spinning**.
6. **Real outdoor flight:** Flip controller to **P-mode**, stay in an open field within line of sight, set a safe altitude (e.g., 30 m), and keep a thumb on the controller's **Pause / Sport** switch for instant manual takeover.

On the map, blue six-point stars mark waypoints and an orange pitchfork marks the drone.

Tap a waypoint to view its coordinates and set its altitude (5–120 m), speed to the next waypoint (1–15 m/s), and arrival actions. Add up to 15 onboard actions in order: stay for 1–6 seconds, take a photo, or start/stop recording. Remove and re-add actions to change their order. The bottom altitude and speed controls remain the defaults for waypoints that have not been edited; saving a waypoint gives it its own values.

Long-press and drag a waypoint to move it, or tap it and choose **Remove**. Open **Mission → Missions** (or **More options → Saved missions**) to save the current mission under a name, load it later, or delete a saved mission. Saving an existing name asks before replacing it; loading replaces the current map and mission settings after confirmation. Saved missions include waypoint order, positions, individual settings and actions, default altitude and speed, finish action, and home mode and fixed location. They are stored privately on this device and are removed if the app's data is cleared or the app is uninstalled. Loading or editing a mission does not change one already uploaded to the aircraft.

The optional front-light setting is sent by the phone when arrival is reported, independently of the onboard actions. It requires an active connection and its timing relative to those actions is not guaranteed. Edits made after uploading apply to the next mission upload, not the mission already loaded on the aircraft. Test actions in the simulator before flying.

---

## Phone-Only Option: Free Cloud Build with GitHub Actions (No Computer Needed)

1. Create a free account at https://github.com/ in your phone's browser.
2. Tap **+** → **New repository**, name it `mavic-waypoint`, set it to **Private**, and tap **Create repository**.
3. Unzip `MavicWaypointApp.zip` on your phone (using your Files app), then upload all the files and folders inside `MavicWaypointApp/` (including the hidden `.github/workflows/build-mavic-apk.yml` file) to the repository.
4. Open the **Actions** tab → **Build Mavic APK** → **Run workflow**.
5. Wait ~5 minutes for the green checkmark. Tap the completed run → scroll to **Artifacts** → download **`mavic-waypoint-debug-apk`**.
6. Unzip it on your phone, tap **`app-debug.apk`**, allow installing from your browser/Files app if prompted, and open **Mavic Waypoint**!
