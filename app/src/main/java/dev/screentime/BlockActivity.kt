package dev.screentime

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private data class BlockRequest(val pkg: String, val shield: Shield, val domain: String?, val seq: Long)

/** Full-screen pause shown over a blocked app or website. Back and the main button both leave to the home screen. */
class BlockActivity : ComponentActivity() {
    private var request by mutableStateOf<BlockRequest?>(null)
    private var currentState by mutableStateOf(State())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        onBackPressedDispatcher.addCallback(this) { goHome() }
        currentState = Store.load(this)
        if (!read(intent)) return finish()
        setContent {
            ScreenTimeTheme(currentState.themeMode) {
                request?.let { req ->
                    BlockScreen(
                        req = req,
                        state = currentState,
                        onLeave = ::goHome,
                        onOpenAnyway = { openAnyway(req.pkg) },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isVisible = true
        currentState = Store.load(this)
        if (isInMultiWindowMode) goHome()
    }

    override fun onPause() {
        isVisible = false
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        currentState = Store.load(this)
        if (!read(intent)) finish()
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        if (isInMultiWindowMode) goHome()
    }

    private fun read(intent: Intent): Boolean {
        val pkg = intent.getStringExtra(EXTRA_PKG) ?: return false
        val shield = runCatching { Shield.valueOf(intent.getStringExtra(EXTRA_SHIELD)!!) }.getOrNull() ?: return false
        val domain = intent.getStringExtra(EXTRA_DOMAIN)
        request = BlockRequest(pkg, shield, domain, System.nanoTime())
        return true
    }

    private fun openAnyway(pkg: String) {
        val now = Store.now()
        val latest = Store.load(this)
        val usage = if (Store.hasUsageAccess(this)) runCatching { UsageStatsHelper.todayUsageMillis(this) }.getOrDefault(emptyMap()) else emptyMap()
        // Re-check live rules so a stale screen can never bypass a newly active session, schedule, or time limit.
        val liveShield = Rules.shield(pkg, latest, now, Store.launcherApps(this), Store.exemptApps(this), usage, Store.essentialApps(this))
        if (liveShield != Shield.INTENTION) {
            currentState = latest
            if (liveShield != null) request = BlockRequest(pkg, liveShield, null, System.nanoTime()) else goHome()
            return
        }
        val granted = Store.update(this) { Rules.useOpen(it, pkg, now.millis) ?: it }
        val expiry = granted.passes[pkg] ?: 0L
        if (expiry <= now.millis) return goHome()
        // Schedule an exact wakeup when this pass times out so Doze can never let the app stay open past expiry.
        BootReceiver.schedulePassExpiry(this, pkg, expiry)
        packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        finish()
    }

    private fun goHome() {
        GuardAccessibilityService.collapseToHome()
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        @Volatile
        var isVisible: Boolean = false
            private set

        private const val EXTRA_PKG = "pkg"
        private const val EXTRA_SHIELD = "shield"
        private const val EXTRA_DOMAIN = "domain"

        fun intent(ctx: Context, pkg: String, shield: Shield, domain: String? = null): Intent =
            Intent(ctx, BlockActivity::class.java)
                .putExtra(EXTRA_PKG, pkg)
                .putExtra(EXTRA_SHIELD, shield.name)
                .apply { if (domain != null) putExtra(EXTRA_DOMAIN, domain) }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}

@Composable
private fun BlockScreen(
    req: BlockRequest,
    state: State,
    onLeave: () -> Unit,
    onOpenAnyway: () -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val name = Store.label(ctx, req.pkg)
    val now = Store.now()
    val shield = req.shield

    var countdown by remember(req.seq) { mutableIntStateOf(if (shield == Shield.INTENTION) state.shieldCountdownSec else 0) }
    LaunchedEffect(req.seq, state.shieldCountdownSec) {
        if (shield != Shield.INTENTION) return@LaunchedEffect
        var left = state.shieldCountdownSec
        countdown = left
        while (left > 0) {
            delay(1_000L)
            left--
            countdown = left
        }
    }

    val (headline, body) = when (shield) {
        Shield.SESSION -> {
            val strictNote = if (state.sessionStrict) " Strict mode is on." else ""
            "$name is closed while you focus" to
                "Your focus session ends at ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(state.sessionEndsAt)}.$strictNote"
        }
        Shield.SCHEDULE -> {
            val s = Rules.activeScheduleFor(req.pkg, state, now, Store.launcherApps(ctx), Store.essentialApps(ctx))
                ?: state.schedules.firstOrNull { Rules.scheduleActive(it, now.dayOfWeek, now.minuteOfDay, now.millis) }
            val title = s?.name?.takeIf { it.isNotBlank() }?.let { "\"$it\"" } ?: "your schedule"
            "$name is closed for $title" to (s?.let { "It opens again at ${hhmm(it.endMin)}." } ?: "It opens again when the schedule ends.")
        }
        Shield.LIMIT_REACHED -> {
            val streak = state.intentions[req.pkg]?.streak ?: 0
            val suffix = if (streak > 0) " Waiting keeps your $streak-day streak going." else ""
            "That's all of today's opens for $name" to "It opens again tomorrow.$suffix"
        }
        Shield.TIME_LIMIT_REACHED -> {
            val mins = state.intentions[req.pkg]?.dailyMinutesLimit ?: 0
            "Daily time limit reached for $name" to "You've used your ${if (mins > 0) "${mins}m" else "daily"} budget for today. It opens again tomorrow."
        }
        Shield.INTENTION -> {
            val limit = state.intentions[req.pkg]
            val left = if (limit != null) (limit.opensPerDay - Rules.opensToday(state, req.pkg)).coerceAtLeast(0) else 0
            val total = limit?.opensPerDay ?: 0
            val mins = limit?.minutesPerOpen ?: OPEN_MINUTES
            "Open $name?" to "You have $left of $total opens left today. Each one lasts $mins ${if (mins == 1) "minute" else "minutes"}."
        }
        Shield.WEBSITE -> {
            val site = req.domain ?: "This website"
            "$site is blocked" to "Close this tab or leave the browser to stay focused."
        }
        Shield.STRICT_LOCK -> "Protected settings locked" to
            "Force-stopping, clearing data, uninstalling, changing date/time, or revoking permissions is locked until your strict session ends or tomorrow."
    }

    val primaryLabel = when (shield) {
        Shield.INTENTION -> "Not now"
        Shield.WEBSITE -> "Leave browser"
        Shield.STRICT_LOCK -> "Back to home"
        else -> "Close $name"
    }

    Column(
        Modifier.fillMaxSize().background(ShieldColors.Field).safeDrawingPadding().padding(horizontal = 28.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            when (shield) {
                Shield.WEBSITE -> Box(
                    Modifier.size(80.dp).background(ShieldColors.Accent.copy(alpha = 0.16f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Outlined.Language, null, Modifier.size(40.dp), tint = ShieldColors.Accent) }
                Shield.STRICT_LOCK -> Box(
                    Modifier.size(80.dp).background(ShieldColors.Accent.copy(alpha = 0.16f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Outlined.Lock, null, Modifier.size(40.dp), tint = ShieldColors.Accent) }
                else -> AppIcon(req.pkg, 80.dp)
            }
            Spacer(Modifier.height(32.dp))
            Text(headline, style = MaterialTheme.typography.headlineMedium, color = ShieldColors.Ink, textAlign = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            Text(body, style = MaterialTheme.typography.bodyLarge, color = ShieldColors.Muted, textAlign = TextAlign.Center)
        }
        Button(
            onClick = onLeave,
            colors = ButtonDefaults.buttonColors(containerColor = ShieldColors.Accent, contentColor = ShieldColors.Field),
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) { Text(primaryLabel, style = MaterialTheme.typography.titleMedium) }
        if (shield == Shield.INTENTION && state.intentions[req.pkg] != null) {
            val mins = state.intentions.getValue(req.pkg).minutesPerOpen
            val ready = countdown <= 0
            TextButton(
                onClick = onOpenAnyway,
                enabled = ready,
                modifier = Modifier.fillMaxWidth().height(52.dp).padding(top = 4.dp),
            ) {
                Text(
                    if (ready) "Open for $mins ${if (mins == 1) "minute" else "minutes"}" else "Wait ${countdown}s…",
                    color = if (ready) ShieldColors.Ink else ShieldColors.Muted,
                )
            }
        }
    }
}
