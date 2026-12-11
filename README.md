# Gingerbread Car Tracker

A lightweight, open-source, zero-dependency Android GPS car tracker specifically engineered for legacy **Android 2.3 (Gingerbread, API Levels 9–10)** hardware.

Repurpose an old Android 2.3 smartphone into a reliable, battery-efficient SMS vehicle tracker with Neshan map links, zero Messaging inbox bloat, exact `AlarmManager.RTC_WAKEUP` periodic tracking, incoming-ring triggers, low-battery alerts, and automatic boot recovery.

---

## Features

- **Pure Android Framework (Zero External Dependencies):** Written in clean Java using only standard Android 2.3 APIs (`Activity`, `Service`, `LocationManager`, `SmsManager`, `AlarmManager`, `TelephonyManager`, `PowerManager`, `Notification.setLatestEventInfo`). No AndroidX, Support Library, Kotlin, or Google Play Services.
- **Strict Authorization (Fail-Closed):** Only responds to SMS commands and incoming rings from the user-configured **Authorized Master Phone Number** (stored in private `SharedPreferences`, never hardcoded). Phone numbers are normalized using the trailing 10 digits so `+98912...`, `0098912...`, and `0912...` match reliably.
- **Zero SMS Storage Bloat (Android 2.3 Optimization):**
  - Registers `SmsReceiver` at maximum priority (`android:priority="2147483647"`).
  - Calls `abortBroadcast()` on valid authorized commands so they never accumulate in the stock Messaging inbox.
  - Sends replies via `SmsManager.sendTextMessage()` (bypassing Sent box clutter on Android 2.3) strictly formatted as pure 7-bit ASCII under 160 characters (single SMS segment).
- **On-Demand GPS & Power Safety:**
  - GPS stays completely **off** between tracking intervals.
  - Acquires a bounded `PowerManager.PARTIAL_WAKE_LOCK` (with a hard kernel timeout safety release) before starting location updates, completes immediately once a fresh GPS fix with accuracy `<= 35m` arrives, or falls back at timeout (`default 45s`) to best GPS → fresh Network `[NET]` → last-known `[CACHED]`.
  - Immune to the 2019 1024-week GPS rollover bug common on 2010–2011 Gingerbread GPS chipsets.
- **Auto-Start on Boot:** Restores any active periodic tracking alarm and the lightweight battery monitor automatically after a device reboot or car power cycle.
- **Low-Battery Alert with Hysteresis:** Monitors `ACTION_BATTERY_CHANGED`; sends one alert SMS when battery drops to `<= 15%` (configurable) while unplugged, and resets the alert latch once battery rises above `25%`.
- **Local Diagnostics UI (`MainActivity`):** Configure all settings, view live service state, periodic interval, and last fix coordinates/time, and run **Test GPS Fix (Local Only)** without sending any SMS.

---

## SMS Commands & Triggers

All triggers are ignored unless **Enable Tracker Service** is checked and the sender/caller matches the configured **Authorized Master Phone Number**.

| Trigger | Behavior |
| --- | --- |
| `g0` | Immediately cancels any active periodic tracking timer and replies with one fresh GPS location SMS. |
| `g<N>` (`1`–`1440`) | Example: `g5`, `g10`, `g30`. Immediately replies with one fresh GPS location SMS **and** schedules exact periodic tracking every `N` minutes via `AlarmManager.RTC_WAKEUP`. |
| `stop` or `off` | Cancels periodic tracking and replies with `Tracking stopped`. |
| Incoming Ring / Missed Call | When enabled, detects `EXTRA_STATE_RINGING` from the authorized number and replies with one fresh GPS fix (60-second cooldown prevents duplicate bursts). Never answers or rejects the call. |

SMS commands are case-insensitive and whitespace-trimmed (e.g., `G10` and ` g0 ` are accepted). Unrecognized messages from the owner are **not** aborted and pass normally into Messaging.

### Compact Neshan SMS Reply Format

Every location reply is strictly pure ASCII under 160 characters using `Locale.US`:

```text
https://nshn.ir/?lat=35.689198&lng=51.388974 Bat:84%(Chg) Spd:45 Acc:14m [GPS]
```

- `lat` / `lng`: 6 decimal places (`~0.11m` precision)
- `Bat:<pct>%(<Chg|Dis>)`: Battery percentage and Charging (`Chg`) / Discharging (`Dis`) status
- `Spd:<kmh>`: Ground speed in km/h
- `Acc:<acc>m`: Horizontal accuracy radius in meters
- `[GPS|NET|CACHED]`: Fix provenance (`GPS` fresh satellite fix, `NET` fresh network fix, `CACHED` last-known fallback)

---

## Building the APK (No Gradle Required)

Modern Android Gradle Plugin (AGP 8+) does not support `minSdkVersion 9/10`. This repository builds cleanly using standard Android SDK CLI tools (`aapt`, `javac`, `d8`/`dx`, `zipalign`, `apksigner`/`jarsigner`) and produces a **Dalvik DEX v035** APK signed with **APK Signature Scheme v1 (JAR signing, SHA1withRSA + SHA-1)** — mandatory on Android 2.3 to avoid *Parse Error*.

### Prerequisites

1. **JDK** (`javac`, `keytool`, `jarsigner`) — JDK 8, 11, 17, or 21.
   - On JDK 8–19, the build script compiles with `-source 1.7 -target 1.7`.
   - On JDK 20+, the build script automatically adapts to `-source 1.8 -target 1.8` while compiling strictly against `platforms/android-10/android.jar` and running `d8 --min-api 9` to emit Dalvik DEX v035 bytecode.
2. **Android SDK** with `ANDROID_HOME` (or `ANDROID_SDK_ROOT`) set:
   - Platform **API 10** (or **API 9**):
     ```bash
     sdkmanager "platforms;android-10"
     ```
   - Build-Tools (e.g. `34.0.0`, which ships classic `aapt`, `d8`, `zipalign`, and `apksigner`):
     ```bash
     sdkmanager "build-tools;34.0.0" "platform-tools"
     ```

### Build on Linux / macOS

```bash
chmod +x build.sh
./build.sh
```

Output: `build/gingerbread-car-tracker.apk`

### Build on Windows (PowerShell)

```powershell
.\build.ps1
```

Output: `build\gingerbread-car-tracker.apk`

### Signing with Your Own Release Keystore

By default, the build scripts generate a local gitignored debug RSA 2048-bit (`SHA1withRSA`) keystore under `keystore/debug.keystore`. For release builds, create a Gingerbread-compatible RSA keystore outside the repository (or inside the gitignored `keystore/` directory):

```bash
keytool -genkeypair -v \
  -keystore keystore/release.keystore \
  -storetype JKS \
  -alias car-tracker \
  -keyalg RSA -keysize 2048 \
  -sigalg SHA1withRSA \
  -validity 10000
```

Then pass signing variables when running the build script:

```bash
KEYSTORE_PATH=keystore/release.keystore \
KEYSTORE_PASS='your-store-password' \
KEY_ALIAS=car-tracker \
KEY_PASS='your-key-password' \
./build.sh
```

> **Security Note:** Never commit keystores, passwords, or personal phone numbers to git. `.gitignore` excludes `keystore/`, `*.keystore`, `*.jks`, `build/`, and `*.apk`.

---

## Direct USB Installation & Verification on Android 2.3

1. On the Android 2.3 phone, enable **Settings → Applications → Development → USB debugging** and **Settings → Applications → Unknown sources**.
2. Connect the phone over USB and verify ADB detection and exact API level:
   ```bash
   adb devices
   adb shell getprop ro.build.version.sdk
   # Expected: 9 (Android 2.3-2.3.2) or 10 (Android 2.3.3-2.3.7)
   ```
3. Install the signed APK directly:
   ```bash
   adb install -r build/gingerbread-car-tracker.apk
   ```
4. Launch the app and monitor Dalvik logs to verify clean startup with zero crashes or `NoClassDefFoundError`:
   ```bash
   adb logcat -c
   adb shell am start -n org.gingerbread.cartracker/.MainActivity
   adb logcat -s GingerbreadTracker:V AndroidRuntime:E dalvikvm:W
   ```
5. Inside the app, enter your **Authorized Master Phone Number**, check **Enable Tracker Service**, tap **Save Settings**, and tap **Test GPS Fix (Local Only)** to verify GPS reception without sending an SMS.

---

## Running Unit Tests

All pure-Java core modules (`PhoneNumberUtils`, `CommandParser`, `SmsFormatter`, `BatteryAlertEvaluator`, `CooldownGuard`) have a zero-dependency JVM test suite:

```bash
mkdir -p build/test-classes
javac -encoding UTF-8 -d build/test-classes \
  src/org/gingerbread/cartracker/PhoneNumberUtils.java \
  src/org/gingerbread/cartracker/CommandParser.java \
  src/org/gingerbread/cartracker/SmsFormatter.java \
  src/org/gingerbread/cartracker/BatteryAlertEvaluator.java \
  src/org/gingerbread/cartracker/CooldownGuard.java \
  test/org/gingerbread/cartracker/CoreLogicTest.java
java -cp build/test-classes org.gingerbread.cartracker.CoreLogicTest
```

---

## Publishing a Built APK to GitHub Releases

### Option A: Using GitHub CLI (`gh`)

1. Build your signed release APK (e.g. `build/gingerbread-car-tracker.apk`).
2. Tag and create a release with the attached APK:
   ```bash
   gh release create v1.0.0 build/gingerbread-car-tracker.apk \
     --title "Gingerbread Car Tracker v1.0.0" \
     --notes "Initial Android 2.3 (API 9-10) release. Signed with APK Signature Scheme v1 (JAR / SHA1withRSA)."
   ```

### Option B: Manual Upload via GitHub Web UI

1. Open your repository on GitHub and click **Releases** → **Draft a new release**.
2. Enter a tag (e.g., `v1.0.0`) and release title.
3. Drag and drop `build/gingerbread-car-tracker.apk` into the **Attach binaries** box.
4. Click **Publish release**.

---

## License

MIT — see [LICENSE](LICENSE).
