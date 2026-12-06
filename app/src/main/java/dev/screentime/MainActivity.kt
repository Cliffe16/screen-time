package dev.screentime

import android.app.Activity
import android.app.AppOpsManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.util.UUID

/** Setup screen: permissions, protection on/off, mode, focus session, per-app picks and limits, schedules. */
class MainActivity : Activity() {
    private lateinit var root: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 40, 40, 40) }
        setContentView(ScrollView(this).apply { addView(root) })
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 0)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        root.removeAllViews()
        val state = Store.load(this)

        header("Permissions")
        val usage = hasUsageAccess()
        val overlay = Settings.canDrawOverlays(this)
        button(if (usage) "Usage access: granted" else "Grant usage access") {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        button(if (overlay) "Display over other apps: granted" else "Allow display over other apps") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }

        header("Protection")
        button("Start protection") {
            if (!usage || !overlay) toast("Grant both permissions first") else MonitorService.start(this)
        }
        button("Stop protection") { MonitorService.stop(this) }

        header("Mode")
        root.addView(RadioGroup(this).apply {
            val block = RadioButton(context).apply { id = View.generateViewId(); text = "Block list: block the apps I tick" }
            val allow = RadioButton(context).apply { id = View.generateViewId(); text = "Allow list: block everything except the apps I tick" }
            addView(block); addView(allow)
            check(if (state.mode == Mode.BLOCK_LIST) block.id else allow.id)
            setOnCheckedChangeListener { _, id ->
                Store.update(context) { it.copy(mode = if (id == block.id) Mode.BLOCK_LIST else Mode.ALLOW_LIST) }
            }
        })

        header("Focus session")
        if (state.sessionEndsAt > System.currentTimeMillis()) {
            text("Running until ${DateFormat.getTimeInstance(DateFormat.SHORT).format(state.sessionEndsAt)}")
            button("End session") { Store.update(this) { it.copy(sessionEndsAt = 0L) }; render() }
        } else {
            val minutes = number("Minutes", "30")
            button("Start session") {
                val m = minutes.text.toString().toIntOrNull()
                if (m == null || m !in 1..24 * 60) return@button toast("Enter 1 to 1440 minutes")
                Store.update(this) { it.copy(sessionEndsAt = System.currentTimeMillis() + m * 60_000L) }
                render()
            }
        }

        header("Apps")
        text("Tick apps for your session and schedules. Opens/day adds a daily limit with a pause screen.")
        Store.launcherApps(this).map { it to Store.label(this, it) }.sortedBy { it.second.lowercase() }.forEach { (pkg, name) ->
            appRow(pkg, name, state)
        }

        header("Schedules")
        state.schedules.forEach { s ->
            val days = s.days.sorted().joinToString(" ") { DAY_NAMES[it - 1] }
            button("${hhmm(s.startMin)}–${hhmm(s.endMin)}  $days  (remove)") {
                Store.update(this) { st -> st.copy(schedules = st.schedules.filter { it.id != s.id }) }
                render()
            }
        }
        addScheduleForm()
    }

    private fun appRow(pkg: String, name: String, state: State) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(CheckBox(this).apply {
            text = name
            isChecked = pkg in state.selected
            setOnCheckedChangeListener { _, on ->
                Store.update(context) { it.copy(selected = if (on) it.selected + pkg else it.selected - pkg) }
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(EditText(this).apply {
            hint = "opens/day"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(state.intentions[pkg]?.opensPerDay?.toString() ?: "")
            setOnFocusChangeListener { _, focused ->
                if (focused) return@setOnFocusChangeListener
                val opens = text.toString().toIntOrNull()?.takeIf { it in 0..100 }
                Store.update(context) {
                    it.copy(intentions = if (opens == null) it.intentions - pkg else it.intentions + (pkg to Intention(opens, MINUTES_PER_OPEN)))
                }
            }
        })
        root.addView(row)
    }

    private fun addScheduleForm() {
        val start = time("Start (HH:MM)", "22:00")
        val end = time("End (HH:MM)", "07:00")
        val days = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val boxes = DAY_NAMES.map { d -> CheckBox(this).apply { text = d; isChecked = true }.also { days.addView(it) } }
        root.addView(days)
        button("Add schedule") {
            val s = parseTime(start.text.toString())
            val e = parseTime(end.text.toString())
            val picked = boxes.indices.filter { boxes[it].isChecked }.map { it + 1 }.toSet()
            if (s == null || e == null || s == e || picked.isEmpty()) return@button toast("Check the times and pick at least one day")
            Store.update(this) { it.copy(schedules = it.schedules + Schedule(UUID.randomUUID().toString(), s, e, picked)) }
            render()
        }
    }

    @Suppress("DEPRECATION")
    private fun hasUsageAccess(): Boolean {
        val ops = getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
        } else {
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun header(t: String) = root.addView(TextView(this).apply { text = t; textSize = 20f; setPadding(0, 32, 0, 8) })
    private fun text(t: String) = root.addView(TextView(this).apply { text = t })
    private fun button(t: String, onClick: () -> Unit) = root.addView(Button(this).apply { text = t; setOnClickListener { onClick() } })
    private fun number(hint: String, value: String) = EditText(this).apply {
        this.hint = hint; setText(value); inputType = InputType.TYPE_CLASS_NUMBER
    }.also { root.addView(it) }
    private fun time(hint: String, value: String) = EditText(this).apply {
        this.hint = hint; setText(value); inputType = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME
    }.also { root.addView(it) }
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    companion object {
        // shortcut: one fixed length per open; make it per app if users ask.
        private const val MINUTES_PER_OPEN = 5
        private val DAY_NAMES = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

        fun parseTime(s: String): Int? {
            val m = Regex("""^(\d{1,2}):(\d{2})$""").find(s.trim()) ?: return null
            val (h, min) = m.destructured
            return if (h.toInt() in 0..23 && min.toInt() in 0..59) h.toInt() * 60 + min.toInt() else null
        }

        fun hhmm(minutes: Int) = "%02d:%02d".format(minutes / 60, minutes % 60)
    }
}
