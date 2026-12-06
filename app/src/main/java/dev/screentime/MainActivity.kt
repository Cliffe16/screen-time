package dev.screentime

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.HourglassBottom
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Holds the saved [State] for the UI; every edit is written through to [Store]. */
class AppModel(private val ctx: Context) {
    var state by mutableStateOf(Store.load(ctx))
        private set

    fun edit(change: (State) -> State) {
        state = Store.update(ctx, change)
    }

    fun reload() {
        state = Store.load(ctx)
    }
}

data class Perms(val usage: Boolean, val overlay: Boolean) {
    val ready get() = usage && overlay
}

class MainActivity : ComponentActivity() {
    private val model by lazy { AppModel(applicationContext) }
    private var perms by mutableStateOf(Perms(usage = true, overlay = true))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        perms = readPerms()
        setContent {
            ScreenTimeTheme {
                if (perms.ready) MainTabs(model)
                else Onboarding(
                    perms,
                    openUsage = { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) },
                    openOverlay = { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        perms = readPerms()
        model.reload()
        if (!perms.ready) return
        // Protection runs whenever setup is complete; with nothing configured it simply blocks nothing.
        MonitorService.start(this)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 0)
        }
    }

    private fun readPerms() = Perms(hasUsageAccess(), Settings.canDrawOverlays(this))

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
}

@Composable
private fun Onboarding(perms: Perms, openUsage: () -> Unit, openOverlay: () -> Unit) {
    val first = !perms.usage
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().padding(24.dp),
    ) {
        LinearProgressIndicator(progress = { if (first) 0.5f else 1f }, modifier = Modifier.fillMaxWidth())
        Column(
            Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.size(96.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (first) Icons.Outlined.Visibility else Icons.Outlined.Layers, null,
                    Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Spacer(Modifier.height(32.dp))
            Text(
                if (first) "Let Screen Time see which app is open" else "Let Screen Time cover blocked apps",
                style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                if (first) "Usage access tells Screen Time which app you just opened, so it knows when to step in. It never leaves your phone."
                else "This lets Screen Time put its pause screen on top of an app you've chosen to block.",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
        }
        Text(
            "Find Screen Time in the list, turn it on, then come back.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
        )
        Button(onClick = if (first) openUsage else openOverlay, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text(if (first) "Open usage access" else "Open display over apps")
        }
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    Focus("Focus", Icons.Outlined.CenterFocusStrong),
    Limits("Limits", Icons.Outlined.HourglassBottom),
    Schedules("Schedules", Icons.Outlined.Schedule),
}

/** Which app list is open full-screen over the tabs. */
enum class Picker { SessionApps, NewLimit }

@Composable
private fun MainTabs(model: AppModel) {
    var tab by rememberSaveable { mutableStateOf(Tab.Focus) }
    var picker by rememberSaveable { mutableStateOf<Picker?>(null) }
    val duration = remember { mutableIntStateOf(30) }

    picker?.let { p ->
        BackHandler { picker = null }
        AppPicker(model, p, onClose = { picker = null })
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t },
                        icon = { Icon(t.icon, null) }, label = { Text(t.label) },
                    )
                }
            }
        },
    ) { inner ->
        Box(Modifier.fillMaxSize().padding(inner)) {
            when (tab) {
                Tab.Focus -> FocusTab(model, duration, onEditApps = { picker = Picker.SessionApps })
                Tab.Limits -> LimitsTab(model, onAdd = { picker = Picker.NewLimit })
                Tab.Schedules -> SchedulesTab(model)
            }
        }
    }
}
