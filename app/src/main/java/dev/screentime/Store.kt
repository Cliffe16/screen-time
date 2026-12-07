package dev.screentime

import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.telecom.TelecomManager
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Persists [State] as one JSON string in SharedPreferences, and reads device facts the rules need. */
object Store {
    private const val PREFS = "screen_time"
    private const val KEY = "state"

    @Synchronized
    fun load(ctx: Context): State {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return State()
        // A corrupt or older value falls back to defaults rather than crashing the blocker.
        return runCatching { decode(JSONObject(raw)) }.getOrDefault(State())
    }

    @Synchronized
    fun save(ctx: Context, state: State) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, encode(state).toString()).apply()
        FocusWidgetProvider.refreshAll(ctx)
    }

    @Synchronized
    fun update(ctx: Context, change: (State) -> State): State = change(load(ctx)).also { save(ctx, it) }

    fun exportJson(ctx: Context): String = encode(load(ctx)).toString(2)

    fun importJson(ctx: Context, raw: String): Result<State> = runCatching {
        val current = load(ctx)
        val usage = if (hasUsageAccess(ctx)) runCatching { UsageStatsHelper.todayUsageMillis(ctx) }.getOrDefault(emptyMap()) else emptyMap()
        require(!Rules.isTamperGuardActive(current, now(), usage)) {
            "Cannot restore backup while strict mode is active or a daily limit is reached."
        }
        val parsed = decode(JSONObject(raw))
        save(ctx, parsed)
        parsed
    }

    fun now(): Now {
        val c = Calendar.getInstance()
        return Now(c.timeInMillis, c.get(Calendar.DAY_OF_WEEK), c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE))
    }

    fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(System.currentTimeMillis())

    fun launcherApps(ctx: Context): Set<String> = packagesFor(ctx, Intent.CATEGORY_LAUNCHER) - ctx.packageName

    /** Apps that are never blocked: this app, home screens, Settings and the phone app. */
    fun exemptApps(ctx: Context): Set<String> {
        val dialer = ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
        val settings = ctx.packageManager.resolveActivity(Intent(Settings.ACTION_SETTINGS), 0)?.activityInfo?.packageName
        return packagesFor(ctx, Intent.CATEGORY_HOME) + setOfNotNull(ctx.packageName, dialer, settings, "com.android.settings")
    }

    /** Essential utilities kept accessible in allow-list mode (calculator, calendar, contacts, files, maps, camera, clock, dialer). */
    fun essentialApps(ctx: Context): Set<String> {
        val intents = listOf(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CONTACTS),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_FILES),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MAPS),
            Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE),
            Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS),
            Intent(Intent.ACTION_DIAL),
            Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q=")),
        )
        return intents.flatMap { i ->
            runCatching { ctx.packageManager.queryIntentActivities(i, 0).map { it.activityInfo.packageName } }
                .getOrDefault(emptyList())
        }.toSet()
    }

    fun label(ctx: Context, pkg: String): String = try {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        pkg
    }

    @Suppress("DEPRECATION")
    fun hasUsageAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        } else {
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun isAccessibilityEnabled(ctx: Context): Boolean {
        val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val target = ComponentName(ctx, GuardAccessibilityService::class.java).flattenToString()
        val shortTarget = ComponentName(ctx, GuardAccessibilityService::class.java).flattenToShortString()
        return enabled.split(':').any { it.equals(target, ignoreCase = true) || it.equals(shortTarget, ignoreCase = true) }
    }

    fun isBatteryExempt(ctx: Context): Boolean =
        ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) == true

    private fun packagesFor(ctx: Context, category: String): Set<String> =
        ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
            .map { it.activityInfo.packageName }.toSet()

    internal fun encode(s: State) = JSONObject().apply {
        put("mode", s.mode.name)
        put("selected", JSONArray(s.selected.toList()))
        put("sessionEndsAt", s.sessionEndsAt)
        put("sessionStrict", s.sessionStrict)
        put("schedules", JSONArray(s.schedules.map { sc ->
            JSONObject()
                .put("id", sc.id)
                .put("start", sc.startMin)
                .put("end", sc.endMin)
                .put("days", JSONArray(sc.days.toList()))
                .put("name", sc.name)
                .put("enabled", sc.enabled)
                .put("strict", sc.strict)
                .put("skipUntil", sc.skipUntil)
                .apply {
                    sc.mode?.let { put("mode", it.name) }
                    sc.apps?.let { put("apps", JSONArray(it.toList())) }
                }
        }))
        put("intentions", JSONObject().apply {
            s.intentions.forEach { (pkg, i) ->
                put(
                    pkg,
                    JSONObject()
                        .put("opens", i.opensPerDay)
                        .put("minutes", i.minutesPerOpen)
                        .put("dailyLimit", i.dailyMinutesLimit)
                        .put("streak", i.streak),
                )
            }
        })
        put("opensDay", s.opensDay)
        put("opensToday", JSONObject(s.opensToday))
        put("passes", JSONObject(s.passes))
        put("brokenToday", JSONArray(s.brokenToday.toList()))
        put("blockedDomains", JSONArray(s.blockedDomains.toList()))
        put("blockWebsitesAlways", s.blockWebsitesAlways)
        put("themeMode", s.themeMode.name)
        put("shieldCountdownSec", s.shieldCountdownSec)
    }

    internal fun decode(o: JSONObject) = State(
        mode = runCatching { Mode.valueOf(o.optString("mode", Mode.BLOCK_LIST.name)) }.getOrDefault(Mode.BLOCK_LIST),
        selected = o.optJSONArray("selected").strings().toSet(),
        sessionEndsAt = o.optLong("sessionEndsAt"),
        sessionStrict = o.optBoolean("sessionStrict", false),
        schedules = o.optJSONArray("schedules").objects().map { sc ->
            val modeStr = sc.optString("mode", "")
            val customMode = modeStr.takeIf { it.isNotEmpty() }?.let { runCatching { Mode.valueOf(it) }.getOrNull() }
            val customApps = if (sc.has("apps") && !sc.isNull("apps")) sc.optJSONArray("apps").strings().toSet() else null
            Schedule(
                id = sc.getString("id"),
                startMin = sc.getInt("start"),
                endMin = sc.getInt("end"),
                days = sc.getJSONArray("days").ints().toSet(),
                name = sc.optString("name", ""),
                enabled = sc.optBoolean("enabled", true),
                strict = sc.optBoolean("strict", false),
                skipUntil = sc.optLong("skipUntil", 0L),
                mode = customMode,
                apps = customApps,
            )
        },
        intentions = o.optJSONObject("intentions").entries { i ->
            Intention(
                opensPerDay = i.optInt("opens", 3),
                minutesPerOpen = i.optInt("minutes", 5),
                dailyMinutesLimit = i.optInt("dailyLimit", 0),
                streak = i.optInt("streak", 0),
            )
        },
        opensDay = o.optString("opensDay"),
        opensToday = o.optJSONObject("opensToday").numbers().mapValues { it.value.toInt() },
        passes = o.optJSONObject("passes").numbers(),
        brokenToday = o.optJSONArray("brokenToday").strings().toSet(),
        blockedDomains = o.optJSONArray("blockedDomains").strings().mapNotNull(Rules::normalizeDomain).toSet(),
        blockWebsitesAlways = o.optBoolean("blockWebsitesAlways", true),
        themeMode = runCatching { ThemeMode.valueOf(o.optString("themeMode", ThemeMode.SYSTEM.name)) }.getOrDefault(ThemeMode.SYSTEM),
        shieldCountdownSec = o.optInt("shieldCountdownSec", 5).coerceIn(0, 30),
    )

    private fun JSONArray?.strings() = if (this == null) emptyList() else List(length()) { getString(it) }
    private fun JSONArray?.ints() = if (this == null) emptyList() else List(length()) { getInt(it) }
    private fun JSONArray?.objects() = if (this == null) emptyList() else List(length()) { getJSONObject(it) }
    private fun <T> JSONObject?.entries(f: (JSONObject) -> T): Map<String, T> =
        if (this == null) emptyMap() else keys().asSequence().associateWith { f(getJSONObject(it)) }
    private fun JSONObject?.numbers(): Map<String, Long> =
        if (this == null) emptyMap() else keys().asSequence().associateWith { getLong(it) }
}
