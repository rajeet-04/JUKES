package com.example.juke.wrapped

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle as DateStyle
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun accentFor(card: Card): Color = when (card) {
    Card.Open, Card.TopSongs, Card.Share -> W.Coral
    Card.Minutes, Card.Days -> W.Sky
    Card.Songs, Card.Sound -> W.Mint
    Card.Persona, Card.When -> W.Pink
    Card.TopArtists -> W.Gold
    Card.TopAlbums -> W.Amber
    Card.Sources, Card.HowCounted, Card.Empty -> W.Steel
}

/** The artwork blurred behind each card: a different cover per card where there are enough. */
internal fun artFor(card: Card, r: WrappedReport): String? {
    val covers = (r.topSongs.mapNotNull { it.image } + r.topAlbums.mapNotNull { it.image }).distinct()
    fun cover(i: Int) = covers.getOrNull(i % covers.size.coerceAtLeast(1))
    return when (card) {
        Card.Open, Card.TopSongs, Card.Share -> cover(0)
        Card.Minutes -> cover(1)
        Card.Songs -> cover(2)
        Card.Persona -> cover(3)
        Card.Days -> cover(4)
        Card.When -> cover(5)
        Card.TopArtists -> r.topArtists.firstNotNullOfOrNull { it.image } ?: cover(0)
        Card.TopAlbums -> r.topAlbums.firstNotNullOfOrNull { it.image } ?: cover(1)
        Card.Sound -> r.topArtists.mapNotNull { it.image }.getOrNull(1) ?: cover(2)
        Card.Sources, Card.HowCounted, Card.Empty -> null
    }
}

@Composable
internal fun CardBody(card: Card, r: WrappedReport, clock: Clock, actions: CardActions, modifier: Modifier) {
    val accent = accentFor(card)
    // The minutes count heats the whole screen, so it is made here, under everything the card draws.
    val heat = if (card == Card.Minutes) rememberCount(r.minutes, MinuteMilestones, clock, delayMs = 300, colors = W.Heat) else null
    Column(if (heat != null) modifier.heatTint(heat) else modifier) {
        when (card) {
            Card.Open -> Open(r, clock, accent)
            Card.Minutes -> Minutes(r, clock, heat!!, actions)
            Card.Songs -> Songs(r, clock, accent)
            Card.Persona -> PersonaCard(r, clock, accent)
            Card.TopSongs -> TopSongs(r, clock, accent, actions)
            Card.TopArtists -> TopArtists(r, clock, accent)
            Card.TopAlbums -> TopAlbums(r, clock, accent)
            Card.Sound -> Sound(r, clock, accent, actions)
            Card.Days -> Days(r, clock, accent)
            Card.When -> When(r, clock, accent)
            Card.Sources -> Sources(r, clock, accent)
            Card.Share -> ShareCard(r, clock, accent, actions)
            Card.HowCounted -> HowCounted(r, clock, actions)
            Card.Empty -> Empty(r, clock, actions)
        }
    }
}

private val Bold = SpanStyle(color = W.Paper, fontWeight = FontWeight.Bold)

@Composable
private fun Kicker(text: String, clock: Clock, top: Int = 8) =
    Txt(text, 18.sp, weight = FontWeight.SemiBold, color = W.Soft, modifier = Modifier.padding(top = top.dp).rise(clock))

@Composable
private fun Footnote(text: String, modifier: Modifier = Modifier) = Txt(text, 13.sp, color = W.Muted, line = 1.5f, modifier = modifier)

@Composable
private fun ColumnScope.Fill() = Spacer(Modifier.weight(1f))

/* ---- 1 Opener ---- */

@Composable
private fun ColumnScope.Open(r: WrappedReport, c: Clock, accent: Color) {
    Fill()
    Txt("This was your", 18.sp, weight = FontWeight.SemiBold, modifier = Modifier.rise(c, 100))
    FitTxt("${r.year}", 100.sp, line = 0.9f, modifier = Modifier.padding(top = 6.dp).rise(c, 250).float(3f, 6f))
    Txt("so far", 40.sp, style = W.Wide, color = accent, line = 1f, modifier = Modifier.padding(top = 4.dp).rise(c, 400).shimmer(4.5f))
    val note = r.estimatedBefore?.let { "Measured since ${shortDate(it)}, estimated before that from the songs you started. December is still playing." }
        ?: "Counted from ${shortDate(r.firstDay) ?: "your first song"}. December is still playing."
    Txt(note, 16.sp, color = W.Soft, line = 1.5f, modifier = Modifier.padding(top = 22.dp).widthIn(max = 310.dp).rise(c, 550))
    Row(Modifier.fillMaxWidth().padding(top = 28.dp).rise(c, 700), verticalAlignment = Alignment.CenterVertically) {
        Pill("Here until 31 Dec")
        Fill2()
        Txt("Tap to start", 13.sp, color = W.Muted, modifier = Modifier.float(2f, 2.2f))
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Fill2() = Spacer(Modifier.weight(1f))

/* ---- 2 Minutes ---- */

@Composable
private fun ColumnScope.Minutes(r: WrappedReport, c: Clock, minutesCount: Count, actions: CardActions) {
    Txt("You pressed play and kept going.", 26.sp, weight = FontWeight.Bold, line = 1.2f,
        modifier = Modifier.padding(top = 40.dp).widthIn(max = 300.dp).rise(c))
    Column(
        Modifier.padding(top = 36.dp).fillMaxWidth().pop(c, 300).jolt(minutesCount).rattle(minutesCount, 2f)
            .shimmer(5.5f, strength = 0.12f).clip(RoundedCornerShape(22.dp)).background(W.Panel)
            .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 18.dp)
            .semantics { contentDescription = "${count(r.minutes)} minutes listened" }
    ) {
        CountTag(minutesCount)
        val places = remember(r.minutes) { digits(r.minutes).size }
        Row(Modifier.padding(top = 10.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(places) { i -> Wheel(place = places - 1 - i, count = minutesCount, modifier = Modifier.weight(1f)) }
        }
        Txt("MINUTES LISTENED", 12.sp, weight = FontWeight.Bold, color = W.Muted, tracking = 0.06f, modifier = Modifier.padding(top = 12.dp))
    }
    NextMilestone(minutesCount, "minutes", c, Modifier.padding(top = 10.dp))
    val hours = (r.minutes / 60.0).roundToInt()
    Txt(buildAnnotatedString {
        append("That's about "); withStyle(Bold) { append("${count(hours)} hours") }
        append(", spread over ${count(r.activeDays)} days.")
    }, 17.sp, color = W.Soft, line = 1.5f, modifier = Modifier.padding(top = 22.dp).rise(c, 600))
    Fill()
    val rule = r.estimatedBefore?.let { "Before ${shortDate(it)}, a play counts as the song's length or until the next song started. " }
        ?: "Minutes count only while music is playing. "
    Txt(buildAnnotatedString {
        append(rule); withStyle(SpanStyle(color = W.Paper, fontWeight = FontWeight.SemiBold)) { append("How we counted") }
    }, 13.sp, color = W.Muted, line = 1.5f, modifier = Modifier.clickable(onClick = actions.howCounted))
}

/** One tape-counter wheel: the digit at [place] (0 = ones), rolling with each run of the count (wheelPosition). */
@Composable
private fun Wheel(place: Int, count: Count, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val style = W.Narrow.merge(TextStyle(fontSize = 54.sp))
    Box(
        modifier.height(92.dp).clip(RoundedCornerShape(12.dp)).background(W.Ink).drawWithCache {
            val glyphs = (0..9).map { measurer.measure("$it", style) }
            onDrawBehind {
                val pos = wheelPosition(count.stage(), place)
                val base = kotlin.math.floor(pos).toInt()
                val f = pos - base
                for ((k, dy) in listOf(base to -f, base + 1 to 1 - f)) {
                    val g = glyphs[((k % 10) + 10) % 10]
                    drawCount(count, g, Offset((size.width - g.size.width) / 2f, (size.height - g.size.height) / 2f + dy * size.height))
                }
            }
        }
    )
}

/* ---- 3 Songs, plays, skips ---- */

@Composable
private fun ColumnScope.Songs(r: WrappedReport, c: Clock, accent: Color) {
    Kicker("You played", c, top = 40)
    val songsCount = rememberCount(r.distinctSongs, SongMilestones, c, delayMs = 150, colors = levelColors(accent))
    CountTag(songsCount, Modifier.padding(top = 10.dp))
    Ticker(
        songsCount, fontSize = 112.sp,
        modifier = Modifier.padding(top = 6.dp).pop(c, 150).float(3f, 6f).rattle(songsCount, 5f)
            .semantics { contentDescription = "${count(r.distinctSongs)} different songs" },
    )
    Txt("different songs", 30.sp, style = W.Wide, line = 1f, modifier = Modifier.rise(c, 300))
    NextMilestone(songsCount, "songs", c, Modifier.padding(top = 10.dp))
    Row(
        Modifier.padding(top = 28.dp).fillMaxWidth().rise(c, 500).drawWithCache {
            onDrawBehind { drawLine(W.Rule, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }
        }.padding(top = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        for ((k, v) in listOf("Plays" to count(r.plays), "Skips" to count(r.skips), "Skip rate" to "${(r.skipRate * 100).roundToInt()}%")) {
            Column(Modifier.weight(1f)) {
                Txt(k, 12.sp, weight = FontWeight.SemiBold, color = W.Muted)
                FitTxt(v, 34.sp, style = W.Narrow, line = 1.05f, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
    if (skipsPartial(r)) {
        val since = shortDate(r.estimatedBefore)
        val measured = measuredPlays(r)
        Footnote(
            if (measured != null) "Skips and the skip rate count from $since, when detailed reports began: ${count(r.skips)} skips in about ${count(measured)} plays since then."
            else "Skips count from $since, when detailed reports began.",
            Modifier.padding(top = 14.dp).rise(c, 650),
        )
    }
    Fill()
    Txt(skipLine(r), 17.sp, line = 1.45f, modifier = Modifier.rise(c, 800))
}

/* ---- 4 Persona ---- */

@Composable
private fun ColumnScope.PersonaCard(r: WrappedReport, c: Clock, accent: Color) {
    val p = remember(r) { personaFor(r) }
    Kicker("Your listening reads like a", c, top = 64)
    Txt("${p.first}\n${p.second}", 46.sp, style = W.Wide, color = accent, line = 0.95f, modifier = Modifier.padding(top = 12.dp).rise(c, 200).float(4f, 7f).shimmer(5f))
    Column(Modifier.padding(top = 40.dp)) {
        p.traits.forEachIndexed { i, (axis, value) ->
            Row(
                Modifier.fillMaxWidth().rise(c, 450 + i * 100).drawWithCache {
                    onDrawBehind { drawLine(W.Rule, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }
                }.padding(vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt(axis, 13.sp, weight = FontWeight.SemiBold, color = W.Muted, modifier = Modifier.width(64.dp))
                Txt(value, 17.sp, weight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp))
            }
        }
    }
    Fill()
    Footnote("A playful reading of your own listening. Nobody else's data is used.")
}

/* ---- 5 Top songs ---- */

@Composable
private fun ColumnScope.TopSongs(r: WrappedReport, c: Clock, accent: Color, actions: CardActions) {
    val songs = r.topSongs
    Kicker(if (songs.size >= 5) "Your top 5 songs" else "Your top songs", c)
    Column(Modifier.padding(top = 12.dp)) {
        val rest = songs.drop(1).withIndex().reversed()
        rest.forEachIndexed { i, (idx, s) ->
            Row(
                Modifier.height(54.dp).rise(c, 100 + i * 120),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val a = 0.6f + (i.toFloat() / (rest.size - 1).coerceAtLeast(1)) * 0.4f
                Txt("${idx + 2}", 24.sp, style = W.Narrow, color = W.Muted.copy(alpha = a), modifier = Modifier.width(22.dp))
                Art(s.image, 42.dp, accent, s.title, radius = 6.dp, modifier = Modifier.padding(start = 12.dp))
                Column(Modifier.padding(start = 12.dp)) {
                    Txt(s.title, 15.sp, weight = FontWeight.SemiBold, color = W.Paper.copy(alpha = a), maxLines = 1)
                    Txt(s.artist, 13.sp, color = W.Muted.copy(alpha = a), maxLines = 1)
                }
            }
        }
    }
    val top = songs.first()
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 18.dp)) {
        val art = minOf(270.dp, maxWidth - 50.dp, maxHeight - 96.dp).coerceAtLeast(96.dp)
        Column {
            Box(Modifier.pop(c, 700).breathe(0.025f, 6f)) {
                Art(top.image, art, accent, top.title, modifier = Modifier.padding(start = 50.dp), description = "Album art of your number one song")
                Txt("1", 96.sp, style = W.Narrow, color = accent, line = 1f, modifier = Modifier.offset((-6).dp, (-30).dp))
            }
            Column(Modifier.padding(start = 50.dp, top = 16.dp).rise(c, 900)) {
                Txt(top.title, 26.sp, style = W.Wide, line = 1.05f, maxLines = 2)
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (actions.playing != null) Equalizer(accent, Modifier.padding(end = 8.dp))
                    Txt("${top.artist}, played ${count(top.plays)} times", 15.sp, color = W.Soft, maxLines = 2)
                }
            }
        }
    }
}

/* ---- 6 Top artists ---- */

@Composable
private fun ColumnScope.TopArtists(r: WrappedReport, c: Clock, accent: Color) {
    val named = r.topArtists.filter { it.name != null }
    val top = named.first()
    val name = top.name!!
    Kicker("Your most played artist", c)
    Column(Modifier.padding(top = 14.dp).fillMaxWidth().clipToBounds().semantics { contentDescription = name }) {
        val line = remember(name) { List(4) { name.uppercase() }.joinToString("  ") }
        repeat(5) { i ->
            val outlined = i % 2 == 1
            Txt(
                line, 62.sp, line = 0.95f, maxLines = 1,
                style = if (outlined) W.Narrow.merge(TextStyle(drawStyle = Stroke(width = 4f))) else W.Narrow,
                color = accent,
                modifier = Modifier.wrapContentWidth(Alignment.Start, unbounded = true)
                    .offset(x = if (outlined) (-70).dp else 0.dp)
                    .rise(c, i * 80, fromX = if (outlined) 60f else -60f)
                    .drift(if (outlined) -26f else 26f, 12f, phase = i * 0.13f), // rows slide past each other
            )
        }
    }
    Row(Modifier.padding(top = 20.dp).rise(c, 600), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.pulseRing(accent)) { Art(top.image, 84.dp, accent, name, radius = 42.dp, description = "Photo of $name") }
        Column(Modifier.padding(start = 16.dp)) {
            Txt(name, 28.sp, style = W.Wide, line = 1f, maxLines = 2)
            Txt("${count(top.minutes)} minutes", 15.sp, color = W.Soft, modifier = Modifier.padding(top = 6.dp))
        }
    }
    Fill()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        named.drop(1).forEachIndexed { i, a ->
            Row(Modifier.rise(c, 800 + i * 80)) {
                Txt("${i + 2}", 15.sp, style = W.Narrow, color = W.Muted, modifier = Modifier.width(22.dp))
                Txt(a.name!!, 15.sp, weight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

/* ---- 7 Top albums ---- */

@Composable
private fun ColumnScope.TopAlbums(r: WrappedReport, c: Clock, accent: Color) {
    val named = r.topAlbums.filter { it.name != null }
    val top = named.first()
    Kicker("Your top albums", c)
    BoxWithConstraints(Modifier.padding(top = 22.dp).fillMaxWidth().height(290.dp)) {
        val k = (maxWidth.value / 342f * 0.92f).coerceAtMost(1.1f)
        val pos = listOf(Triple(102, 6, 8f), Triple(68, 18, 3f), Triple(34, 30, -3f), Triple(0, 20, -7f))
        val crate = named.take(4).reversed() // back to front, #1 last so it lands on top
        crate.forEachIndexed { i, a ->
            val (x, y, deg) = pos[4 - crate.size + i]
            Box(Modifier.offset((x * k).dp, y.dp).rotate(deg).pop(c, 100 + i * 120).float(5f, 7f, phase = i * 0.23f).sway(1.2f, 9f, phase = i * 0.31f)) {
                Art(a.image, (240 * k).coerceAtMost(260f).dp, accent, a.name!!, modifier = Modifier.shadow(18.dp, RoundedCornerShape(8.dp), ambientColor = Color.Black, spotColor = Color.Black))
            }
        }
    }
    Column(Modifier.rise(c, 600)) {
        Txt("#1 ALBUM", 13.sp, weight = FontWeight.Bold, color = accent)
        Txt(top.name!!, 26.sp, style = W.Wide, line = 1.05f, maxLines = 2, modifier = Modifier.padding(top = 4.dp))
        Txt("${count(top.minutes)} minutes", 15.sp, color = W.Soft, modifier = Modifier.padding(top = 4.dp))
    }
    Fill()
    named.drop(1).chunked(2).forEachIndexed { row, pair ->
        Row(Modifier.fillMaxWidth().padding(top = if (row == 0) 0.dp else 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            pair.forEachIndexed { j, a ->
                Row(Modifier.weight(1f)) {
                    Txt("${row * 2 + j + 2}", 14.sp, style = W.Narrow, color = W.Muted)
                    Txt(a.name!!, 14.sp, weight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(start = 10.dp))
                }
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    if (r.estimatedBefore != null) Footnote("Albums count from ${shortDate(r.estimatedBefore)}.", Modifier.padding(top = 12.dp))
}

/* ---- 8 Genres, or the colours of the top artists when no genres came back ---- */

@Composable
private fun ColumnScope.Sound(r: WrappedReport, c: Clock, accent: Color, actions: CardActions) {
    if (r.topGenres.isNotEmpty()) {
        Kicker("Your sound, by genre", c)
        val genres = r.topGenres.take(5)
        val play = actions.play.takeIf { genres.any { it.song != null } }
        // The genre whose song is playing is lit; with no music, the top one.
        val lit = genres.indexOfFirst { it.song != null && it.song == actions.playing }.takeIf { it >= 0 } ?: 0
        if (play != null) Txt("Tap a genre to hear it", 13.sp, color = W.Muted, modifier = Modifier.padding(top = 6.dp).rise(c, 700))
        Column(Modifier.padding(top = 22.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val sizes = listOf(58, 44, 36, 30, 25)
            genres.forEachIndexed { i, g ->
                val song = g.song
                FitTxt(
                    genreName(g.genre), sizes[i].sp, style = W.Medium, line = 1f,
                    color = if (i == lit) accent else W.Paper.copy(alpha = 0.92f - i * 0.13f),
                    modifier = Modifier.rise(c, 100 + i * 100).drift(5f, 9f, phase = i * 0.2f)
                        .then(if (i == lit) Modifier.shimmer(4f, strength = 0.3f) else Modifier).then(
                        if (play != null && song != null) Modifier.clickable(role = Role.Button, onClickLabel = "Play ${genreName(g.genre)}") { play(song) }
                        else Modifier
                    ),
                )
            }
        }
        val now = genres.getOrNull(lit)?.song?.takeIf { play != null && it == actions.playing }
        if (now != null) Row(Modifier.padding(top = 18.dp).rise(c, 700), verticalAlignment = Alignment.CenterVertically) {
            Equalizer(accent, Modifier.padding(end = 8.dp))
            Txt("Playing ${now.title} · ${now.artist.substringBefore(',')}", 13.sp, color = W.Soft, maxLines = 1)
        }
    } else {
        Kicker("Your sound palette", c)
        val artists = r.topArtists.filter { it.name != null }.take(5)
        Txt(
            if (artists.isEmpty()) "No genre tags came back this time. They'll show up here when they do."
            else "No genre tags came back for your artists, so here are the colours of the artists you played most.",
            15.sp, color = W.Muted, line = 1.45f, modifier = Modifier.padding(top = 8.dp).rise(c, 100),
        )
        if (artists.isNotEmpty()) {
            val swatches = rememberSwatches(artists.map { it.image }, listOf(W.Coral, W.Sky, W.Amber, W.Mint, W.Pink))
            Row(Modifier.padding(top = 26.dp).fillMaxWidth().height(260.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                val hs = listOf(1f, 0.78f, 0.64f, 0.52f, 0.40f)
                artists.forEachIndexed { i, _ ->
                    Box(Modifier.weight(1f).fillMaxHeight(hs[i]).grow(c, 200 + i * 80).clip(RoundedCornerShape(8.dp)).background(swatches[i]))
                }
                repeat(5 - artists.size) { Spacer(Modifier.weight(1f)) }
            }
            Row(Modifier.padding(top = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                artists.forEach { Txt(it.name!!, 11.sp, color = W.Muted, maxLines = 2, align = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f)) }
                repeat(5 - artists.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/* ---- 9 Days and streak ---- */

@Composable
private fun ColumnScope.Days(r: WrappedReport, c: Clock, accent: Color) {
    val t = LocalAmbient.current
    Column(Modifier.padding(top = 8.dp).rise(c).float(3f, 7f)) {
        Txt("${count(r.activeDays)} days\nwith music", 42.sp, style = W.Wide, line = 0.95f)
        Txt(buildAnnotatedString {
            append("Longest run: "); withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold)) { append("${count(r.longestStreak)} days") }
            append(" in a row")
        }, 17.sp, color = W.Soft, modifier = Modifier.padding(top = 10.dp))
    }
    if (r.activeDates.isNotEmpty()) {
        val today = remember { LocalDate.now() }
        val months = remember(r) { calendar(r.year, r.activeDates, today) }
        val streak = remember(r) { streakDates(r.activeDates) }
        val measurer = rememberTextMeasurer()
        val label = TextStyle(fontFamily = W.Body.fontFamily, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = W.Muted)
        val names = remember { (1..12).map { java.time.Month.of(it).getDisplayName(DateStyle.SHORT, Locale.getDefault()) } }
        Canvas(
            Modifier.padding(top = 26.dp).fillMaxWidth().height(180.dp)
                .semantics { contentDescription = "Calendar of ${r.year}. Each bright dot is a day you listened." }
        ) {
            val labelW = 34.dp.toPx()
            val gap = 2.dp.toPx()
            val dot = ((size.width - labelW - gap * 30) / 31f).coerceAtMost(9.dp.toPx())
            val rowH = size.height / 12f
            months.forEachIndexed { m, days ->
                val y = m * rowH + (rowH - dot) / 2
                val t = measurer.measure(names[m], label)
                drawText(t, topLeft = Offset(0f, m * rowH + (rowH - t.size.height) / 2))
                days.forEachIndexed { d, mark ->
                    val iso = LocalDate.of(r.year, m + 1, d + 1).toString()
                    val color = when {
                        mark == DayMark.Listened && iso in streak -> accent
                        mark == DayMark.Listened -> Color(0xFFC9CDD3)
                        mark == DayMark.Quiet -> Color(0xFF3A3A41)
                        else -> Color(0xFF1C1C21)
                    }
                    // A slow wave of light runs along the longest streak once the calendar has filled in.
                    val wave = if (iso in streak && t() > 0f) 0.6f + 0.4f * (sin(t() * 2.4f - (m * 31 + d) * 0.3f) + 1f) / 2f else 1f
                    val lit = (0.12f + 0.88f * eased(c, 200 + (m * 31 + d) * 4, 400)) * wave
                    drawCircle(color.copy(alpha = color.alpha * lit), radius = dot / 2, center = Offset(labelW + d * (dot + gap) + dot / 2, y + dot / 2))
                }
            }
        }
    }
    Fill()
    Footnote(
        r.estimatedBefore?.let { "Days before ${shortDate(it)} are counted from the songs you started." }
            ?: "A day counts when any music played that day."
    )
}

/* ---- 10 When ---- */

@Composable
private fun ColumnScope.When(r: WrappedReport, c: Clock, accent: Color) {
    val t = LocalAmbient.current
    val hours = r.byHour.let { if (it.size == 24) it else List(24) { i -> it.getOrElse(i) { 0 } } }
    val peak = peakIndex(hours)
    Kicker("Your hour", c)
    FitTxt(hourLabel(peak), 60.sp, color = accent, line = 0.95f, modifier = Modifier.padding(top = 4.dp).rise(c, 150))
    Canvas(Modifier.padding(top = 22.dp).fillMaxWidth().height(150.dp).semantics { contentDescription = "Minutes by hour of day, peaking at ${hourLabel(peak)}" }) {
        val max = hours.max().coerceAtLeast(1)
        val bottom = size.height - 4.dp.toPx()
        drawLine(W.Paper.copy(alpha = 0.16f), Offset(0f, bottom), Offset(size.width, bottom), 1.dp.toPx())
        val pts = hours.mapIndexed { i, v -> Offset(i * size.width / 23f, bottom - v.toFloat() / max * (bottom - 6.dp.toPx())) }
        val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
        val measure = PathMeasure().apply { setPath(path, false) }
        val drawn = Path()
        measure.getSegment(0f, measure.length * eased(c, 300, 1400), drawn, true)
        drawPath(drawn, accent, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        val dot = eased(c, 1500, 500)
        if (dot > 0f) drawCircle(accent, radius = 6.dp.toPx() * dot, center = pts[peak])
        val s = t()
        if (dot >= 1f && s > 0f) { // the peak keeps pulsing
            val p = (s / 2.4f) % 1f
            drawCircle(accent.copy(alpha = (1f - p) * 0.5f), radius = 6.dp.toPx() + p * 16.dp.toPx(), center = pts[peak], style = Stroke(2.dp.toPx()))
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("12a", "6a", "12p", "6p", "11p").forEach { Txt(it, 11.sp, color = W.Muted) }
    }
    val days = r.byWeekday.let { if (it.size == 7) it else List(7) { i -> it.getOrElse(i) { 0 } } }
    val topDay = peakIndex(days)
    Txt(buildAnnotatedString {
        append("Your day: "); withStyle(SpanStyle(color = W.Paper)) { append(weekdayName(topDay)) }
    }, 18.sp, weight = FontWeight.SemiBold, color = W.Soft, modifier = Modifier.padding(top = 30.dp))
    val max = days.max().coerceAtLeast(1)
    Row(Modifier.padding(top = 14.dp).fillMaxWidth().height(110.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
        days.forEachIndexed { i, v ->
            Box(
                Modifier.weight(1f).fillMaxHeight((v.toFloat() / max).coerceAtLeast(0.02f)).grow(c, 1600 + i * 60)
                    .then(if (i == topDay) Modifier.shimmer(4f, strength = 0.3f) else Modifier)
                    .clip(RoundedCornerShape(6.dp)).background(if (i == topDay) accent else W.Paper.copy(alpha = 0.22f))
            )
        }
    }
    Row(Modifier.padding(top = 6.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DayOfWeek.entries.forEach {
            Txt(it.getDisplayName(DateStyle.NARROW, Locale.getDefault()), 12.sp, color = W.Muted,
                align = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f))
        }
    }
    Fill()
}

/* ---- 11 Sources ---- */

@Composable
private fun ColumnScope.Sources(r: WrappedReport, c: Clock, accent: Color) {
    val list = sources(r)
    val total = list.sumOf { it.second }.coerceAtLeast(1)
    val (topKey, topMin) = list.first()
    Kicker("Where you press play", c, top = 56)
    Txt(sourceHeadline(topKey), 40.sp, style = W.Wide, line = 0.98f, modifier = Modifier.padding(top = 10.dp).rise(c, 150).float(3f, 7f))
    Txt(sourceSentence(topKey, (topMin * 100f / total).roundToInt()), 17.sp, color = W.Soft, line = 1.45f, modifier = Modifier.padding(top = 12.dp).rise(c, 300))
    Column(Modifier.padding(top = 34.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        list.take(5).forEachIndexed { i, (key, m) ->
            Column(Modifier.rise(c, 450 + i * 80)) {
                Row(Modifier.fillMaxWidth()) {
                    Txt(sourceName(key), 15.sp, weight = FontWeight.SemiBold)
                    Fill2()
                    Txt("${count(m)} min", 15.sp, color = W.Muted)
                }
                Box(
                    Modifier.padding(top = 7.dp).fillMaxWidth(m.toFloat() / topMin).height(6.dp)
                        .shimmer(4.5f, phase = i * 0.12f, strength = 0.45f).clip(RoundedCornerShape(3.dp))
                        .background(if (i == 0) accent else W.Paper.copy(alpha = 0.5f - i * 0.07f))
                )
            }
        }
    }
    Fill()
    if (r.estimatedBefore != null) Footnote("Counted from ${shortDate(r.estimatedBefore)}, when we started recording where plays begin.")
}

/* ---- 13 How we counted ---- */

@Composable
private fun ColumnScope.HowCounted(r: WrappedReport, c: Clock, actions: CardActions) {
    Txt("How we\ncounted", 36.sp, style = W.Wide, line = 0.98f, modifier = Modifier.padding(top = 8.dp).rise(c).float(3f, 7f))
    val since = shortDate(r.estimatedBefore)
    val rules = buildList {
        add("Your listening only" to "Built from this account's listening. No comparisons with other people.")
        if (since != null) {
            add("Measured from $since" to "Before that, plays are estimated from the songs you started: each counts as its length, or until the next song began. Those minutes can read about a tenth high.")
            add("Skips, sources and albums" to "Counted from $since, when detailed reports began.")
        }
        add("December is still open" to "Your Wrapped keeps updating as you listen, until 31 Dec.")
    }
    Column(Modifier.padding(top = 20.dp)) {
        rules.forEachIndexed { i, (h, b) ->
            Column(
                Modifier.fillMaxWidth().rise(c, 100 + i * 80).drawWithCache {
                    onDrawBehind { drawLine(W.Rule, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }
                }.padding(vertical = 13.dp)
            ) {
                Txt(h, 15.sp, weight = FontWeight.Bold)
                Txt(b, 14.sp, color = W.Muted, line = 1.45f, modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
    Fill()
    Btn("Watch again", primary = false, onClick = actions.restart)
}

/* ---- Empty year ---- */

@Composable
private fun ColumnScope.Empty(r: WrappedReport, c: Clock, actions: CardActions) {
    Fill()
    Txt("Your ${r.year}\nstarts with\none song", 46.sp, style = W.Wide, line = 0.95f, modifier = Modifier.rise(c).float(4f, 7f))
    Txt("Nothing has reached your Wrapped yet. Listening shows up the day after you play.", 17.sp, color = W.Soft, line = 1.5f,
        modifier = Modifier.padding(top = 18.dp).rise(c, 200))
    Row(
        Modifier.padding(top = 26.dp).fillMaxWidth().rise(c, 350).clip(RoundedCornerShape(16.dp)).background(W.Paper.copy(alpha = 0.08f))
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Txt("Listening reports off? Turn them on in Settings, Power Tools, to build your Wrapped.", 14.sp, line = 1.45f)
    }
    Fill()
    Btn("Play something", primary = true, onClick = actions.close)
}
