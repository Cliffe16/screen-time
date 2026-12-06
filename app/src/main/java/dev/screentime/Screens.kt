@file:OptIn(ExperimentalMaterial3Api::class)

package dev.screentime

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Calendar
import java.util.UUID

private val Tabular = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
private val DAY_LETTERS = listOf("S", "M", "T", "W", "T", "F", "S")
private val DAY_NAMES = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

@Composable
private fun rememberApps(): List<AppInfo> {
    val ctx = LocalContext.current
    val apps by produceState(emptyList<AppInfo>()) { value = loadApps(ctx) }
    return apps
}

@Composable
private fun rememberNow(): Long {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000L)
        }
    }
    return now
}

@Composable
private fun ScreenHeader(title: String, body: String) {
    Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 32.dp, bottom = 16.dp)) {
        Text(title, style = MaterialTheme.typography.headlineLarge)
        Spacer(Modifier.height(8.dp))
        Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun clock(millis: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(millis)

private fun remaining(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

private fun minutesLabel(m: Int) = if (m < 60) "$m min" else if (m % 60 == 0) "${m / 60} h" else "${m / 60} h ${m % 60} min"

// ---------- Focus ----------

@Composable
fun FocusTab(model: AppModel, duration: MutableIntState, onEditApps: () -> Unit) {
    val state = model.state
    val now = rememberNow()
    val apps = rememberApps()
    val active = state.sessionEndsAt > now
    val names = apps.associate { it.pkg to it.name }
    val picked = state.selected.filter { it in names }.sortedBy { names[it]?.lowercase() }
    val blockedCount = if (state.mode == Mode.BLOCK_LIST) picked.size else (apps.size - picked.size).coerceAtLeast(0)
    val c = Calendar.getInstance().apply { timeInMillis = now }
    val minute = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
    val liveSchedules = state.schedules.filter { Rules.scheduleActive(it, c.get(Calendar.DAY_OF_WEEK), minute) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenHeader("Focus", if (active) "Your chosen apps are closed until the timer ends." else "Pick a length, then start. Your chosen apps stay closed until time is up.")

        Surface(
            color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
        ) {
            Column(Modifier.padding(24.dp)) {
                if (active) {
                    Text("Time left", style = MaterialTheme.typography.titleMedium)
                    Text(
                        remaining(state.sessionEndsAt - now),
                        style = MaterialTheme.typography.displayLarge.merge(Tabular), fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "Ends at ${clock(state.sessionEndsAt)} · $blockedCount ${if (blockedCount == 1) "app" else "apps"} closed",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Spacer(Modifier.height(20.dp))
                    OutlinedButton(onClick = { model.edit { it.copy(sessionEndsAt = 0L) } }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                        Text("End early")
                    }
                } else {
                    Text("How long?", style = MaterialTheme.typography.titleMedium)
                    Text(minutesLabel(duration.intValue), style = MaterialTheme.typography.displayMedium.merge(Tabular), fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(15, 30, 45, 60, 90, 120, 180).forEach { m ->
                            FilterChip(
                                selected = duration.intValue == m, onClick = { duration.intValue = m },
                                label = { Text(minutesLabel(m)) },
                            )
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    Button(
                        onClick = { model.edit { it.copy(sessionEndsAt = System.currentTimeMillis() + duration.intValue * 60_000L) } },
                        enabled = blockedCount > 0,
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                    ) { Text("Start focus", style = MaterialTheme.typography.titleMedium) }
                    if (blockedCount == 0) {
                        Text(
                            "Choose at least one app below first.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
        }

        Text("What gets closed", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 24.dp, top = 32.dp, bottom = 12.dp))
        SingleChoiceSegmentedButtonRow(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
            listOf(Mode.BLOCK_LIST to "Only these", Mode.ALLOW_LIST to "All except these").forEachIndexed { i, (mode, label) ->
                SegmentedButton(
                    selected = state.mode == mode, enabled = !active,
                    onClick = { model.edit { it.copy(mode = mode) } },
                    shape = SegmentedButtonDefaults.itemShape(i, 2),
                ) { Text(label) }
            }
        }
        ListItem(
            modifier = Modifier.padding(top = 8.dp).clickable(enabled = !active, onClick = onEditApps).padding(horizontal = 8.dp),
            leadingContent = { IconStack(picked) },
            supportingContent = {
                Text(
                    when {
                        active -> "Locked until the session ends"
                        state.mode == Mode.BLOCK_LIST -> "These apps close during focus and schedules"
                        else -> "Everything else closes during focus and schedules"
                    },
                )
            },
            trailingContent = { Icon(if (active) Icons.Outlined.Lock else Icons.Filled.ChevronRight, null) },
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Text(
                when {
                    picked.isEmpty() -> "No apps chosen"
                    picked.size <= 2 -> picked.joinToString(" and ") { names.getValue(it) }
                    else -> "${names.getValue(picked[0])}, ${names.getValue(picked[1])} and ${picked.size - 2} more"
                },
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }

        if (liveSchedules.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(16.dp),
                modifier = Modifier.padding(16.dp).fillMaxWidth(),
            ) {
                Text(
                    "A schedule is on until ${hhmm(liveSchedules.first().endMin)}, so these apps are already closed.",
                    style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(16.dp),
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun IconStack(pkgs: List<String>) {
    if (pkgs.isEmpty()) {
        Box(
            Modifier.size(40.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.Add, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        return
    }
    val shown = pkgs.take(3)
    Box(Modifier.width((40 + (shown.size - 1) * 18).dp)) {
        shown.forEachIndexed { i, p -> AppIcon(p, 40.dp, Modifier.offset(x = (i * 18).dp)) }
    }
}

// ---------- App picker ----------

@Composable
fun AppPicker(model: AppModel, mode: Picker, onClose: () -> Unit) {
    val apps = rememberApps()
    var query by remember { mutableStateOf("") }
    val state = model.state
    val title = when {
        mode == Picker.NewLimit -> "Add a daily limit"
        state.mode == Mode.BLOCK_LIST -> "Apps to close"
        else -> "Apps to keep open"
    }
    val shown = apps
        .filter { mode != Picker.NewLimit || it.pkg !in state.intentions }
        .filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopAppBar(
            title = { Text(title) },
            navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = { if (mode == Picker.SessionApps) TextButton(onClick = onClose) { Text("Done") } },
        )
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            placeholder = { Text("Search apps") }, leadingIcon = { Icon(Icons.Outlined.Search, null) },
            singleLine = true, shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(shown, key = { it.pkg }) { app ->
                val checked = app.pkg in state.selected
                ListItem(
                    modifier = Modifier.clickable {
                        if (mode == Picker.NewLimit) {
                            model.edit { it.copy(intentions = it.intentions + (app.pkg to Intention(3, OPEN_MINUTES))) }
                            onClose()
                        } else {
                            model.edit { it.copy(selected = if (checked) it.selected - app.pkg else it.selected + app.pkg) }
                        }
                    },
                    leadingContent = { AppIcon(app.pkg) },
                    trailingContent = if (mode == Picker.SessionApps) {
                        { Checkbox(checked = checked, onCheckedChange = null) }
                    } else null,
                ) { Text(app.name) }
            }
        }
    }
}

// ---------- Limits ----------

const val OPEN_MINUTES = 5

@Composable
fun LimitsTab(model: AppModel, onAdd: () -> Unit) {
    val state = model.state
    val apps = rememberApps()
    val names = apps.associate { it.pkg to it.name }
    val limited = state.intentions.keys.sortedBy { (names[it] ?: it).lowercase() }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                ScreenHeader(
                    "Daily limits",
                    "Give an app a number of opens per day. Each open asks first and lasts $OPEN_MINUTES minutes; when they run out, it stays closed until tomorrow.",
                )
            }
            if (limited.isEmpty()) {
                item { EmptyNote("No limits yet. Add an app you open more often than you'd like.") }
            }
            items(limited, key = { it }) { pkg ->
                val limit = state.intentions.getValue(pkg)
                val left = (limit.opensPerDay - Rules.opensToday(state, pkg)).coerceAtLeast(0)
                ListItem(
                    modifier = Modifier.padding(horizontal = 8.dp),
                    leadingContent = { AppIcon(pkg) },
                    supportingContent = { Text(if (left == 0) "No opens left today" else "$left of ${limit.opensPerDay} opens left today") },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FilledTonalIconButton(onClick = {
                                model.edit {
                                    if (limit.opensPerDay <= 1) it.copy(intentions = it.intentions - pkg)
                                    else it.copy(intentions = it.intentions + (pkg to limit.copy(opensPerDay = limit.opensPerDay - 1)))
                                }
                            }) {
                                Icon(if (limit.opensPerDay <= 1) Icons.Outlined.Delete else Icons.Outlined.Remove, if (limit.opensPerDay <= 1) "Remove limit" else "Fewer opens")
                            }
                            Text(
                                "${limit.opensPerDay}", style = MaterialTheme.typography.titleLarge.merge(Tabular),
                                modifier = Modifier.width(36.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                            FilledTonalIconButton(
                                onClick = { model.edit { it.copy(intentions = it.intentions + (pkg to limit.copy(opensPerDay = limit.opensPerDay + 1))) } },
                                enabled = limit.opensPerDay < 50,
                            ) { Icon(Icons.Filled.Add, "More opens") }
                        }
                    },
                ) { Text(names[pkg] ?: pkg, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        ExtendedFloatingActionButton(
            onClick = onAdd, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Add limit") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }
}

@Composable
private fun EmptyNote(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth(),
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
    }
}

// ---------- Schedules ----------

@Composable
fun SchedulesTab(model: AppModel) {
    val state = model.state
    val now = rememberNow()
    val c = Calendar.getInstance().apply { timeInMillis = now }
    val minute = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
    var adding by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                ScreenHeader("Schedules", "At these times, the apps you chose on Focus close automatically.")
            }
            if (state.schedules.isEmpty()) {
                item { EmptyNote("No schedules yet. A bedtime or work-hours schedule is a good start.") }
            }
            items(state.schedules, key = { it.id }) { s ->
                val on = Rules.scheduleActive(s, c.get(Calendar.DAY_OF_WEEK), minute)
                Surface(
                    color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth(),
                ) {
                    Row(Modifier.padding(start = 20.dp, top = 16.dp, bottom = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${hhmm(s.startMin)} – ${hhmm(s.endMin)}", style = MaterialTheme.typography.headlineSmall.merge(Tabular))
                            Text(daysLabel(s.days), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (on) Text("On now", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
                        }
                        IconButton(onClick = { model.edit { st -> st.copy(schedules = st.schedules.filter { it.id != s.id }) } }) {
                            Icon(Icons.Outlined.Delete, "Delete schedule")
                        }
                    }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { adding = true }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("New schedule") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }

    if (adding) {
        ScheduleDialog(
            onDismiss = { adding = false },
            onSave = { s -> model.edit { it.copy(schedules = it.schedules + s) }; adding = false },
        )
    }
}

private fun daysLabel(days: Set<Int>): String = when (days) {
    (1..7).toSet() -> "Every day"
    (2..6).toSet() -> "Weekdays"
    setOf(1, 7) -> "Weekends"
    else -> days.sorted().joinToString(", ") { DAY_NAMES[it - 1] }
}

@Composable
private fun ScheduleDialog(onDismiss: () -> Unit, onSave: (Schedule) -> Unit) {
    val start = rememberTimePickerState(22, 0)
    val end = rememberTimePickerState(7, 0)
    var editingStart by remember { mutableStateOf(true) }
    var days by remember { mutableStateOf((1..7).toSet()) }
    val startMin = start.hour * 60 + start.minute
    val endMin = end.hour * 60 + end.minute
    val valid = startMin != endMin && days.isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New schedule") },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(true to "Starts ${hhmm(startMin)}", false to "Ends ${hhmm(endMin)}").forEach { (isStart, label) ->
                        FilterChip(selected = editingStart == isStart, onClick = { editingStart = isStart }, label = { Text(label) })
                    }
                }
                Spacer(Modifier.height(16.dp))
                TimeInput(if (editingStart) start else end)
                Text("Repeat on", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    DAY_LETTERS.forEachIndexed { i, letter ->
                        val day = i + 1
                        val on = day in days
                        Surface(
                            onClick = { days = if (on) days - day else days + day },
                            shape = CircleShape,
                            color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(36.dp),
                        ) { Box(contentAlignment = Alignment.Center) { Text(letter, style = MaterialTheme.typography.labelLarge) } }
                    }
                }
                if (startMin > endMin) {
                    Text(
                        "Runs overnight and ends the next morning.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onSave(Schedule(UUID.randomUUID().toString(), startMin, endMin, days)) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

fun hhmm(minutes: Int) = "%02d:%02d".format(minutes / 60, minutes % 60)
