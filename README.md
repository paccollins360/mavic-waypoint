# Mavic Waypoint App — Zero-Experience Setup Guide

This complete Android app lets you tap waypoints on a free map and fly your **original DJI Mavic Pro** autonomously (with Pause, Resume, Stop, Return-to-Home, and a safe indoors Simulator mode).

No Google Maps API key or credit card is required—only one free **DJI App Key**.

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
5. **Indoors test:** Tap **Sim: ON**, drop 2–3 waypoints on the map, and tap **Upload & Fly** — the app will fly virtually with **no propellers spinning**.
6. **Real outdoor flight:** Flip controller to **P-mode**, stay in an open field within line of sight, set a safe altitude (e.g., 30 m), and keep a thumb on the controller's **Pause / Sport** switch for instant manual takeover.

On the map, blue six-point stars mark waypoints and an orange pitchfork marks the drone.

Tap a waypoint for a summary of its coordinates, altitude, speed and actions; tap **Edit** to change its settings. Long-press and drag a waypoint to reposition it. Its settings are preserved and the route updates; a move after upload applies only to the next mission upload. Set altitude (5–120 m), speed to the next waypoint (1–15 m/s), and arrival actions. Add up to 15 onboard actions in order: stay for 1–6 seconds, take a photo, or start/stop recording. Remove and re-add actions to change their order. The bottom altitude and speed controls remain the defaults for waypoints that have not been edited; saving a waypoint gives it its own values.

The optional front-light setting is phone-controlled, not an onboard action. Set its delay (0–90 seconds) from reported waypoint arrival; to approximate a change after a stay, use the stay duration as the delay. Arrival reports, onboard action timing, and command delivery can vary, so the change may occur before or after the stay or after the aircraft departs. It requires an active connection and the app to remain open. Pending light changes are cancelled if the mission pauses, stops or ends, or the screen closes; they are not retried on resume. Edits made after uploading apply to the next mission upload, not the mission already loaded on the aircraft. Test actions in the simulator before flying.

**DJI unlocking licenses** displays licenses from the connected aircraft or the signed-in DJI account. Sign in, refresh the account list, and explicitly sync the matching DJI-issued licenses to a connected, grounded aircraft; use the aircraft list to enable or disable a license. DJI SDK support depends on aircraft and firmware, and only one custom license can be enabled at a time. Obtain licenses through DJI and the necessary airspace authorizations separately. This feature does not create licenses or guarantee that third-party licenses are supported.

---

## Phone-Only Option: Free Cloud Build with GitHub Actions (No Computer Needed)

1. Create a free account at https://github.com/ in your phone's browser.
2. Tap **+** → **New repository**, name it `mavic-waypoint`, set it to **Private**, and tap **Create repository**.
3. Unzip `MavicWaypointApp.zip` on your phone (using your Files app), then upload all the files and folders inside `MavicWaypointApp/` (including the hidden `.github/workflows/build-mavic-apk.yml` file) to the repository.
4. Open the **Actions** tab → **Build Mavic APK** → **Run workflow**.
5. Wait ~5 minutes for the green checkmark. Tap the completed run → scroll to **Artifacts** → download **`mavic-waypoint-debug-apk`**.
6. Unzip it on your phone, tap **`app-debug.apk`**, allow installing from your browser/Files app if prompted, and open **Mavic Waypoint**!
