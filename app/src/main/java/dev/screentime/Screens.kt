@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package dev.screentime

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Calendar
import java.util.UUID

internal val Tabular = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
private val DAY_LETTERS = listOf("S", "M", "T", "W", "T", "F", "S")
private val DAY_NAMES = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
private val QUICK_DOMAINS = listOf("reddit.com", "x.com", "youtube.com", "instagram.com", "tiktok.com")

@Composable
internal fun rememberApps(): List<AppInfo> {
    val ctx = LocalContext.current
    val apps by produceState(emptyList<AppInfo>()) { value = loadApps(ctx) }
    return apps
}

@Composable
internal fun rememberNow(): Long {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000L)
        }
    }
    return now
}

@Composable
internal fun ScreenHeader(title: String, body: String, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.padding(start = 24.dp, end = 16.dp, top = 28.dp, bottom = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.weight(1f))
            action?.invoke()
        }
        Spacer(Modifier.height(8.dp))
        Text(
            body,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 8.dp),
        )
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
fun FocusTab(
    model: AppModel,
    duration: MutableIntState,
    accessibilityEnabled: Boolean,
    onEditApps: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state = model.state
    val now = rememberNow()
    val apps = rememberApps()
    val active = state.sessionEndsAt > now
    val strictOn = active && state.sessionStrict
    val names = apps.associate { it.pkg to it.name }
    val picked = state.selected.filter { it in names }.sortedBy { names[it]?.lowercase() }
    val blockedCount = if (state.mode == Mode.BLOCK_LIST) picked.size else (apps.size - picked.size).coerceAtLeast(0)
    val c = Calendar.getInstance().apply { timeInMillis = now }
    val minute = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
    val liveSchedules = state.schedules.filter { Rules.scheduleActive(it, c.get(Calendar.DAY_OF_WEEK), minute, now) }
    val strictLockGlobal = Rules.isStrictActive(state, Now(now, c.get(Calendar.DAY_OF_WEEK), minute))
    var strictChoice by remember(state.sessionStrict) { mutableStateOf(state.sessionStrict) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenHeader(
            title = "Focus",
            body = if (active) "Your chosen apps are closed until the timer ends." else "Pick a length, then start. Your chosen apps stay closed until time is up.",
            action = {
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Outlined.Settings, "Settings")
                }
            },
        )

        Surface(
            color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
        ) {
            Column(Modifier.padding(24.dp)) {
                if (active) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (strictOn) "Strict focus · time left" else "Time left", style = MaterialTheme.typography.titleMedium)
                        if (strictOn) Icon(Icons.Outlined.Lock, null, Modifier.size(18.dp))
                    }
                    Text(
                        remaining(state.sessionEndsAt - now),
                        style = MaterialTheme.typography.displayLarge.merge(Tabular), fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "Ends at ${clock(state.sessionEndsAt)} · $blockedCount ${if (blockedCount == 1) "app" else "apps"} closed",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Spacer(Modifier.height(20.dp))
                    if (strictOn) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(Icons.Outlined.Lock, null, Modifier.size(20.dp))
                                Text(
                                    "Strict mode is on — cannot end early until ${clock(state.sessionEndsAt)}.",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    } else {
                        OutlinedButton(
                            onClick = { model.edit { it.copy(sessionEndsAt = 0L, sessionStrict = false) } },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) { Text("End early") }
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
                    Spacer(Modifier.height(16.dp))
                    Row(
                        Modifier.fillMaxWidth().clickable { strictChoice = !strictChoice }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Strict mode", style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (accessibilityEnabled) "No ending early; locks Settings & uninstall until done"
                                else "No ending early (enable Enhanced Protection in Settings to lock Settings/uninstall)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(checked = strictChoice, onCheckedChange = { strictChoice = it })
                    }
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = {
                            model.edit {
                                it.copy(
                                    sessionEndsAt = System.currentTimeMillis() + duration.intValue * 60_000L,
                                    sessionStrict = strictChoice,
                                )
                            }
                        },
                        enabled = blockedCount > 0,
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                    ) { Text(if (strictChoice) "Start strict focus" else "Start focus", style = MaterialTheme.typography.titleMedium) }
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

        val appsLocked = active || strictLockGlobal
        Text("What gets closed", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 24.dp, top = 28.dp, bottom = 12.dp))
        SingleChoiceSegmentedButtonRow(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
            listOf(Mode.BLOCK_LIST to "Only these", Mode.ALLOW_LIST to "All except these").forEachIndexed { i, (mode, label) ->
                SegmentedButton(
                    selected = state.mode == mode, enabled = !appsLocked,
                    onClick = { model.edit { it.copy(mode = mode) } },
                    shape = SegmentedButtonDefaults.itemShape(i, 2),
                ) { Text(label) }
            }
        }
        ListItem(
            modifier = Modifier.padding(top = 8.dp).clickable(enabled = !appsLocked, onClick = onEditApps).padding(horizontal = 8.dp),
            leadingContent = { IconStack(picked) },
            supportingContent = {
                Text(
                    when {
                        appsLocked -> "Locked until the active session or strict schedule ends"
                        state.mode == Mode.BLOCK_LIST -> "These apps close during focus and default schedules"
                        else -> "Everything else closes during focus and default schedules"
                    },
                )
            },
            trailingContent = { Icon(if (appsLocked) Icons.Outlined.Lock else Icons.Filled.ChevronRight, null) },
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

        liveSchedules.forEach { sched ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(16.dp),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth(),
            ) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (sched.strict) Icon(Icons.Outlined.Lock, null, Modifier.size(18.dp))
                    val title = sched.name.ifBlank { "A schedule" }
                    Text(
                        "$title is on until ${hhmm(sched.endMin)}${if (sched.strict) " (strict)" else ""}.",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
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
                            model.edit { it.copy(intentions = it.intentions + (app.pkg to Intention(opensPerDay = 3, minutesPerOpen = OPEN_MINUTES, dailyMinutesLimit = 30))) }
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

@Composable
fun ScheduleAppPicker(model: AppModel, scheduleId: String, onClose: () -> Unit) {
    val apps = rememberApps()
    var query by remember { mutableStateOf("") }
    val schedule = model.state.schedules.firstOrNull { it.id == scheduleId }
    if (schedule == null) {
        onClose()
        return
    }
    val customApps = schedule.apps ?: model.state.selected
    val shown = apps.filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopAppBar(
            title = { Text(schedule.name.ifBlank { "Schedule apps" }) },
            navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = {
                if (schedule.apps != null) {
                    TextButton(onClick = {
                        model.edit { st -> st.copy(schedules = st.schedules.map { if (it.id == scheduleId) it.copy(apps = null, mode = null) else it }) }
                        onClose()
                    }) { Text("Use Focus list") }
                }
                TextButton(onClick = onClose) { Text("Done") }
            },
        )
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            placeholder = { Text("Search apps") }, leadingIcon = { Icon(Icons.Outlined.Search, null) },
            singleLine = true, shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(shown, key = { it.pkg }) { app ->
                val checked = app.pkg in customApps
                ListItem(
                    modifier = Modifier.clickable {
                        val next = if (checked) customApps - app.pkg else customApps + app.pkg
                        model.edit { st ->
                            st.copy(schedules = st.schedules.map { if (it.id == scheduleId) it.copy(apps = next, mode = it.mode ?: Mode.BLOCK_LIST) else it })
                        }
                    },
                    leadingContent = { AppIcon(app.pkg) },
                    trailingContent = { Checkbox(checked = checked, onCheckedChange = null) },
                ) { Text(app.name) }
            }
        }
    }
}

// ---------- Limits & Websites ----------

const val OPEN_MINUTES = 5

@Composable
fun LimitsTab(
    model: AppModel,
    accessibilityEnabled: Boolean,
    onAdd: () -> Unit,
    onOpenAccessibility: () -> Unit,
) {
    val ctx = LocalContext.current
    val state = model.state
    val apps = rememberApps()
    val now = rememberNow()
    val c = Calendar.getInstance().apply { timeInMillis = now }
    val strictLocked = Rules.isStrictActive(state, Now(now, c.get(Calendar.DAY_OF_WEEK), c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)))
    val names = apps.associate { it.pkg to it.name }
    val limited = state.intentions.keys.sortedBy { (names[it] ?: it).lowercase() }
    val todayUsage by produceState(emptyMap<String, Long>(), state.intentions.keys) {
        value = withContext(Dispatchers.IO) { runCatching { UsageStatsHelper.todayUsageMillis(ctx) }.getOrDefault(emptyMap()) }
    }
    val tamperLocked = Rules.isTamperGuardActive(state, Now(now, c.get(Calendar.DAY_OF_WEEK), c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)), todayUsage)

    var editingPkg by remember { mutableStateOf<String?>(null) }
    var domainInput by remember { mutableStateOf("") }
    var domainError by remember { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                ScreenHeader(
                    "Daily limits",
                    "Cap daily screen time, opens per day, and minutes per open. Tap any app to adjust.",
                )
            }
            if (limited.isEmpty()) {
                item { EmptyNote("No app limits yet. Add an app to cap daily minutes or opens.") }
            }
            items(limited, key = { it }) { pkg ->
                val limit = state.intentions.getValue(pkg)
                val usedMs = todayUsage[pkg] ?: 0L
                val usedOpens = Rules.opensToday(state, pkg)
                val exhausted = Rules.isLimitExhausted(pkg, state, todayUsage)
                val summary = buildList {
                    if (limit.dailyMinutesLimit > 0) add("${formatDuration(usedMs)} / ${minutesLabel(limit.dailyMinutesLimit)}")
                    if (limit.opensPerDay > 0) {
                        val left = (limit.opensPerDay - usedOpens).coerceAtLeast(0)
                        add("$left/${limit.opensPerDay} opens (${limit.minutesPerOpen}m)")
                    }
                    if (exhausted) add("Locked until tomorrow")
                    if (limit.streak > 0) add("${limit.streak}-day streak")
                }.joinToString(" · ").ifEmpty { "No limits active" }

                ListItem(
                    modifier = Modifier.clickable { editingPkg = pkg }.padding(horizontal = 8.dp),
                    leadingContent = { AppIcon(pkg) },
                    supportingContent = { Text(summary) },
                    trailingContent = { Icon(if (exhausted || strictLocked) Icons.Outlined.Lock else Icons.Filled.ChevronRight, "Edit limit") },
                ) { Text(names[pkg] ?: pkg, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }

            item {
                HorizontalDivider(Modifier.padding(horizontal = 24.dp, vertical = 16.dp))
                Column(Modifier.padding(horizontal = 24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.Language, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                        Text("Blocked websites", style = MaterialTheme.typography.titleLarge)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Block distracting domains inside Chrome, Samsung Internet, Firefox, Brave, and Edge.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!accessibilityEnabled) {
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.padding(top = 12.dp).fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(14.dp)) {
                                Text(
                                    "Turn on Enhanced Protection (Accessibility) so Screen Time can read the browser address bar.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                                TextButton(onClick = onOpenAccessibility, modifier = Modifier.padding(top = 4.dp)) {
                                    Text("Open Accessibility settings")
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = !tamperLocked) {
                            model.edit { it.copy(blockWebsitesAlways = !it.blockWebsitesAlways) }
                        }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Always block listed sites", style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (state.blockWebsitesAlways) "Blocked 24/7" else "Blocked only during focus & schedules",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = state.blockWebsitesAlways,
                            enabled = !tamperLocked,
                            onCheckedChange = { v -> model.edit { it.copy(blockWebsitesAlways = v) } },
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = domainInput,
                            onValueChange = { domainInput = it; domainError = null },
                            placeholder = { Text("e.g. reddit.com") },
                            isError = domainError != null,
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                val normalized = Rules.normalizeDomain(domainInput)
                                if (normalized == null) {
                                    domainError = "Enter a valid domain like reddit.com"
                                } else {
                                    model.edit { it.copy(blockedDomains = it.blockedDomains + normalized) }
                                    domainInput = ""
                                }
                            },
                            modifier = Modifier.height(54.dp),
                        ) { Text("Add") }
                    }
                    domainError?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp))
                    }
                    val suggestions = QUICK_DOMAINS.filter { it !in state.blockedDomains }
                    if (suggestions.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            suggestions.forEach { d ->
                                FilterChip(
                                    selected = false,
                                    onClick = { model.edit { it.copy(blockedDomains = it.blockedDomains + d) } },
                                    label = { Text("+ $d") },
                                )
                            }
                        }
                    }
                    if (state.blockedDomains.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.blockedDomains.sorted().forEach { d ->
                                InputChip(
                                    selected = true,
                                    onClick = {
                                        if (!tamperLocked) model.edit { it.copy(blockedDomains = it.blockedDomains - d) }
                                    },
                                    label = { Text(d) },
                                    trailingIcon = if (!tamperLocked) {
                                        { Icon(Icons.Filled.Close, "Remove $d", Modifier.size(16.dp)) }
                                    } else {
                                        { Icon(Icons.Outlined.Lock, "Locked", Modifier.size(16.dp)) }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = onAdd, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Add app limit") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }

    editingPkg?.let { pkg ->
        val limit = state.intentions[pkg]
        if (limit != null) {
            val exhausted = Rules.isLimitExhausted(pkg, state, todayUsage)
            EditLimitDialog(
                appName = names[pkg] ?: pkg,
                initial = limit,
                locked = strictLocked || exhausted,
                exhausted = exhausted,
                onDismiss = { editingPkg = null },
                onSave = { updated ->
                    model.edit { it.copy(intentions = it.intentions + (pkg to updated)) }
                    editingPkg = null
                },
                onDelete = {
                    model.edit { it.copy(intentions = it.intentions - pkg) }
                    editingPkg = null
                },
            )
        } else {
            editingPkg = null
        }
    }
}

@Composable
private fun EditLimitDialog(
    appName: String,
    initial: Intention,
    locked: Boolean,
    exhausted: Boolean,
    onDismiss: () -> Unit,
    onSave: (Intention) -> Unit,
    onDelete: () -> Unit,
) {
    var opensPerDay by remember { mutableIntStateOf(initial.opensPerDay) }
    var minutesPerOpen by remember { mutableIntStateOf(initial.minutesPerOpen) }
    var dailyLimit by remember { mutableIntStateOf(initial.dailyMinutesLimit) }
    val candidate = Intention(opensPerDay, minutesPerOpen, dailyLimit, initial.streak)
    val weakened = locked && Rules.isWeakeningLimit(initial, candidate)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(appName) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (locked) {
                    Text(
                        if (exhausted) "Limit reached today — can only be tightened until tomorrow."
                        else "Strict mode is on — limits cannot be loosened or removed right now.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 12.dp),
                    )
                }
                Text("Daily time limit", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(0, 15, 30, 45, 60, 90, 120, 180).forEach { m ->
                        val allowed = !locked || initial.dailyMinutesLimit == 0 || (m in 1..initial.dailyMinutesLimit)
                        FilterChip(
                            selected = dailyLimit == m,
                            enabled = allowed,
                            onClick = { dailyLimit = m },
                            label = { Text(if (m == 0) "Off" else minutesLabel(m)) },
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text("Opens per day (0 = no open cap)", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val minOpens = if (locked && initial.opensPerDay > 0) 1 else 0
                    val maxOpens = if (locked && initial.opensPerDay > 0) initial.opensPerDay else 50
                    FilledTonalIconButton(onClick = { if (opensPerDay > minOpens) opensPerDay-- }, enabled = opensPerDay > minOpens) {
                        Icon(Icons.Outlined.Remove, "Fewer opens")
                    }
                    Text(
                        if (opensPerDay == 0) "Off" else "$opensPerDay",
                        style = MaterialTheme.typography.titleLarge.merge(Tabular),
                        modifier = Modifier.width(56.dp),
                        textAlign = TextAlign.Center,
                    )
                    FilledTonalIconButton(onClick = { if (opensPerDay < maxOpens) opensPerDay++ }, enabled = opensPerDay < maxOpens) {
                        Icon(Icons.Filled.Add, "More opens")
                    }
                }
                if (opensPerDay > 0) {
                    Spacer(Modifier.height(14.dp))
                    Text("Length per open", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(1, 2, 5, 10, 15, 30).forEach { m ->
                            val allowed = !locked || initial.opensPerDay == 0 || m <= initial.minutesPerOpen
                            FilterChip(
                                selected = minutesPerOpen == m,
                                enabled = allowed,
                                onClick = { minutesPerOpen = m },
                                label = { Text("${m}m") },
                            )
                        }
                    }
                }
                if (opensPerDay == 0 && dailyLimit == 0) {
                    Text(
                        "Set either a daily time limit or opens per day.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                } else if (weakened) {
                    Text(
                        "Cannot loosen a limit after timeout.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = (opensPerDay > 0 || dailyLimit > 0) && !weakened,
                onClick = { onSave(candidate) },
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (!locked) {
                    TextButton(onClick = onDelete) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
internal fun EmptyNote(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth(),
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
    }
}

// ---------- Schedules ----------

@Composable
fun SchedulesTab(model: AppModel, onEditScheduleApps: (String) -> Unit) {
    val state = model.state
    val now = rememberNow()
    val c = Calendar.getInstance().apply { timeInMillis = now }
    val minute = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
    var editing by remember { mutableStateOf<Schedule?>(null) }
    var adding by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                ScreenHeader("Schedules", "Automatically close distracting apps on a timetable. Enable strict mode to prevent turning a live schedule off.")
            }
            if (state.schedules.isEmpty()) {
                item { EmptyNote("No schedules yet. A bedtime or work-hours schedule is a good start.") }
            }
            items(state.schedules, key = { it.id }) { s ->
                val nowObj = Now(now, c.get(Calendar.DAY_OF_WEEK), minute)
                val on = Rules.scheduleActive(s, nowObj.dayOfWeek, nowObj.minuteOfDay, nowObj.millis)
                val locked = on && s.strict
                Surface(
                    color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .fillMaxWidth()
                        .clickable(enabled = !locked) { editing = s },
                ) {
                    Column(Modifier.padding(start = 20.dp, top = 16.dp, bottom = 14.dp, end = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                if (s.name.isNotBlank()) {
                                    Text(s.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                                }
                                Text("${hhmm(s.startMin)} – ${hhmm(s.endMin)}", style = MaterialTheme.typography.headlineSmall.merge(Tabular))
                                Text(daysLabel(s.days), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                val badges = buildList {
                                    if (on) add("On now")
                                    if (s.strict) add("Strict")
                                    s.apps?.let { add("${it.size} custom apps") } ?: add("Uses Focus apps")
                                }.joinToString(" · ")
                                Text(
                                    badges,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                            Switch(
                                checked = s.enabled,
                                enabled = !locked,
                                onCheckedChange = { en ->
                                    model.edit { st -> st.copy(schedules = st.schedules.map { if (it.id == s.id) it.copy(enabled = en) else it }) }
                                },
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(top = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(enabled = !locked, onClick = { onEditScheduleApps(s.id) }) {
                                    Text(if (s.apps == null) "Choose apps" else "Edit apps (${s.apps.size})")
                                }
                                if (on && !locked) {
                                    TextButton(onClick = {
                                        val until = Rules.activeWindowEndMillis(s, nowObj)
                                        model.edit { st -> st.copy(schedules = st.schedules.map { if (it.id == s.id) it.copy(skipUntil = until) else it }) }
                                    }) { Text("End for today") }
                                }
                            }
                            if (locked) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(end = 8.dp)) {
                                    Icon(Icons.Outlined.Lock, null, Modifier.size(16.dp))
                                    Text("Locked until ${hhmm(s.endMin)}", style = MaterialTheme.typography.labelMedium)
                                }
                            } else {
                                IconButton(onClick = { model.edit { st -> st.copy(schedules = st.schedules.filter { it.id != s.id }) } }) {
                                    Icon(Icons.Outlined.Delete, "Delete schedule")
                                }
                            }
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

    if (adding || editing != null) {
        ScheduleDialog(
            initial = editing,
            onDismiss = { adding = false; editing = null },
            onSave = { s ->
                model.edit { st ->
                    val exists = st.schedules.any { it.id == s.id }
                    val list = if (exists) st.schedules.map { if (it.id == s.id) s else it } else st.schedules + s
                    st.copy(schedules = list)
                }
                adding = false
                editing = null
            },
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
private fun ScheduleDialog(initial: Schedule?, onDismiss: () -> Unit, onSave: (Schedule) -> Unit) {
    val start = rememberTimePickerState(initial?.startMin?.div(60) ?: 22, initial?.startMin?.rem(60) ?: 0)
    val end = rememberTimePickerState(initial?.endMin?.div(60) ?: 7, initial?.endMin?.rem(60) ?: 0)
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var editingStart by remember { mutableStateOf(true) }
    var days by remember { mutableStateOf(initial?.days ?: (1..7).toSet()) }
    var strict by remember { mutableStateOf(initial?.strict ?: false) }
    val startMin = start.hour * 60 + start.minute
    val endMin = end.hour * 60 + end.minute
    val valid = startMin != endMin && days.isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New schedule" else "Edit schedule") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name (optional)") },
                    placeholder = { Text("e.g. Work, Bedtime") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(true to "Starts ${hhmm(startMin)}", false to "Ends ${hhmm(endMin)}").forEach { (isStart, label) ->
                        FilterChip(selected = editingStart == isStart, onClick = { editingStart = isStart }, label = { Text(label) })
                    }
                }
                Spacer(Modifier.height(12.dp))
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
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.fillMaxWidth().clickable { strict = !strict }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Strict mode", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Cannot disable or delete while this schedule is active",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = strict, onCheckedChange = { strict = it })
                }
                if (startMin > endMin) {
                    Text(
                        "Runs overnight and ends the next morning.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    onSave(
                        Schedule(
                            id = initial?.id ?: UUID.randomUUID().toString(),
                            startMin = startMin,
                            endMin = endMin,
                            days = days,
                            name = name.trim(),
                            enabled = initial?.enabled ?: true,
                            strict = strict,
                            skipUntil = initial?.skipUntil ?: 0L,
                            mode = initial?.mode,
                            apps = initial?.apps,
                        ),
                    )
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

fun hhmm(minutes: Int) = "%02d:%02d".format(minutes / 60, minutes % 60)
