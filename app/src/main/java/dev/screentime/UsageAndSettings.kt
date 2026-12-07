@file:OptIn(ExperimentalMaterial3Api::class)

package dev.screentime

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---------- Usage Analytics Tab ----------

@Composable
fun UsageTab(onOpenSettings: () -> Unit) {
    val ctx = LocalContext.current
    var reloadKey by remember { mutableIntStateOf(0) }
    val days by produceState(emptyList<DayUsage>(), reloadKey) {
        value = withContext(Dispatchers.IO) { runCatching { UsageStatsHelper.last7Days(ctx) }.getOrDefault(emptyList()) }
    }
    var selectedIdx by remember(days.size) { mutableIntStateOf((days.size - 1).coerceAtLeast(0)) }
    val selectedDay = days.getOrNull(selectedIdx)
    val avgMs = if (days.isNotEmpty()) days.sumOf { it.totalMs } / days.size else 0L
    val maxDayMs = (days.maxOfOrNull { it.totalMs } ?: 1L).coerceAtLeast(60_000L)

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            ScreenHeader(
                title = "Usage",
                body = "7-day screen time, phone pickups, and per-app opens. Computed locally from Android usage history.",
                action = {
                    Row {
                        IconButton(onClick = { reloadKey++ }) { Icon(Icons.Outlined.Refresh, "Refresh") }
                        IconButton(onClick = onOpenSettings) { Icon(Icons.Outlined.Settings, "Settings") }
                    }
                },
            )
        }

        if (selectedDay == null) {
            item { EmptyNote("Loading usage history…") }
            return@LazyColumn
        }

        item {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
            ) {
                Column(Modifier.padding(20.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(selectedDay.dayLabel, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                        Text("7-day avg: ${formatDuration(avgMs)}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        formatDuration(selectedDay.totalMs),
                        style = MaterialTheme.typography.displayMedium.merge(Tabular),
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(4.dp))
                    val diffMin = ((selectedDay.totalMs - avgMs) / 60_000L)
                    val deltaText = when {
                        avgMs == 0L -> ""
                        diffMin > 5 -> " · +${formatDuration(diffMin * 60_000L)} vs avg"
                        diffMin < -5 -> " · -${formatDuration(-diffMin * 60_000L)} vs avg"
                        else -> " · near avg"
                    }
                    Text(
                        "${selectedDay.pickups} pickups · ${selectedDay.perApp.sumOf { it.opens }} app opens$deltaText",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Spacer(Modifier.height(20.dp))
                    // Interactive 7-day bar chart
                    Row(
                        Modifier.fillMaxWidth().height(124.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        days.forEachIndexed { idx, d ->
                            val selected = idx == selectedIdx
                            val fraction = (d.totalMs.toFloat() / maxDayMs.toFloat()).coerceIn(0.06f, 1f)
                            Column(
                                Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { selectedIdx = idx }
                                    .padding(vertical = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Bottom,
                            ) {
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp),
                                    contentAlignment = Alignment.BottomCenter,
                                ) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .fillMaxHeight(fraction)
                                            .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomStart = 4.dp, bottomEnd = 4.dp))
                                            .background(
                                                if (selected) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                                            ),
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    if (d.dayLabel == "Today") "Now" else d.dayLabel.take(3),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Text(
                if (selectedDay.dayLabel == "Today") "Today's apps" else "Apps on ${selectedDay.dayLabel}",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 24.dp, top = 24.dp, bottom = 8.dp),
            )
        }

        if (selectedDay.perApp.isEmpty()) {
            item { EmptyNote("No recorded app usage for ${selectedDay.dayLabel}.") }
        } else {
            val topMs = selectedDay.perApp.first().timeMs.coerceAtLeast(1L)
            items(selectedDay.perApp.take(30), key = { "${selectedDay.date}:${it.pkg}" }) { app ->
                val name = remember(app.pkg) { Store.label(ctx, app.pkg) }
                ListItem(
                    modifier = Modifier.padding(horizontal = 8.dp),
                    leadingContent = { AppIcon(app.pkg) },
                    supportingContent = {
                        Column(Modifier.padding(top = 4.dp)) {
                            LinearProgressIndicator(
                                progress = { (app.timeMs.toFloat() / topMs.toFloat()).coerceIn(0.02f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                            )
                            Text(
                                "${app.opens} ${if (app.opens == 1) "open" else "opens"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    },
                    trailingContent = {
                        Text(formatDuration(app.timeMs), style = MaterialTheme.typography.titleMedium.merge(Tabular))
                    },
                ) {
                    Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

// ---------- Settings Screen ----------

@Composable
fun SettingsScreen(
    model: AppModel,
    perms: Perms,
    backupMessage: String?,
    onClearBackupMessage: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onRequestBatteryExempt: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    val state = model.state
    val now = Store.now()
    val todayUsage by produceState(emptyMap<String, Long>(), state.intentions.keys) {
        value = withContext(Dispatchers.IO) { runCatching { UsageStatsHelper.todayUsageMillis(ctx) }.getOrDefault(emptyMap()) }
    }
    val strictLocked = Rules.isTamperGuardActive(state, now, todayUsage)

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopAppBar(
            title = { Text("Settings") },
            navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        )
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)) {
            Text("Appearance", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(ThemeMode.SYSTEM to "System", ThemeMode.LIGHT to "Light", ThemeMode.DARK to "Dark").forEachIndexed { i, (m, label) ->
                    SegmentedButton(
                        selected = state.themeMode == m,
                        onClick = { model.edit { it.copy(themeMode = m) } },
                        shape = SegmentedButtonDefaults.itemShape(i, 3),
                    ) { Text(label) }
                }
            }

            Spacer(Modifier.height(24.dp))
            Text("Pause countdown before \"Open anyway\"", style = MaterialTheme.typography.titleMedium)
            Text(
                "Adds a brief wait before letting you open a limited app.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0, 5, 10, 15).forEach { sec ->
                    FilterChip(
                        selected = state.shieldCountdownSec == sec,
                        enabled = !strictLocked,
                        onClick = { model.edit { it.copy(shieldCountdownSec = sec) } },
                        label = { Text(if (sec == 0) "Off" else "${sec}s") },
                    )
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 20.dp))

            // Enhanced Protection (Accessibility)
            Surface(
                color = if (perms.accessibility) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(if (perms.accessibility) Icons.Outlined.CheckCircle else Icons.Outlined.Shield, null)
                        Text(
                            if (perms.accessibility) "Enhanced Protection is ON" else "Enhanced Protection (optional)",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Enables instant blocking (no 1-second wait), locks Settings & uninstall during strict mode, and blocks listed websites in browsers.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onOpenAccessibility, modifier = Modifier.fillMaxWidth()) {
                        Text(if (perms.accessibility) "Manage Accessibility service" else "Enable in Accessibility settings")
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Background Reliability / Samsung Battery
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(if (perms.batteryExempt) Icons.Outlined.CheckCircle else Icons.Outlined.BatteryChargingFull, null)
                        Text(
                            if (perms.batteryExempt) "Battery optimization exempt" else "Keep running in background",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "On Samsung phones, also set Settings → Apps → Screen Time → Battery to Unrestricted so One UI never puts the blocker to sleep.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!perms.batteryExempt) {
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = onRequestBatteryExempt, modifier = Modifier.fillMaxWidth()) {
                            Text("Allow unrestricted background")
                        }
                    }
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 20.dp))

            Text("Local backup", style = MaterialTheme.typography.titleMedium)
            Text(
                "Export or restore your rules, schedules, limits, and blocked websites as a JSON file. Nothing ever leaves your phone unless you move the file yourself.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { onClearBackupMessage(); onExportBackup() }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Outlined.Upload, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Export")
                }
                OutlinedButton(
                    onClick = { onClearBackupMessage(); onImportBackup() },
                    enabled = !strictLocked,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Outlined.Download, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Import")
                }
            }
            backupMessage?.let { msg ->
                Text(
                    msg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
            Spacer(Modifier.height(28.dp))
        }
    }
}
