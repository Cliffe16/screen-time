# Screen Time

A small, private, offline Android app that blocks distracting apps and websites. No accounts, no tracking, no paywall.

## How it works

A foreground service (`MonitorService`) tracks active foreground apps using `UsageStatsManager` events and opens a full-screen pause screen (`BlockActivity`) when a rule matches. Turning on **Enhanced Protection** (`GuardAccessibilityService`) adds instant blocking across all visible windows (including split-screen, Samsung Pop-up view, and PiP), tamper protection in Settings/Package Installer/Device Care/Date & Time, and website blocking in major Android browsers.

**Rules, in priority order** (`Rules.kt`):

1. **Exempt apps are never blocked:** this app, your home screen apps, Settings, and the default phone app (plus essential utilities like Calculator, Calendar, Contacts, Files, Maps, Camera, and Clock in Allow-list mode).
2. **Focus session:** while a session is running, targeted apps stay closed. Optional **Strict mode** disables ending early until time is up.
3. **Schedule:** inside an active enabled schedule window, its custom app list (or the Focus app list) is blocked. Overnight windows (e.g. `22:00–07:00`) belong to the day they started. Schedules also support **Strict mode**.
4. **Daily time limit reached:** once an app's cumulative foreground time today hits its daily minutes cap, it stays closed until tomorrow.
5. **Pass:** tapping **Open for X minutes** lets the app through for its configured duration and schedules an expiry alarm to re-block right on timeout.
6. **Daily opens limit / Pause screen:** an app with an opens-per-day cap asks first (with a configurable `0 / 5 / 10 / 15s` mindful countdown). Once today's opens run out, the app stays closed until tomorrow — exhausted limits cannot be raised, deleted, or bypassed via backup import or clock rollback.

**Also included:**
- **Website blocking:** block domains and subdomains inside Chrome, Samsung Internet, Firefox, Brave, Edge, Opera, DuckDuckGo, and Vivaldi (24/7 or during focus/schedules).
- **Usage analytics:** 7-day interactive screen time bar chart, 7-day average, daily pickup counts, and per-app time + open counts.
- **Home screen widget:** live focus/schedule status, today's screen time, and 1-tap 30m Focus start.
- **Settings:** System / Light / Dark theme, mindful countdown duration, Enhanced Protection & Samsung battery shortcuts, and local JSON backup export/import.
- **Reliability:** auto-restart on boot/update/clock change (`BootReceiver`), exact pass-expiry alarms, and a high-priority notification fallback if Android blocks a background launch.

## Install

Requires **Android 8.0 (API 26) or newer**.

### Option 1: Build and install over USB (recommended)

**Prerequisites:** JDK 17+, Android SDK (platform 36/37), and `adb` (Android Platform-Tools).

1. Clone the repository and point Gradle at your Android SDK:
   ```bash
   git clone https://github.com/Cliffe16/screen-time.git
   cd screen-time
   ```
   Create `local.properties` in the repo root (ignored by Git):
   ```properties
   sdk.dir=/path/to/android-sdk
   ```
   *(On Windows, escape backslashes, e.g. `sdk.dir=D\:\\Tools\\android-sdk`.)*

2. Build the debug APK and run unit tests:
   ```bash
   # macOS / Linux
   ./gradlew :app:testDebugUnitTest :app:assembleDebug

   # Windows (PowerShell / CMD)
   .\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
   ```
   The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

3. Enable **USB debugging** on your phone (*Settings → Developer options → USB debugging*), connect via USB, and install:
   ```bash
   adb devices
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```
   *(Using `-r` upgrades in-place without losing your saved schedules, limits, or permissions.)*

### Option 2: Sideload the APK directly on your phone

1. Copy `app/build/outputs/apk/debug/app-debug.apk` to your phone.
2. Open the APK in your file manager and allow **Install unknown apps** if prompted.
3. **Android 13+ / Samsung One UI note:** Android restricts Accessibility permissions for sideloaded APKs by default. Before turning on **Enhanced Protection**, open **Settings → Apps → Screen Time**, tap the **⋮** menu in the top-right corner, and tap **Allow restricted settings**.

## First-Run Setup

1. Open **Screen Time** and grant **Usage access** and **Display over other apps** when prompted (plus **Notifications** on Android 13+).
2. Tap the **Settings** gear icon inside the app and:
   - Turn on **Enhanced Protection** (Accessibility Service) for instant blocking, split-screen/pop-up protection, Settings/Date-Time tamper locking, and website blocking.
   - Tap **Allow unrestricted background** (on Samsung phones, also verify *Settings → Apps → Screen Time → Battery → Unrestricted* so One UI never puts the blocker to sleep).
3. *(Optional)* Long-press your home screen → **Widgets** → add **Screen Time** for 1-tap 30m Focus.
