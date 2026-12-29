[🇬🇧 English](README.md) | [🇹🇷 Türkçe](README.tr.md)

# PulseGuard

![Version](https://img.shields.io/badge/version-v1.5.1-red)
![Platform](https://img.shields.io/badge/platform-Wear%20OS%204%2F5%2F6%2F7%20%26%20Android-blue)
![Tech](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-purple)

**PulseGuard** is a dual-module emergency safety application for **Wear OS** smartwatches (`:wear`) and paired **Android** smartphones (`:mobile`). It monitors wrist-worn heart rate and motion sensors in the background to detect potential emergencies—such as hard falls, prolonged immobility with missing pulse readings, or critical heart rate anomalies—and automatically dispatches GPS-tagged emergency SMS alerts via the paired phone if the wearer does not cancel the countdown.

### What's New in `v1.5.1`
- **Nova Watch Hub Bridge:** Signature-protected `HubBridgeReceiver` and dual-relay `EmergencySender` allowing the unified **Nova Watch Hub** (`com.nova.watchhub`) phone app to handle emergency SMS, fresh GPS, telemetry, and watch ACKs.
- **Domain Telemetry Client:** Optional HTTPS `/verify` and `/api/telemetry` forwarding for self-hosted monitoring endpoints.

---

## Key Features

### Wear OS Watch App (`:wear`)
- **Fall & Immobility Detection:** Uses the accelerometer to detect hard impacts (`>= 26 m/s²`) followed by `15 seconds` of stillness, and monitors sustained stationary states.
- **Battery-Friendly Heart Rate Monitoring:** Uses low-latency off-body wrist detection (`TYPE_LOW_LATENCY_OFFBODY_DETECT`) and periodic short PPG heart rate probes (`<= 10s` per probe) to conserve battery and avoid sensor lockups.
- **Emergency Trigger Conditions:**
  - **Hard Fall:** High-impact spike followed by post-fall immobility.
  - **No Pulse / Unresponsive:** Watch is on the wrist, stationary for `>= 30s`, and `2` consecutive heart rate probes fail to obtain a valid reading.
  - **Critical Heart Rate:** Heart rate `< 40 BPM` or `>= 165 BPM` confirmed across `2` consecutive probes while stationary.
- **Audio & Haptic Countdown Alert (`AlertActivity`):** Launches over the lock screen with loud alarm tones (`STREAM_ALARM`) and strong waveform vibration (`USAGE_ALARM`), counting down `120 seconds` (`15 seconds` for test alerts).
- **Accidental Cancellation Protection:** Requires a `2.5-second` press-and-hold gesture to dismiss the alert, preventing unintended cancellations.
- **Auto-Start & Resilient Delivery:** Automatically resumes monitoring after device reboot (`BootReceiver`) and retries emergency signal transmission up to `5` times over the Wearable Data Layer if Bluetooth reconnects.

### Android Phone Companion (`:mobile`)
- **Automatic GPS Emergency SMS:** Listens for emergency signals from the watch (`EmergencyWearListenerService`) and sends multi-part SMS alerts to all configured contacts with the wearer's name, alert reason, timestamp, and current or last-known GPS coordinates (including a map link).
- **One-Tap Contact Selection:** Add emergency contacts directly from the phone's Contacts app with a single tap, or enter names and phone numbers manually.
- **Watch Connection & Test Tools:** Check live Bluetooth/Wearable connection status, send a **Test SMS** directly from the phone (or trigger a 15-second **Test Alert** from the watch), and inspect the **Recent Event History** log.

---

## Requirements

- **Smartwatch:** Wear OS 4, Wear OS 5, or Wear OS 6 (`minSdk = 30`, `targetSdk = 36`) with heart rate, off-body, and accelerometer sensors.
- **Smartphone:** Android 8.0+ (`minSdk = 26`, `targetSdk = 35`) paired with the watch via the Wear OS companion / Google Play Services, with active cellular SMS capability and GPS/Location services.
- **Build Toolchain (from source):**
  - JDK 17
  - Android SDK (Compile SDK 36)
  - Gradle Wrapper included (`Gradle 9.7.1`, AGP `9.3.0`, Kotlin `2.2.10`)

---

## Build & Installation from Scratch

1. **Clone the repository and enter the project directory:**
   ```bash
   git clone <repository-url>
   cd PulseGuard
   ```

2. **Configure Android SDK location** (if `ANDROID_HOME` is not already set in your environment):
   ```bash
   echo "sdk.dir=/path/to/Android/Sdk" > local.properties
   ```

3. **Build the release APKs for both Wear OS and Android:**
   ```bash
   ./gradlew assembleRelease
   ```
   The generated APKs will be located at:
   - Watch: `wear/build/outputs/apk/release/wear-release-unsigned.apk` (or signed release APK if signing is configured)
   - Phone: `mobile/build/outputs/apk/release/mobile-release-unsigned.apk`

   > **Tip:** For local testing without configuring a release keystore, you can build debug APKs with `./gradlew assembleDebug`.

4. **Install on your phone and watch via ADB:**
   ```bash
   # Install on paired Android phone
   adb -s <phone-device-id> install -r mobile/build/outputs/apk/debug/mobile-debug.apk

   # Install on Wear OS watch (via Wi-Fi / BT ADB debugging)
   adb -s <watch-device-id> install -r wear/build/outputs/apk/debug/wear-debug.apk
   ```
   *(Replace with your signed release APK paths when installing release builds.)*

5. **Initial Setup:**
   - Open **PulseGuard** on the Android phone, grant **SMS**, **Location**, and **Notification** permissions, set your name, and add at least one emergency contact.
   - Open **PulseGuard** on the Wear OS watch, tap **Start Monitoring**, and grant the prompted health/heart-rate, background health, and notification permissions.

---

## Required Permissions

### Wear OS Watch (`:wear`)
| Permission | Purpose |
| :--- | :--- |
| `BODY_SENSORS` / `health.READ_HEART_RATE` | Read heart rate sensor data (API < 36 uses `BODY_SENSORS`; Wear OS 6 / API 36+ uses `READ_HEART_RATE`). |
| `BODY_SENSORS_BACKGROUND` / `health.READ_HEALTH_DATA_IN_BACKGROUND` | Continue periodic heart rate checks while the screen is off or in the background. |
| `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_HEALTH` | Keep the health monitoring service active reliably. |
| `POST_NOTIFICATIONS` & `USE_FULL_SCREEN_INTENT` | Display monitoring status and launch the full-screen emergency countdown over the lock screen. |
| `VIBRATE` & `WAKE_LOCK` | Trigger strong alarm vibrations and keep the CPU awake briefly during sensor probes and alerts. |
| `RECEIVE_BOOT_COMPLETED` | Automatically restart monitoring after the watch reboots. |

### Android Phone (`:mobile`)
| Permission | Purpose |
| :--- | :--- |
| `SEND_SMS` | Automatically dispatch emergency and test SMS messages to saved contacts. |
| `ACCESS_FINE_LOCATION` & `ACCESS_COARSE_LOCATION` | Attach current or last-known GPS coordinates to outgoing emergency SMS alerts. |
| `POST_NOTIFICATIONS` | Show delivery status notifications for sent or failed emergency SMS alerts (Android 13+). |

---

## Medical Disclaimer

> **IMPORTANT:** PulseGuard is **not** a certified medical device and is not intended to diagnose, treat, cure, or prevent any medical condition. Sensor accuracy, Bluetooth connectivity, battery optimization, and cellular carrier availability can affect detection and SMS delivery. Do not rely on this application as a sole life-safety system; always contact local emergency services directly in life-threatening situations.

---

## Version

Current release: **`v1.4.4`** (`versionCode = 10`)
