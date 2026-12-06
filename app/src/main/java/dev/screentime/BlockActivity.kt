package dev.screentime

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Full-screen pause shown over a blocked app. Back and the main button both leave to the home screen. */
class BlockActivity : ComponentActivity() {
    private var request by mutableStateOf<Pair<String, Shield>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        onBackPressedDispatcher.addCallback(this) { goHome() }
        if (!read(intent)) return finish()
        setContent {
            ScreenTimeTheme {
                request?.let { (pkg, shield) ->
                    BlockScreen(pkg, shield, Store.load(this), onLeave = ::goHome, onOpenAnyway = { openAnyway(pkg) })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!read(intent)) finish()
    }

    private fun read(intent: Intent): Boolean {
        val pkg = intent.getStringExtra(EXTRA_PKG) ?: return false
        val shield = runCatching { Shield.valueOf(intent.getStringExtra(EXTRA_SHIELD)!!) }.getOrNull() ?: return false
        request = pkg to shield
        return true
    }

    private fun openAnyway(pkg: String) {
        val granted = Store.update(this) { Rules.useOpen(it, pkg, System.currentTimeMillis()) ?: it }
        if ((granted.passes[pkg] ?: 0L) <= System.currentTimeMillis()) return goHome()
        packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        finish()
    }

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        private const val EXTRA_PKG = "pkg"
        private const val EXTRA_SHIELD = "shield"

        fun intent(ctx: Context, pkg: String, shield: Shield): Intent = Intent(ctx, BlockActivity::class.java)
            .putExtra(EXTRA_PKG, pkg)
            .putExtra(EXTRA_SHIELD, shield.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}

@Composable
private fun BlockScreen(pkg: String, shield: Shield, state: State, onLeave: () -> Unit, onOpenAnyway: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val name = Store.label(ctx, pkg)
    val now = Store.now()
    val (headline, body) = when (shield) {
        Shield.SESSION -> "$name is closed while you focus" to
            "Your focus session ends at ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(state.sessionEndsAt)}."
        Shield.SCHEDULE -> {
            val s = state.schedules.firstOrNull { Rules.scheduleActive(it, now.dayOfWeek, now.minuteOfDay) }
            "$name is closed for your schedule" to (s?.let { "It opens again at ${hhmm(it.endMin)}." } ?: "It opens again when the schedule ends.")
        }
        Shield.LIMIT_REACHED -> "That's all of today's opens for $name" to "It opens again tomorrow."
        Shield.INTENTION -> {
            val limit = state.intentions.getValue(pkg)
            val left = limit.opensPerDay - Rules.opensToday(state, pkg)
            "Open $name?" to "You have $left of ${limit.opensPerDay} opens left today. Each one lasts ${limit.minutesPerOpen} minutes."
        }
    }

    Column(
        Modifier.fillMaxSize().background(ShieldColors.Field).safeDrawingPadding().padding(horizontal = 28.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            AppIcon(pkg, 80.dp)
            Spacer(Modifier.height(32.dp))
            Text(headline, style = MaterialTheme.typography.headlineMedium, color = ShieldColors.Ink, textAlign = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            Text(body, style = MaterialTheme.typography.bodyLarge, color = ShieldColors.Muted, textAlign = TextAlign.Center)
        }
        Button(
            onClick = onLeave,
            colors = ButtonDefaults.buttonColors(containerColor = ShieldColors.Accent, contentColor = ShieldColors.Field),
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) { Text(if (shield == Shield.INTENTION) "Not now" else "Close $name", style = MaterialTheme.typography.titleMedium) }
        if (shield == Shield.INTENTION) {
            TextButton(onClick = onOpenAnyway, modifier = Modifier.fillMaxWidth().height(52.dp).padding(top = 4.dp)) {
                Text("Open for ${state.intentions.getValue(pkg).minutesPerOpen} minutes", color = ShieldColors.Ink)
            }
        }
    }
}
