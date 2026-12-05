package com.example.juke.wrapped

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/*
 * Plain logic for the Wrapped story: the response model, the date window, which cards to show and their copy.
 * Nothing here touches Android, so it is unit tested on the JVM (WrappedLogicTest).
 */

/** `GET /account/wrapped?year=` (spotdown-kv-worker/src/wrapped.ts). Every field has a default so older snapshots still parse. */
@Serializable
data class WrappedReport(
    val year: Int,
    val plays: Int = 0,
    val skips: Int = 0,
    @SerialName("skip_rate") val skipRate: Double = 0.0,
    val minutes: Int = 0,
    @SerialName("active_days") val activeDays: Int = 0,
    @SerialName("longest_streak") val longestStreak: Int = 0,
    @SerialName("first_day") val firstDay: String? = null,
    @SerialName("last_day") val lastDay: String? = null,
    @SerialName("distinct_songs") val distinctSongs: Int = 0,
    @SerialName("active_dates") val activeDates: List<String> = emptyList(),
    @SerialName("top_songs") val topSongs: List<TopSong> = emptyList(),
    @SerialName("top_artists") val topArtists: List<Ranked> = emptyList(),
    @SerialName("top_albums") val topAlbums: List<Ranked> = emptyList(),
    @SerialName("top_genres") val topGenres: List<Genre> = emptyList(),
    @SerialName("by_hour_minutes") val byHour: List<Int> = emptyList(),
    @SerialName("by_weekday_minutes") val byWeekday: List<Int> = emptyList(),
    @SerialName("by_source_minutes") val bySource: Map<String, Int> = emptyMap(),
    /** First measured local date; everything before it is estimated. Null when the whole year is measured. */
    @SerialName("estimated_before") val estimatedBefore: String? = null,
    /** The Worker served its stored copy without recounting; WrappedApi then asks for a fresh one in the background. */
    val stale: Boolean = false,
)

@Serializable
data class TopSong(
    val title: String = "",
    val artist: String = "",
    val minutes: Int = 0,
    val plays: Int = 0,
    val image: String? = null,
    @SerialName("spotify_id") val spotifyId: String? = null,
    /** [day of the year from 0, plays that day] for each day it was played; empty from an older Worker. */
    val days: List<List<Int>> = emptyList(),
) {
    fun ref() = SongRef(title, artist, spotifyId?.ifBlank { null })
}

@Serializable
data class Ranked(val id: String? = null, val name: String? = null, val minutes: Int = 0, val image: String? = null, val song: SongRef? = null)

@Serializable
data class Genre(val genre: String = "", val minutes: Int = 0, val song: SongRef? = null)

/** A song to play behind a card: the top song, or the most played song of an artist, album or genre. */
@Serializable
data class SongRef(val title: String = "", val artist: String = "", @SerialName("spotify_id") val spotifyId: String? = null)

/** Wrapped is shown from 5 December to 31 December, local time, and never outside it. */
object WrappedWindow {
    const val FIRST_DAY = 5
    fun isOpen(today: LocalDate): Boolean = today.monthValue == 12 && today.dayOfMonth >= FIRST_DAY
}

enum class Card { Open, Minutes, Songs, Persona, Rank3, Rank2, Rank1, TopSongs, TopArtists, TopAlbums, Sound, Days, When, Sources, Share, HowCounted, Empty }

/** The story for a report: cards without enough data are left out rather than shown half empty. */
fun cardsFor(r: WrappedReport): List<Card> {
    if (r.minutes <= 0 && r.plays <= 0) return listOf(Card.Empty)
    return buildList {
        add(Card.Open)
        add(Card.Minutes)
        add(Card.Songs)
        if (r.plays >= 20) add(Card.Persona)
        // The countdown: #3, #2, #1 each get a card when there are that many songs, then the top 5 together.
        val named = r.topSongs.count { it.title.isNotBlank() }
        if (named >= 3) add(Card.Rank3)
        if (named >= 2) add(Card.Rank2)
        if (named >= 1) add(Card.Rank1)
        if (named >= 2) add(Card.TopSongs)
        if (r.topArtists.any { it.name != null }) add(Card.TopArtists)
        if (r.topAlbums.any { it.name != null }) add(Card.TopAlbums)
        add(Card.Sound)
        add(Card.Days)
        if (r.byHour.sum() > 0) add(Card.When)
        if (sources(r).isNotEmpty()) add(Card.Sources)
        add(Card.Share)
        add(Card.HowCounted)
    }
}

private val whole = NumberFormat.getIntegerInstance(Locale.getDefault())
fun count(n: Int): String = whole.format(n)

fun shortDate(iso: String?): String? = iso?.let {
    runCatching { LocalDate.parse(it).format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())) }.getOrNull()
}

/** "11 pm", "12 am". */
fun hourLabel(h: Int): String = when (val x = ((h % 24) + 24) % 24) {
    0 -> "12 am"; 12 -> "12 pm"
    in 1..11 -> "$x am"
    else -> "${x - 12} pm"
}

fun peakIndex(values: List<Int>): Int = values.indices.maxByOrNull { values[it] } ?: 0

fun weekdayName(index: Int): String =
    java.time.DayOfWeek.of(index.coerceIn(0, 6) + 1).getDisplayName(TextStyle.FULL, Locale.getDefault())

/** Skips exist only from the first measured day: true when the skip numbers cover less than the year. */
fun skipsPartial(r: WrappedReport) = r.estimatedBefore != null

/** Plays in the measured period, which the skip rate is over (recovered from skips and the rounded rate). */
fun measuredPlays(r: WrappedReport): Int? = if (r.skipRate > 0) kotlin.math.round(r.skips / r.skipRate).toInt() else null

data class Persona(val first: String, val second: String, val traits: List<Pair<String, String>>)

/** Two words from the account's own listening: time of day, then repeats versus new songs. */
fun personaFor(r: WrappedReport): Persona {
    val peak = peakIndex(r.byHour)
    val first = when (peak) { in 5..11 -> "Morning"; in 12..16 -> "Afternoon"; in 17..21 -> "Evening"; else -> "Night" }
    val repeats = if (r.distinctSongs > 0) r.plays.toDouble() / r.distinctSongs else 0.0
    val second = when { repeats >= 6 -> "Loyalist"; repeats >= 3 -> "Regular"; else -> "Explorer" }
    val traits = buildList {
        add("When" to "Mostly around ${hourLabel(peak)}")
        add("What" to if (repeats >= 3) "Old favourites over new finds" else "New finds over old favourites")
        if (r.skips > 0) add("How" to skipTrait(r.skipRate))
    }
    return Persona(first, second, traits)
}

private fun skipTrait(rate: Double) = when { rate < 0.15 -> "Rarely skips"; rate < 0.35 -> "Skips now and then"; else -> "Skips to find the one" }

fun skipLine(r: WrappedReport): String = when {
    r.skips == 0 -> "Every song got its chance."
    r.skipRate < 0.15 -> "You know what you want."
    r.skipRate < 0.35 -> "Picky, in a good way."
    else -> "Always hunting for the next one."
}

private val sourceNames = linkedMapOf(
    "search" to "Search", "library" to "Library", "playlist" to "Playlists", "album" to "Albums",
    "artist" to "Artist pages", "home" to "Home", "radio" to "Radio", "jam" to "Jams", "direct" to "Direct plays",
)

fun sourceName(key: String): String = sourceNames[key] ?: key.replaceFirstChar { it.uppercase() }

/** Sources with minutes, most first; blank keys (no source recorded) are dropped. */
fun sources(r: WrappedReport): List<Pair<String, Int>> =
    r.bySource.filter { it.key.isNotBlank() && it.value > 0 }.toList().sortedByDescending { it.second }

fun sourceHeadline(key: String): String = when (key) {
    "search" -> "You came\nlooking."
    "radio" -> "You let the\nmusic lead."
    "library" -> "You stuck\nwith yours."
    "playlist" -> "You came\nwith a plan."
    "album" -> "Front to\nback."
    "artist" -> "Deep\ndives."
    "home" -> "You took the\nhint."
    "jam" -> "Better\ntogether."
    else -> "Straight to\nthe song."
}

fun sourceSentence(key: String, percent: Int): String = when (key) {
    "search" -> "$percent% of your minutes started with a search."
    "direct" -> "$percent% of your minutes started from a single song."
    else -> "$percent% of your minutes started from ${sourceName(key).lowercase()}."
}

fun genreName(g: String) = g.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(Locale.getDefault()) } }

/** The digits of [n], for the rolling counter. */
fun digits(n: Int): List<Int> = n.coerceAtLeast(0).toString().map { it - '0' }

/** Each day of [year] up to [today]: listened, not listened, or still to come. */
enum class DayMark { Listened, Quiet, Future }

fun calendar(year: Int, activeDates: List<String>, today: LocalDate): List<List<DayMark>> {
    val on = activeDates.toHashSet()
    return (1..12).map { m ->
        val first = LocalDate.of(year, m, 1)
        (1..first.lengthOfMonth()).map { d ->
            val day = first.withDayOfMonth(d)
            when { day.isAfter(today) -> DayMark.Future; day.toString() in on -> DayMark.Listened; else -> DayMark.Quiet }
        }
    }
}

/** The dates of the longest run of consecutive days (the earliest run on a tie); empty when there are none. */
fun streakDates(activeDates: List<String>): Set<String> {
    val days = activeDates.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.sorted()
    var best = emptyList<LocalDate>(); var run = mutableListOf<LocalDate>()
    for (d in days) {
        if (run.isNotEmpty() && run.last().plusDays(1) != d) run = mutableListOf()
        run.add(d)
        if (run.size > best.size) best = run.toList()
    }
    return best.map { it.toString() }.toSet()
}

/* ---- Background music ---- */

/** Songs that could play behind [card], best first; empty for cards that carry the current song on. */
private fun candidatesFor(card: Card, r: WrappedReport): List<SongRef> {
    fun song(i: Int) = r.topSongs.getOrNull(i)?.takeIf { it.title.isNotBlank() }?.ref()
    return when (card) {
        // The opener warms up with a lower song, so the countdown's songs are first heard on their own cards; with
        // fewer than four songs, any artist's, album's or genre's song that isn't one of them.
        Card.Open -> {
            val countdown = (0..2).mapNotNull(::song).toSet()
            listOfNotNull(song(4), song(3)) + (r.topArtists.mapNotNull { it.song } + r.topAlbums.mapNotNull { it.song } +
                r.topGenres.mapNotNull { it.song }).filter { it !in countdown }
        }
        Card.Rank3 -> listOfNotNull(song(2))
        Card.Rank2 -> listOfNotNull(song(1))
        Card.Rank1 -> listOfNotNull(song(0))
        Card.TopArtists -> listOfNotNull(r.topArtists.firstOrNull { it.name != null }?.song)
        Card.TopAlbums -> listOfNotNull(r.topAlbums.firstOrNull { it.name != null }?.song)
        // Any genre's song will do here, so the card can bring a new one rather than repeat the artist's.
        Card.Sound -> r.topGenres.mapNotNull { it.song } + r.topArtists.mapNotNull { it.song }
        else -> emptyList()
    }
}

/**
 * The song heard on each card of [cardsFor], in order. Every song plays once: a card brings its first song not yet
 * heard, and a card with none (or only a repeat) keeps the one playing, so a song runs on until the next new one.
 */
fun soundPlan(r: WrappedReport): List<SongRef?> {
    val heard = mutableSetOf<SongRef>()
    var playing: SongRef? = null
    return cardsFor(r).map { card ->
        candidatesFor(card, r).firstOrNull { it !in heard }?.let { heard += it; playing = it }
        playing
    }
}

/** Every song the story will play, in order: what to look up as soon as it opens. */
fun soundtrack(r: WrappedReport): List<SongRef> = soundPlan(r).filterNotNull().distinct()

private val BRACKETS = Regex("\\([^)]*\\)|\\[[^]]*]")
private val FEATURING = Regex("\\b(feat|ft|featuring)\\b.*")
private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")
private val ARTIST_SPLIT = Regex("\\s*(,|&|;|/|\\bx\\b|\\band\\b|\\bfeat\\b\\.?|\\bft\\b\\.?)\\s*", RegexOption.IGNORE_CASE)

private fun words(text: String) =
    text.lowercase().replace(BRACKETS, " ").substringBefore(" - ").replace(FEATURING, " ").replace(NOT_WORD, " ").trim()

private fun artists(text: String) = text.split(ARTIST_SPLIT).map(::words).filter { it.isNotEmpty() }.toSet()

private val VERSION = Regex("\\b(acoustic|unplugged|remix|mix|lofi|lo fi|slowed|reverb|sped|live|instrumental|karaoke|cover|remake|version|edit|mashup|reprise)\\b")

/** Version words in [title] (its brackets and " - " tail included), as lowercase words. */
private fun versions(title: String) = VERSION.findAll(title.lowercase().replace(NOT_WORD, " ")).map { it.value }.toSet()

/**
 * True when [title] by [artist] (a download, or a Spotify search result) is [song]: same title words, one shared
 * artist, and no version the song doesn't name (a search for "Jhol" ranks "Jhol (Acoustic)" first).
 */
fun sameSong(title: String, artist: String, song: SongRef): Boolean {
    val a = words(title); val b = words(song.title)
    if (a.isEmpty() || b.isEmpty()) return false
    if (!versions(song.title).containsAll(versions(title))) return false
    val titleOk = a == b || (minOf(a.length, b.length) >= 4 && (a.startsWith("$b ") || b.startsWith("$a ")))
    return titleOk && artists(artist).any { it in artists(song.artist) }
}

/** Where a full local song is cut for its 30 s turn: a third of the way in (past the intro), never past the end. */
fun clipStartMs(durationSec: Int): Long {
    val total = durationSec * 1000L
    return if (total <= 40_000) 0 else minOf(total / 3, total - 30_000)
}

/* ---- Milestones ---- */

/** A named mark on the way up a count: passed as the number rolls, shown as a badge. */
data class Milestone(val at: Int, val name: String)

/** Different songs played; the last one is the top. */
val SongMilestones = listOf(
    Milestone(100, "Opening Act"), Milestone(250, "Track Hopper"), Milestone(500, "Crate Digger"),
    Milestone(1_000, "Deep Cuts"), Milestone(2_000, "Rabbit Hole"), Milestone(3_000, "Sound Explorer"),
    Milestone(5_000, "Walking Jukebox"), Milestone(7_500, "Archivist"), Milestone(10_000, "Living Library"),
)

/** Minutes listened; the last one is the top. */
val MinuteMilestones = listOf(
    Milestone(100, "Pressed Play"), Milestone(500, "Tuned In"), Milestone(1_000, "Daily Dose"),
    Milestone(2_000, "Regular Rotation"), Milestone(5_000, "Heavy Rotation"), Milestone(10_000, "On Repeat"),
    Milestone(20_000, "Headphones On"), Milestone(50_000, "Soundtracked"), Milestone(100_000, "Never Off"),
)

/** The highest milestone [value] has reached, or null below the first. */
fun reached(list: List<Milestone>, value: Int): Milestone? = list.lastOrNull { value >= it.at }

/** The next milestone above [value], or null at the top. */
fun nextMilestone(list: List<Milestone>, value: Int): Milestone? = list.firstOrNull { value < it.at }

/** How many milestones [value] has passed: 0 below the first. Picks the count's colour. */
fun levelOf(list: List<Milestone>, value: Int): Int = list.count { value >= it.at }

/* ---- Staged count: runs from milestone to milestone, coasting into each ---- */

/** One run from mark to mark. Spotify's counter (recorded): about 0.7 s a run, 0.3 s resting on the round number. */
const val COUNT_RUN_MS = 600
/** The rest on each mark; the slow end of the run before it adds to it, so the count reads as slowing, not stopping. */
const val COUNT_HOLD_MS = 200
/** How far into a run's (eased) progress the tag changes: while the count is slowing into the mark. */
const val TAG_AT = 0.9f

/** Where a count up to [target] stops: each milestone below it, then the target itself. */
fun countStops(target: Int, marks: List<Int>): List<Int> = marks.filter { it in 1 until target } + target.coerceAtLeast(0)

/** How long the whole staged count takes: one run per stop, and a hold after every stop but the last. */
fun stagedDuration(target: Int, marks: List<Int>, runMs: Int = COUNT_RUN_MS, holdMs: Int = COUNT_HOLD_MS): Int {
    val n = countStops(target, marks).size
    return n * runMs + (n - 1).coerceAtLeast(0) * holdMs
}

/**
 * Quick to start, long to settle: up to speed in the first fifth of the run, then a long coast into the mark (the
 * last fifth covers under 3% of the way), like a counter slowing to rest rather than braking.
 */
fun cushion(x: Float): Float {
    val a = Math.pow(x.coerceIn(0f, 1f).toDouble(), 1.6)
    return (1 - Math.pow(1 - a, 3.0)).toFloat()
}

/** The run a staged count is in: from one stop to the next, [progress] eased 0..1 (1 while holding on [to]). */
data class Stage(val from: Int, val to: Int, val progress: Float)

/** The stage [ms] after the count starts: an eased run to each stop, then [holdMs] still on it, then on to the next. */
fun stageAt(target: Int, marks: List<Int>, ms: Float, runMs: Int = COUNT_RUN_MS, holdMs: Int = COUNT_HOLD_MS): Stage {
    val stops = countStops(target, marks)
    var from = 0
    for ((i, stop) in stops.withIndex()) {
        val into = ms - i * (runMs + holdMs)
        if (into < runMs) return Stage(from, stop, cushion(into / runMs))
        if (into < runMs + holdMs || i == stops.lastIndex) return Stage(from, stop, 1f)
        from = stop
    }
    return Stage(0, target, 1f)
}

/** The tag shown during [s]: the mark the count is coasting into, once it is nearly there; else the one it left. */
fun tagAt(list: List<Milestone>, s: Stage): Milestone? = reached(list, if (s.progress >= TAG_AT) s.to else s.from)

/** The count's value at [ms]: lands exactly on each milestone and on [target]. */
fun stagedCount(target: Int, marks: List<Int>, ms: Float, runMs: Int = COUNT_RUN_MS, holdMs: Int = COUNT_HOLD_MS): Float =
    stageAt(target, marks, ms, runMs, holdMs).let { it.from + (it.to - it.from) * it.progress }

/**
 * Where the counter wheel at [place] (0 = ones) stands during [s]: it rolls from its digit in the run's start number
 * to its digit in the end number, in step with the run, and rests squarely on whole digits at every stop. A wheel
 * that would pass more than 20 digits in one run turns once round and lands instead, so it reads as a spin, not a
 * flicker. The digit shown is floor(position) mod 10; the fraction is how far it has rolled to the next.
 */
fun wheelPosition(s: Stage, place: Int): Float {
    var unit = 1L
    repeat(place) { unit *= 10 }
    val a = s.from / unit
    val b = s.to / unit
    val travel = if (b - a <= 20) b - a else 10 + (b - a) % 10
    return (a % 10) + travel * s.progress
}

/* ---- Count impact: the rattle while it runs, the jolt and the heat flare at each mark ---- */

/** How long the jolt at each mark lasts. */
const val JOLT_MS = 380
/** How long the flare of heat at each mark takes to fade. */
const val FLARE_MS = 450

/** When (ms into the count) it lands on each of its stops. */
fun landings(target: Int, marks: List<Int>, runMs: Int = COUNT_RUN_MS, holdMs: Int = COUNT_HOLD_MS): List<Int> =
    countStops(target, marks).indices.map { it * (runMs + holdMs) + runMs }

private const val EPS = 0.002f
private fun slope(x: Float) = (cushion(x + EPS) - cushion(x - EPS)) / (2 * EPS)
private val PEAK = (1..999).maxOf { slope(it / 1000f) }

/** How fast the count is going at [ms], 0..1 of its top speed in a run: 0 while it rests on a mark or has landed. */
fun runSpeed(target: Int, marks: List<Int>, ms: Float, runMs: Int = COUNT_RUN_MS, holdMs: Int = COUNT_HOLD_MS): Float {
    if (ms <= 0f) return 0f
    val i = (ms / (runMs + holdMs)).toInt()
    val into = ms - i * (runMs + holdMs)
    if (i >= countStops(target, marks).size || into >= runMs) return 0f
    return (slope(into / runMs) / PEAK).coerceIn(0f, 1f)
}

/** The jolt [t] ms after a mark lands: a sharp knock that dies away in [JOLT_MS], -1..1 (0 at the moment of impact). */
fun jolt(t: Float): Float =
    if (t < 0f || t > JOLT_MS) 0f else (kotlin.math.exp(-t / 85.0) * kotlin.math.sin(2 * Math.PI * t / 64.0)).toFloat()

/** A steady -1..1 value for frame [step] of a rattle: jerky on purpose, a new offset every step, never smooth. */
fun rattle(step: Int): Float {
    var h = step * 0x2C1B3C6D + 0x297A2D39
    h = h xor (h ushr 15); h *= 0x5BD1E995; h = h xor (h ushr 13)
    return ((h and 0xFFFF) / 32767.5f) - 1f
}

/* ---- Countdown: rank cards ---- */

/** The rank a countdown card shows (3, 2 or 1), or null for other cards. */
fun rankOf(card: Card): Int? = when (card) { Card.Rank3 -> 3; Card.Rank2 -> 2; Card.Rank1 -> 1; else -> null }

/** One timed line of synced lyrics, [ms] into the song. */
data class LyricLine(val ms: Long, val text: String)

private val LRC_STAMP = Regex("""\[(\d{1,3}):(\d{1,2}(?:\.\d{1,3})?)]""")
private val LRC_WORD = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")

/** The timed lines of an LRC text (a line with several stamps repeats), word stamps removed, sorted by time. */
fun parseLrc(lrc: String): List<LyricLine> = lrc.lineSequence().flatMap { raw ->
    val stamps = LRC_STAMP.findAll(raw).toList()
    if (stamps.isEmpty()) return@flatMap emptySequence()
    val text = raw.substring(stamps.last().range.last + 1).replace(LRC_WORD, "").trim()
    if (text.isEmpty()) return@flatMap emptySequence()
    stamps.asSequence().map { m -> LyricLine(Math.round((m.groupValues[1].toLong() * 60 + m.groupValues[2].toDouble()) * 1000), text) }
}.sortedBy { it.ms }.toList()

private fun lineKey(text: String) = text.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

/**
 * The hook: the line sung most often (at least twice, at least 8 letters, not in the first 8 s), at its first
 * time; failing that, the substantial line nearest a third of the way in. Null without lines.
 */
fun hookIndex(lines: List<LyricLine>, durationMs: Long?): Int? {
    if (lines.isEmpty()) return null
    val ok = lines.indices.filter { lines[it].ms >= 8_000 && lineKey(lines[it].text).length >= 8 }
    val repeated = ok.groupBy { lineKey(lines[it].text) }.filterValues { it.size >= 2 }
    repeated.maxWithOrNull(compareBy<Map.Entry<String, List<Int>>> { it.value.size }.thenByDescending { it.value.first() })
        ?.let { return it.value.first() }
    val third = (durationMs ?: (lines.last().ms * 1.1).toLong()) / 3
    return (ok.ifEmpty { lines.indices.toList() }).minByOrNull { kotlin.math.abs(lines[it].ms - third) }
}

/** How long the muffled song plays before its hook opens up. */
const val HOOK_LEAD_MS = 3_000L

/** Where a countdown clip starts in the song, and when (in clip time) the muffle lifts: [HOOK_LEAD_MS] before the hook. */
fun hookClip(hookMs: Long): Pair<Long, Long> {
    val start = (hookMs - HOOK_LEAD_MS).coerceAtLeast(0)
    return start to hookMs - start
}

/** What a top song's [TopSong.days] say: when it started, how steadily and how hard it was played. */
data class SongFacts(val firstDay: Int, val daysPlayed: Int, val dayStreak: Int, val weekStreak: Int, val bestDay: Int, val bestDayPlays: Int)

fun songFacts(days: List<List<Int>>): SongFacts? {
    val d = days.filter { it.size >= 2 && it[1] > 0 }.sortedBy { it[0] }
    if (d.isEmpty()) return null
    fun longestRun(xs: List<Int>): Int {
        var best = 1; var run = 1
        for (k in 1 until xs.size) { run = if (xs[k] == xs[k - 1] + 1) run + 1 else 1; best = maxOf(best, run) }
        return best
    }
    val best = d.maxWith(compareBy<List<Int>> { it[1] }.thenByDescending { it[0] })
    return SongFacts(
        firstDay = d.first()[0], daysPlayed = d.size,
        dayStreak = longestRun(d.map { it[0] }), weekStreak = longestRun(d.map { it[0] / 7 }.distinct()),
        bestDay = best[0], bestDayPlays = best[1],
    )
}

/** The date [dayOfYear] (from 0) of [year], like "3 Aug". */
fun dayLabel(year: Int, dayOfYear: Int): String = java.time.LocalDate.ofYearDay(year, dayOfYear + 1)
    .format(java.time.format.DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))

/** The one line under a countdown song: the strongest thing its days show, else its plays. */
fun factLine(song: TopSong, year: Int): String {
    val f = songFacts(song.days)
    val plays = if (song.plays == 1) "1 play" else "${count(song.plays)} plays"
    return when {
        f == null -> "$plays this year."
        f.weekStreak >= 4 -> "${f.weekStreak} weeks in a row. $plays in all."
        f.bestDayPlays >= 5 -> "${f.bestDayPlays} times on ${dayLabel(year, f.bestDay)} alone."
        f.dayStreak >= 3 -> "${f.dayStreak} days straight at its peak. $plays in all."
        else -> "First played ${dayLabel(year, f.firstDay)}. $plays since."
    }
}

