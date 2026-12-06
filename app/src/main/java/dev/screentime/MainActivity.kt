package dev.screentime

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.outlined.BarChart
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

data class Perms(val usage: Boolean, val overlay: Boolean, val accessibility: Boolean, val batteryExempt: Boolean) {
    val ready get() = usage && overlay
}

class MainActivity : ComponentActivity() {
    private val model by lazy { AppModel(applicationContext) }
    private var perms by mutableStateOf(Perms(usage = true, overlay = true, accessibility = false, batteryExempt = false))
    private var backupMessage by mutableStateOf<String?>(null)

    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@registerForActivityResult
        backupMessage = runCatching {
            contentResolver.openOutputStream(uri)?.use { it.write(Store.exportJson(this).toByteArray()) }
                ?: error("Could not open output file")
            "Backup exported."
        }.getOrElse { "Export failed: ${it.message}" }
    }

    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        backupMessage = runCatching {
            val raw = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: error("Could not open backup file")
            val imported = Store.importJson(this, raw).getOrThrow()
            model.reload()
            "Backup restored (${imported.schedules.size} schedules, ${imported.intentions.size} limits)."
        }.getOrElse { "Restore failed: ${it.message}" }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        perms = readPerms()
        setContent {
            ScreenTimeTheme(model.state.themeMode) {
                if (perms.ready) {
                    MainTabs(
                        model = model,
                        perms = perms,
                        backupMessage = backupMessage,
                        onClearBackupMessage = { backupMessage = null },
                        openAccessibility = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                        requestBatteryExempt = ::openBatterySettings,
                        onExportBackup = { exportLauncher.launch("screen-time-backup-${Store.today()}.json") },
                        onImportBackup = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    )
                } else {
                    Onboarding(
                        perms,
                        openUsage = { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) },
                        openOverlay = { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) },
                    )
                }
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

    private fun readPerms() = Perms(
        usage = Store.hasUsageAccess(this),
        overlay = Settings.canDrawOverlays(this),
        accessibility = Store.isAccessibilityEnabled(this),
        batteryExempt = Store.isBatteryExempt(this),
    )

    private fun openBatterySettings() {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        if (runCatching { startActivity(direct) }.isFailure) {
            runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }.exceptionOrNull()
        }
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
    Usage("Usage", Icons.Outlined.BarChart),
}

/** Which app list is open full-screen over the tabs. */
enum class Picker { SessionApps, NewLimit }

@Composable
private fun MainTabs(
    model: AppModel,
    perms: Perms,
    backupMessage: String?,
    onClearBackupMessage: () -> Unit,
    openAccessibility: () -> Unit,
    requestBatteryExempt: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(Tab.Focus) }
    var picker by rememberSaveable { mutableStateOf<Picker?>(null) }
    var scheduleAppsId by rememberSaveable { mutableStateOf<String?>(null) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    val duration = remember { mutableIntStateOf(30) }

    if (showSettings) {
        BackHandler { showSettings = false }
        SettingsScreen(
            model = model,
            perms = perms,
            backupMessage = backupMessage,
            onClearBackupMessage = onClearBackupMessage,
            onOpenAccessibility = openAccessibility,
            onRequestBatteryExempt = requestBatteryExempt,
            onExportBackup = onExportBackup,
            onImportBackup = onImportBackup,
            onClose = { showSettings = false },
        )
        return
    }

    scheduleAppsId?.let { schedId ->
        BackHandler { scheduleAppsId = null }
        ScheduleAppPicker(model, schedId, onClose = { scheduleAppsId = null })
        return
    }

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
                Tab.Focus -> FocusTab(
                    model = model,
                    duration = duration,
                    accessibilityEnabled = perms.accessibility,
                    onEditApps = { picker = Picker.SessionApps },
                    onOpenSettings = { showSettings = true },
                )
                Tab.Limits -> LimitsTab(
                    model = model,
                    accessibilityEnabled = perms.accessibility,
                    onAdd = { picker = Picker.NewLimit },
                    onOpenAccessibility = openAccessibility,
                )
                Tab.Schedules -> SchedulesTab(
                    model = model,
                    onEditScheduleApps = { scheduleAppsId = it },
                )
                Tab.Usage -> UsageTab(
                    onOpenSettings = { showSettings = true },
                )
            }
        }
    }
}
