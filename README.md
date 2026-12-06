# Screen Time

A small, private, offline Android app that blocks distracting apps and websites. No accounts, no tracking, no paywall.

## How it works

A foreground service checks which app is in front once a second using `UsageStatsManager` events and opens a full-screen pause screen (`BlockActivity`) when a rule matches. Turning on optional **Enhanced Protection** (Accessibility Service) adds instant blocking, strict-mode tamper protection in Settings/Package Installer, and website blocking in major Android browsers.

**Rules, in priority order** (`Rules.kt`):

1. **Exempt apps are never blocked:** this app, your home screen apps, Settings and the default phone app.
2. **Focus session:** while a session is running, the apps it targets are blocked. Optional **Strict mode** disables ending early and (with Enhanced Protection) guards against force-stop, uninstall, or revoking permissions until time is up.
3. **Schedule:** inside an active enabled schedule window, its custom app list (or the Focus app list) is blocked. Overnight windows (e.g. 22:00–07:00) count toward the day they started. Schedules can also enable **Strict mode**.
4. **Daily time limit reached:** an app whose cumulative foreground usage today meets its daily minutes cap stays closed until tomorrow.
5. **Pass:** if you tapped "Open anyway" recently, the app is let through for its configured open length.
6. **Daily opens limit / Pause screen:** an app with an opens-per-day cap asks first (with an optional 5–15s mindful countdown), and "Open anyway" uses one open for its configured duration.

**Also included:**
- **Website blocking:** block domains (and subdomains) inside Chrome, Samsung Internet, Firefox, Brave, Edge, Opera, DuckDuckGo, and Vivaldi — either 24/7 or only during active focus/schedules.
- **Usage analytics:** 7-day interactive screen time bar chart, daily pickup counts, and per-app duration + open counts.
- **Home screen widget:** live focus/schedule status, today's screen time, and 1-tap 30m Focus start.
- **Settings:** System/Light/Dark theme, mindful countdown duration, Enhanced Protection & Samsung battery optimization shortcuts, and local JSON backup export/import.
- **Reliability:** auto-restart on boot/update/clock change (`BootReceiver`) and high-priority notification fallback if Android blocks a background shield launch.

## Setup

1. Install the app and open Screen Time.
2. Grant **Usage access** and **Display over other apps**.
3. *(Optional)* Open **Settings** inside the app to enable **Enhanced Protection** (Accessibility) for instant blocking, strict-mode Settings lock, and website blocking, and exempt Screen Time from battery optimization.

## Build

Requires JDK 17+ and the Android SDK (platform 36/37).

```
./gradlew :app:assembleDebug   # APK in app/build/outputs/apk/debug/
./gradlew :app:testDebugUnitTest
```
