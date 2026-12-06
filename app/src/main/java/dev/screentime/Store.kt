package dev.screentime

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
    }

    @Synchronized
    fun update(ctx: Context, change: (State) -> State): State = change(load(ctx)).also { save(ctx, it) }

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

    fun label(ctx: Context, pkg: String): String = try {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        pkg
    }

    private fun packagesFor(ctx: Context, category: String): Set<String> =
        ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
            .map { it.activityInfo.packageName }.toSet()

    private fun encode(s: State) = JSONObject().apply {
        put("mode", s.mode.name)
        put("selected", JSONArray(s.selected.toList()))
        put("sessionEndsAt", s.sessionEndsAt)
        put("schedules", JSONArray(s.schedules.map {
            JSONObject().put("id", it.id).put("start", it.startMin).put("end", it.endMin).put("days", JSONArray(it.days.toList()))
        }))
        put("intentions", JSONObject().apply {
            s.intentions.forEach { (pkg, i) -> put(pkg, JSONObject().put("opens", i.opensPerDay).put("minutes", i.minutesPerOpen)) }
        })
        put("opensDay", s.opensDay)
        put("opensToday", JSONObject(s.opensToday))
        put("passes", JSONObject(s.passes))
    }

    private fun decode(o: JSONObject) = State(
        mode = Mode.valueOf(o.optString("mode", Mode.BLOCK_LIST.name)),
        selected = o.optJSONArray("selected").strings().toSet(),
        sessionEndsAt = o.optLong("sessionEndsAt"),
        schedules = o.optJSONArray("schedules").objects().map {
            Schedule(it.getString("id"), it.getInt("start"), it.getInt("end"), it.getJSONArray("days").ints().toSet())
        },
        intentions = o.optJSONObject("intentions").entries { i -> Intention(i.getInt("opens"), i.getInt("minutes")) },
        opensDay = o.optString("opensDay"),
        opensToday = o.optJSONObject("opensToday").numbers().mapValues { it.value.toInt() },
        passes = o.optJSONObject("passes").numbers(),
    )

    private fun JSONArray?.strings() = if (this == null) emptyList() else List(length()) { getString(it) }
    private fun JSONArray?.ints() = if (this == null) emptyList() else List(length()) { getInt(it) }
    private fun JSONArray?.objects() = if (this == null) emptyList() else List(length()) { getJSONObject(it) }
    private fun <T> JSONObject?.entries(f: (JSONObject) -> T): Map<String, T> =
        if (this == null) emptyMap() else keys().asSequence().associateWith { f(getJSONObject(it)) }
    private fun JSONObject?.numbers(): Map<String, Long> =
        if (this == null) emptyMap() else keys().asSequence().associateWith { getLong(it) }
}
