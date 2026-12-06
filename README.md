# Screen Time

A small Android app that blocks distracting apps. It doesn't need Accessibility or Device Admin.

## How it works

A foreground service checks which app is in front about once a second, using `UsageStatsManager` events. If a rule matches, it opens a full-screen block screen over that app. The "display over other apps" permission is what lets it open that screen from the background.

**Rules, in priority order** (`Rules.kt`):

1. **Exempt apps are never blocked:** this app, your home screen apps, Settings and the default phone app.
2. **Pass:** if you tapped "Open anyway" recently, the app is let through for the length of one open.
3. **Focus session:** while a session is running, the apps it targets are blocked.
4. **Schedule:** inside an active schedule window, the same apps are blocked. A window like 22:00–07:00 runs overnight, and the hours after midnight count toward the day it started.
5. **Daily limit reached:** an app with an opens-per-day limit that has used all of today's opens.
6. **Pause screen:** an app with an opens-per-day limit asks first, and "Open anyway" uses one open for 5 minutes.

**Which apps a session or schedule targets:**
- **Block list:** the apps you tick.
- **Allow list:** every app in your launcher except the ones you tick.

Back on the block screen always goes to the home screen.

## Setup

1. Install the app and open Screen Time.
2. Grant **Usage access** and **Display over other apps**.
3. Tick apps, set opens/day limits or add schedules, then tap **Start protection**.

## Build

Requires JDK 17+ and the Android SDK (platform 36).

```
gradle :app:assembleDebug   # APK in app/build/outputs/apk/debug/
gradle :app:testDebugUnitTest
```

## Not included

- Starting automatically after a reboot
- Accounts and sync
- Streaks or rewards
- Separate app lists for each schedule
- Different open lengths for each app
- A notification fallback for when Android won't open the block screen from the background
