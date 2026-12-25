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
   - **Package Name:** `com.myname.mavicwaypoint`  *(must match exactly!)*
   - **Category:** Hobby / Other
4. Copy the generated **App Key** string.

## Step 3: Configure your DJI App Key
For a local build, add `DJI_SDK_APP_KEY=YOUR_ACTUAL_KEY_HERE` to the project's root `local.properties` file, or set it as an environment variable named `DJI_SDK_APP_KEY`. Do not commit the key.

For GitHub Actions builds on the default branch, add a repository Actions secret named `DJI_SDK_APP_KEY` under **Settings → Secrets and variables → Actions**. Use a private repository: the generated APK contains the key. Rebuild and reinstall after adding or changing the secret; an existing APK does not receive the new key.

On the `diagnose-dji-loader` branch, use **environment secrets**, not repository secrets: create the `dji-private-build` environment and add `DJI_SDK_APP_KEY` and a separate `APK_ARCHIVE_PASSWORD` of at least 16 characters. Its manually triggered workflow uploads only a password-encrypted 7z archive. Extract the APK on your device using that password; the APK itself contains the DJI key and must be kept private.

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

## Step 6: First Flight (Test in Simulator first!)
1. **Force-close DJI GO 4** on your phone so it doesn't block the USB connection.
2. Power on your **Mavic Pro** and remote controller, and connect your phone to the controller.
3. Keep the phone on Wi-Fi or cellular data the very first time so DJI can activate the SDK key.
4. Wait until the top bar reads `Connected: Mavic Pro`.
5. **Simulator test:** Remove the propellers, tap **Options → Sim: OFF**, and confirm it changes to **Sim: ON**. Drop 2–3 waypoints, tap **Upload & Fly**, and review the confirmation before starting.
6. **Real outdoor flight:** Flip controller to **P-mode**, stay in an open field within line of sight, set a safe altitude (e.g., 30 m), and keep a thumb on the controller's **Pause / Sport** switch for instant manual takeover.

## Planning a mission
Tap the map to add waypoints; tap a waypoint marker to add or remove actions, or delete that waypoint. Actions execute in the order shown. DJI documents stay, photo, start/stop recording, aircraft rotation, and gimbal pitch. Other listed actions are experimental: DJI does not document their parameters or guarantee their behavior, and camera/aircraft support varies. Verify them in a safe simulator test before flight.

The route bar shows waypoint count, approximate distance, and action count. Tap **Options** for altitude, speed, end-of-mission behavior, map centering, clearing the route, and simulator controls. Closing Options enlarges the map; Pause, Stop, and Return-to-Home remain visible. Mission edits apply to the next upload.


---

## Phone-Only Option: Free Cloud Build with GitHub Actions (No Computer Needed)

1. Create a free account at https://github.com/ in your phone's browser.
2. Tap **+** → **New repository**, name it `mavic-waypoint`, set it to **Private**, and tap **Create repository**.
3. Unzip `MavicWaypointApp.zip` on your phone (using your Files app), then upload all the files and folders inside `MavicWaypointApp/` (including the hidden `.github/workflows/build-mavic-apk.yml` file) to the repository.
4. Open the **Actions** tab → **Build Mavic APK** → **Run workflow**.
5. Wait ~5 minutes for the green checkmark. Tap the completed run → scroll to **Artifacts** → download **`mavic-waypoint-debug-apk`**.
6. Unzip it on your phone, tap **`app-debug.apk`**, allow installing from your browser/Files app if prompted, and open **Mavic Waypoint**!
