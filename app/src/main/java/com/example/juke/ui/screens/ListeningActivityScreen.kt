package com.example.juke.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.juke.account.Account
import com.example.juke.activity.ActivityApi
import com.example.juke.activity.ActivityBar
import com.example.juke.activity.ActivityCovers
import com.example.juke.activity.ActivityLogic
import com.example.juke.activity.ActivityPeriod
import com.example.juke.activity.ActivityReport
import com.example.juke.activity.ActivitySpan
import com.example.juke.analytics.AnalyticsManager
import com.example.juke.database.MusicDatabase
import com.example.juke.database.PlayEventEntity
import com.example.juke.network.SongTitle
import com.example.juke.ui.components.GlassButton
import com.example.juke.ui.components.GlassTopAppBar
import com.example.juke.ui.components.SettingsGroup
import com.example.juke.ui.icons.JukeIcons
import com.example.juke.ui.theme.GlassCard
import com.example.juke.utils.rememberJukeHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** What the signed-in account played, by week, month, year or in all, with one day or month a tap away. */
@Composable
fun ListeningActivityScreen(onNavigateBack: () -> Unit, bottomPadding: Dp = 0.dp) {
    val email by Account.email.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        GlassTopAppBar(
            title = { Text("Listening activity", fontWeight = FontWeight.Bold) },
            navigationIcon = {
                IconButton(onClick = onNavigateBack) {
                    Icon(JukeIcons.Back, "Back", tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        )
        val who = email
        if (who == null) Message("Log in to see your listening", "Your account is at the top of Settings.")
        // Keyed by account, so nothing loaded for one is ever shown to another.
        else androidx.compose.runtime.key(who) { ActivityContent(who, bottomPadding) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActivityContent(email: String, bottomPadding: Dp) {
    val context = LocalContext.current
    val haptic = rememberJukeHaptics()
    val today = remember { LocalDate.now() }
    val sharing = remember { AnalyticsManager.isEnabled(context) }

    var periodIndex by rememberSaveable { mutableIntStateOf(0) }
    var back by rememberSaveable { mutableIntStateOf(0) }
    var pickedDay by rememberSaveable { mutableStateOf<String?>(null) }
    val period = ActivityPeriod.entries[periodIndex]

    val loaded = remember { mutableStateMapOf<ActivitySpan, ActivityReport>() }
    var local by remember { mutableStateOf<List<PlayEventEntity>?>(null) }
    var firstDay by remember { mutableStateOf<LocalDate?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var syncing by remember { mutableStateOf(false) }
    var syncFailed by remember { mutableStateOf(false) }
    /** Bumped when the server has more than what is on screen. */
    var version by remember { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(0) }

    // Covers this device already has, for songs the server has none for: estimated days and today's listening.
    // Null until they are read, so that nothing is looked up too early.
    val covers by produceState<Map<String, String>?>(null) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val dao = MusicDatabase.getDatabase(context).trackDao()
                (dao.getAllTracks() + dao.getStreamTracks()).mapNotNull { t -> t.thumbnailUri?.let { SongTitle.key(t.title, t.artist) to it } }.toMap()
            }.getOrDefault(emptyMap())
        }
    }

    val wide = ActivityLogic.span(period, back, today)
    val day = pickedDay?.let(ActivityLogic::parseDay)
    val daySpan = day?.let { ActivitySpan(it, it) }

    suspend fun load(span: ActivitySpan) {
        when (val r = ActivityApi.load(span)) {
            is ActivityApi.Result.Ready -> {
                // Read after the server answered: a day reported in between is then in neither copy for a
                // moment, never in both.
                local = withContext(Dispatchers.IO) { runCatching { AnalyticsManager.unreported(context, email) }.getOrDefault(emptyList()) }
                loaded[span] = r.report
                firstDay = r.report.firstDay?.let(ActivityLogic::parseDay) ?: firstDay
                error = null
            }
            is ActivityApi.Result.Failed -> if (loaded[span] == null) error = r.message
        }
    }

    LaunchedEffect(wide, version, attempt) { load(wide) }
    LaunchedEffect(daySpan, version, attempt) { daySpan?.let { load(it) } }
    LaunchedEffect(attempt) {
        // Whatever the screen loaded first says how old the copy is.
        val first = snapshotFlow { loaded.values.firstOrNull() }.filterNotNull().first()
        // A day this phone sent after the last check, or minutes before it, may not be in the copy yet.
        if (!first.stale && AnalyticsManager.lastReportSent(context) + SETTLE_MS < first.syncedAt) return@LaunchedEffect
        syncing = true
        syncFailed = false
        try {
            repeat(MAX_STEPS) {
                val step = ActivityApi.sync()
                if (step == null) { syncFailed = true; return@LaunchedEffect }
                if (step.added > 0 || !step.more) version++
                if (!step.more) return@LaunchedEffect
            }
        } finally {
            syncing = false
        }
    }

    val rows = local.orEmpty()
    val report = loaded[wide]?.let { ActivityLogic.withLocal(it, rows, wide) }
    val detail = if (daySpan == null) report else loaded[daySpan]?.let { ActivityLogic.withLocal(it, rows, daySpan) }

    SecondaryTabRow(selectedTabIndex = periodIndex, containerColor = Color.Transparent, divider = {}) {
        ActivityPeriod.entries.forEachIndexed { i, p ->
            Tab(
                selected = i == periodIndex,
                onClick = { haptic.tick(); periodIndex = i; back = 0; pickedDay = null; error = null },
                text = { Text(p.label, maxLines = 1) }
            )
        }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = bottomPadding + 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "summary") {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpanPicker(
                        title = ActivityLogic.title(period, wide, back, today),
                        arrows = period != ActivityPeriod.ALL,
                        canGoBack = firstDay.let { it != null && it < wide.from },
                        canGoForward = back > 0,
                        onBack = { haptic.click(); back++; pickedDay = null; error = null },
                        onForward = { haptic.click(); back--; pickedDay = null; error = null }
                    )
                    when {
                        report != null -> {
                            Totals(report, ActivityLogic.comparison(period, report, wide, running = back == 0))
                            if (syncing && report.importing) Note("Still copying your older listening, so totals can grow.")
                            if (report.ms > 0) {
                                val bars = ActivityLogic.bars(period, wide, report)
                                Bars(bars, day) { bar ->
                                    haptic.click()
                                    if (bar.month) {
                                        back = ActivityLogic.monthsBack(bar.start, today)
                                        periodIndex = ActivityPeriod.MONTH.ordinal
                                    } else pickedDay = bar.start.toString().takeIf { it != pickedDay }
                                }
                                if (bars.any { it.estimated }) Note("Faded bars are estimated from when songs started. Exact counting, and top albums, start on ${longDate(report.estimatedBefore)}.")
                            }
                        }
                        error != null -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(error.orEmpty(), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                            GlassButton({ error = null; attempt++ }) { Text("Try again") }
                        }
                        else -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 24.dp))
                    }
                }
            }
        }
        if (report != null && report.ms == 0L) item(key = "empty") {
            Text(
                when {
                    syncing || report.importing -> "Copying your listening. This can take a minute the first time."
                    back > 0 -> "No listening in this ${period.label.lowercase()}."
                    else -> "Nothing here yet. Play some music and it will show up."
                },
                Modifier.fillMaxWidth().padding(24.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        if (day != null) item(key = "day") {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        day.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold
                    )
                    if (detail != null) Text(
                        counts(detail, ActivityLogic.duration(detail.ms)),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton({ pickedDay = null }) { Text("Whole ${period.label.lowercase()}") }
            }
        }
        if (detail != null && detail.ms > 0) {
            if (detail.topSongs.isNotEmpty()) item(key = "songs") {
                Ranking(if (day != null) "Songs" else "Top songs", remember(detail.topSongs, covers) {
                    detail.topSongs.map { Ranked(it.title, it.artist, it.image ?: covers?.get(SongTitle.key(it.title, it.artist)), it.ms, it.plays, it.spotifyId) }
                }, art = true, lookUp = covers != null)
            }
            if (detail.topArtists.isNotEmpty()) item(key = "artists") {
                Ranking(if (day != null) "Artists" else "Top artists", detail.topArtists.map { Ranked(it.name, null, null, it.ms, it.plays) }, art = false)
            }
            if (detail.topAlbums.isNotEmpty()) item(key = "albums") {
                Ranking(if (day != null) "Albums" else "Top albums", detail.topAlbums.map { Ranked(it.name, null, it.image, it.ms, it.plays) }, art = true)
            }
            if (detail.hours.any { it > 0 }) item(key = "hours") { Hours(detail.hours) }
        }
        item(key = "status") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val synced = report?.syncedAt ?: 0
                when {
                    syncing -> Note("Checking for new listening…")
                    syncFailed -> Note("Couldn't check for new listening. Showing what was saved before.")
                    synced > 0 -> Note("Checked ${checkedAt(synced, today)}. A finished day is sent the next time JUKES opens and can take a few minutes to appear.")
                }
                if (rows.isNotEmpty()) Note("Today's listening comes from this device only.")
                if (Account.isDesktop) Note("Listening on this computer isn't counted yet, only on your phones.")
                else if (!sharing) Note("New listening isn't being recorded because \"Share usage and listening stats\" is off in Power Tools.")
            }
        }
    }
}

/** PostHog can take a few minutes to show a report it has accepted. */
private const val SETTLE_MS = 5 * 60_000L
/** A first import is at most 13 months of estimates plus the reports; this only stops a loop that never ends. */
private const val MAX_STEPS = 40

@Composable
private fun Note(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Message(title: String, text: String) {
    Column(Modifier.fillMaxWidth().padding(32.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun SpanPicker(title: String, arrows: Boolean, canGoBack: Boolean, canGoForward: Boolean, onBack: () -> Unit, onForward: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        if (!arrows) return@Row
        // One chevron glyph, turned: the icon set has no sideways pair.
        IconButton(onBack, enabled = canGoBack) {
            Icon(JukeIcons.ChevronDown, "Earlier", Modifier.rotate(90f).alpha(if (canGoBack) 1f else 0.3f), tint = MaterialTheme.colorScheme.onSurface)
        }
        IconButton(onForward, enabled = canGoForward) {
            Icon(JukeIcons.ChevronDown, "Later", Modifier.rotate(-90f).alpha(if (canGoForward) 1f else 0.3f), tint = MaterialTheme.colorScheme.onSurface)
        }
    }
}

private fun plays(n: Int) = if (n == 1) "1 play" else "${"%,d".format(n)} plays"
private fun counts(r: ActivityReport, lead: String? = null) =
    listOfNotNull(lead, plays(r.plays), if (r.songs == 1) "1 song" else "${"%,d".format(r.songs)} songs").joinToString(", ")

@Composable
private fun Totals(report: ActivityReport, comparison: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(ActivityLogic.duration(report.ms), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        if (report.plays > 0) Text(counts(report), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (comparison != null) Text(comparison, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Bars(bars: List<ActivityBar>, picked: LocalDate?, onPick: (ActivityBar) -> Unit) {
    val top = bars.maxOfOrNull { it.ms }?.coerceAtLeast(1) ?: return
    val locale = Locale.getDefault()
    Row(Modifier.fillMaxWidth().height(132.dp), horizontalArrangement = Arrangement.spacedBy(if (bars.size > 14) 2.dp else 6.dp)) {
        bars.forEachIndexed { i, bar ->
            val name = bar.start.format(DateTimeFormatter.ofPattern(if (bar.month) "MMMM yyyy" else "EEEE d MMMM", locale))
            val label = when {
                bar.month -> if (bars.size <= 12 || i % 3 == 0) bar.start.month.getDisplayName(if (bars.size <= 6) TextStyle.SHORT else TextStyle.NARROW, locale) else ""
                bars.size <= 7 -> bar.start.dayOfWeek.getDisplayName(TextStyle.NARROW, locale)
                else -> bar.start.dayOfMonth.let { if (it == 1 || it % 7 == 1) it.toString() else "" }
            }
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    // Not clipped: a two-digit date is wider than its bar.
                    .clickable(enabled = bar.ms > 0, role = Role.Button) { onPick(bar) }
                    .semantics {
                        contentDescription = "$name, ${ActivityLogic.duration(bar.ms)}" + if (bar.estimated) ", estimated" else ""
                        selected = bar.start == picked
                    },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    val share = bar.ms.toFloat() / top
                    val colour = MaterialTheme.colorScheme.primary
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .then(if (bar.ms > 0) Modifier.fillMaxHeight(share.coerceAtLeast(0.03f)) else Modifier.height(2.dp))
                            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                            .background(
                                when {
                                    bar.ms == 0L -> MaterialTheme.colorScheme.outlineVariant
                                    picked != null && picked != bar.start -> colour.copy(alpha = 0.3f)
                                    bar.estimated -> colour.copy(alpha = 0.55f)
                                    else -> colour
                                }
                            )
                    )
                }
                Text(
                    label, Modifier.height(20.dp).padding(top = 4.dp).clearAndSetSemantics {},
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, softWrap = false, overflow = TextOverflow.Visible
                )
            }
        }
    }
}

private data class Ranked(val title: String, val subtitle: String?, val image: String?, val ms: Long, val plays: Int, val spotifyId: String? = null)

@Composable
private fun Ranking(title: String, rows: List<Ranked>, art: Boolean, lookUp: Boolean = false) {
    var all by remember { mutableStateOf(false) }
    SettingsGroup(title) {
        Column(Modifier.padding(vertical = 4.dp)) {
            (if (all) rows else rows.take(SHORT_LIST)).forEachIndexed { i, r ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 6.dp).semantics(mergeDescendants = true) {},
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("${i + 1}", Modifier.size(width = 22.dp, height = 20.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (art) Cover(r, lookUp)
                    Column(Modifier.weight(1f)) {
                        Text(r.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!r.subtitle.isNullOrBlank()) Text(
                            r.subtitle, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(ActivityLogic.duration(r.ms), style = MaterialTheme.typography.bodyMedium)
                        Text(plays(r.plays), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (rows.size > SHORT_LIST) TextButton({ all = !all }, Modifier.padding(start = 4.dp)) { Text(if (all) "Show fewer" else "Show ${rows.size}") }
        }
    }
}

private const val SHORT_LIST = 5

/** A row's cover. One that is missing or does not load is looked up; a music note shows until there is one. */
@Composable
private fun Cover(r: Ranked, lookUp: Boolean) {
    val context = LocalContext.current
    var url by remember(r.title, r.subtitle, r.image) { mutableStateOf(r.image) }
    var lookedUp by remember(r.title, r.subtitle, r.image) { mutableStateOf(false) }
    if (lookUp && url == null && !lookedUp && r.subtitle != null) LaunchedEffect(r.title, r.subtitle, r.image) {
        val found = ActivityCovers.find(context, r.title, r.subtitle, r.spotifyId)
        lookedUp = true
        url = found
    }
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(JukeIcons.MusicNote, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
        url?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onError = { url = null }) }
    }
}

@Composable
private fun Hours(hours: List<Long>) {
    val top = hours.maxOrNull()?.coerceAtLeast(1) ?: return
    val peak = hours.indexOf(top)
    SettingsGroup("Time of day") {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val busiest = "Most between $peak:00 and ${(peak + 1) % 24}:00"
            Text(busiest, style = MaterialTheme.typography.bodyMedium)
            Row(
                Modifier.fillMaxWidth().height(64.dp).clearAndSetSemantics {},
                horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom
            ) {
                hours.forEach { ms ->
                    Box(
                        Modifier.weight(1f)
                            .then(if (ms > 0) Modifier.fillMaxHeight((ms.toFloat() / top).coerceAtLeast(0.04f)) else Modifier.height(2.dp))
                            .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                            .background(if (ms > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
                    )
                }
            }
            Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
                listOf("0:00", "6:00", "12:00", "18:00").forEach {
                    Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private fun longDate(day: String?): String =
    day?.takeIf { it < "9999" }?.let(ActivityLogic::parseDay)?.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.getDefault())) ?: "later"

private fun checkedAt(ms: Long, today: LocalDate): String {
    val at = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    val time = at.format(DateTimeFormatter.ofPattern("HH:mm"))
    return if (at.toLocalDate() == today) "today at $time" else "${at.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))} at $time"
}
