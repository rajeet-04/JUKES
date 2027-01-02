package com.example.juke.activity

import com.example.juke.database.PlayEventEntity
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** `GET /account/activity` (spotdown-kv-worker/src/activity.ts). */
@Serializable
data class ActivityReport(
    val ms: Long = 0,
    val plays: Int = 0,
    /** Different songs in the whole range; [topSongs] holds at most 50 of them. */
    val songs: Int = 0,
    val days: List<ActivityDay> = emptyList(),
    val hours: List<Long> = emptyList(),
    @SerialName("top_songs") val topSongs: List<ActivitySong> = emptyList(),
    @SerialName("top_artists") val topArtists: List<ActivityArtist> = emptyList(),
    @SerialName("top_albums") val topAlbums: List<ActivityAlbum> = emptyList(),
    val prev: ActivityTotal? = null,
    /** The first local day with any listening. */
    @SerialName("first_day") val firstDay: String? = null,
    /** Days before this one are estimated from when songs started. */
    @SerialName("estimated_before") val estimatedBefore: String? = null,
    @SerialName("synced_at") val syncedAt: Long = 0,
    /** Older history is still being copied. */
    val importing: Boolean = false,
    val stale: Boolean = false,
)

@Serializable data class ActivityDay(val day: String = "", val ms: Long = 0, val plays: Int = 0)
@Serializable data class ActivityTotal(val ms: Long = 0, val plays: Int = 0)
@Serializable data class ActivityArtist(val name: String = "", val ms: Long = 0, val plays: Int = 0)
@Serializable data class ActivityAlbum(val id: String = "", val name: String = "", val image: String? = null, val ms: Long = 0, val plays: Int = 0)

@Serializable
data class ActivitySong(
    val title: String = "", val artist: String = "", val image: String? = null,
    /** Plays have carried it since 23 November 2026; older ones have only the title and artists. */
    @SerialName("spotify_id") val spotifyId: String? = null,
    val ms: Long = 0, val plays: Int = 0,
)

enum class ActivityPeriod(val label: String) { WEEK("Week"), MONTH("Month"), YEAR("Year"), ALL("All") }

/** A run of local days, both ends included, and the run before it to compare with. */
data class ActivitySpan(val from: LocalDate, val to: LocalDate, val prevFrom: LocalDate? = null, val prevTo: LocalDate? = null)

/** One bar of the chart: a day, or a month when [month] is set. */
data class ActivityBar(val start: LocalDate, val ms: Long, val month: Boolean, val estimated: Boolean)

object ActivityLogic {
    /** Before the app existed: where "All" starts. Its chart starts at the first day with listening. */
    private val EPOCH = LocalDate.of(2020, 1, 1)

    /**
     * The week (from Monday), month or year [back] steps before the one holding [today]. While the current one is
     * running it is compared with the same number of days of the one before.
     */
    fun span(period: ActivityPeriod, back: Int, today: LocalDate): ActivitySpan {
        if (period == ActivityPeriod.ALL) return ActivitySpan(EPOCH, today)
        fun start(n: Long) = when (period) {
            ActivityPeriod.WEEK -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(n)
            ActivityPeriod.MONTH -> today.withDayOfMonth(1).minusMonths(n)
            else -> today.withDayOfYear(1).minusYears(n)
        }
        val from = start(back.toLong())
        val to = start(back - 1L).minusDays(1)
        val prevFrom = start(back + 1L)
        val prevEnd = from.minusDays(1)
        val prevTo = if (today in from..to) minOf(prevFrom.plusDays(ChronoUnit.DAYS.between(from, today)), prevEnd) else prevEnd
        return ActivitySpan(from, to, prevFrom, prevTo)
    }

    /** How many steps back the month holding [day] is. */
    fun monthsBack(day: LocalDate, today: LocalDate): Int =
        ChronoUnit.MONTHS.between(day.withDayOfMonth(1), today.withDayOfMonth(1)).toInt()

    /**
     * [report] plus the listens this phone has not reported yet: today, and days waiting to be sent. A row is deleted
     * here once PostHog has it, so the two never hold the same listen.
     * ponytail: when more than 50 songs are in the range, a new song today that is outside the top 50 is not added to
     * the count, because the server does not send the rest of the list.
     */
    fun withLocal(report: ActivityReport, rows: List<PlayEventEntity>, span: ActivitySpan): ActivityReport {
        fun within(from: LocalDate?, to: LocalDate?) = if (from == null || to == null) emptyList() else
            rows.filter { r -> r.localDate >= from.toString() && r.localDate <= to.toString() }
        val mine = within(span.from, span.to)
        val before = within(span.prevFrom, span.prevTo)
        val prev = report.prev?.let { ActivityTotal(it.ms + before.sumOf { r -> r.listenedMs }, it.plays + before.size) }
        val first = (listOfNotNull(report.firstDay) + rows.map { it.localDate }).minOrNull()
        if (mine.isEmpty()) return report.copy(prev = prev, firstDay = first)

        val days = report.days.associateBy { it.day }.toMutableMap()
        for ((day, list) in mine.groupBy { it.localDate }) {
            val had = days[day] ?: ActivityDay(day)
            days[day] = had.copy(ms = had.ms + list.sumOf { it.listenedMs }, plays = had.plays + list.size)
        }

        val hours = LongArray(24) { report.hours.getOrElse(it) { 0L } }
        for (r in mine) {
            val zone = runCatching { ZoneId.of(r.timeZone) }.getOrDefault(ZoneId.systemDefault())
            hours[Instant.ofEpochMilli(r.startedAt).atZone(zone).hour] += r.listenedMs
        }

        fun songKey(title: String, artist: String) = "${title.trim().lowercase()}|${artist.trim().lowercase()}"
        val songs = report.topSongs.associateBy { songKey(it.title, it.artist) }.toMutableMap()
        for ((key, list) in mine.groupBy { songKey(it.title.orEmpty(), it.artist.orEmpty()) }) {
            val had = songs[key] ?: ActivitySong(list.first().title.orEmpty(), list.first().artist.orEmpty())
            songs[key] = had.copy(ms = had.ms + list.sumOf { it.listenedMs }, plays = had.plays + list.size)
        }

        val artists = report.topArtists.associateBy { it.name.trim().lowercase() }.toMutableMap()
        for (r in mine) for (name in artistsOf(r)) {
            val key = name.trim().lowercase()
            val had = artists[key] ?: ActivityArtist(name.trim())
            artists[key] = had.copy(ms = had.ms + r.listenedMs, plays = had.plays + 1)
        }

        // An album heard only today has no name yet: the server looks names up once the day is reported.
        val albums = report.topAlbums.map { a ->
            val list = mine.filter { it.albumSpotifyId == a.id }
            a.copy(ms = a.ms + list.sumOf { it.listenedMs }, plays = a.plays + list.size)
        }

        return report.copy(
            ms = report.ms + mine.sumOf { it.listenedMs },
            plays = report.plays + mine.size,
            songs = if (report.songs > report.topSongs.size) report.songs else songs.size,
            days = days.values.sortedBy { it.day },
            hours = hours.toList(),
            topSongs = songs.values.sortedByDescending { it.ms }.take(50),
            topArtists = artists.values.sortedByDescending { it.ms }.take(20),
            topAlbums = albums.sortedByDescending { it.ms },
            prev = prev,
            firstDay = first,
        )
    }

    /** Same rule as the server: one Spotify artist id means one artist, even with a comma in the name. */
    private fun artistsOf(r: PlayEventEntity): List<String> {
        val all = r.artist.orEmpty()
        return (if (r.artistSpotifyIds?.size == 1) listOf(all) else all.split(", ")).filter { it.isNotBlank() }
    }

    /** One bar per day for a week or month, per month for a year or everything. Days without listening are empty bars. */
    fun bars(period: ActivityPeriod, span: ActivitySpan, report: ActivityReport): List<ActivityBar> {
        val before = report.estimatedBefore
        fun estimated(day: String) = before != null && day < before
        if (period == ActivityPeriod.WEEK || period == ActivityPeriod.MONTH) {
            val by = report.days.associateBy { it.day }
            return generateSequence(span.from) { it.plusDays(1) }.takeWhile { it <= span.to }
                .map { ActivityBar(it, by[it.toString()]?.ms ?: 0, month = false, estimated = estimated(it.toString())) }.toList()
        }
        val by = report.days.groupBy { it.day.take(7) }
        val from = if (period == ActivityPeriod.ALL) report.firstDay?.let(::parseDay) ?: return emptyList() else span.from
        return generateSequence(from.withDayOfMonth(1)) { it.plusMonths(1) }.takeWhile { it <= span.to }
            .map { m ->
                val list = by[m.toString().take(7)].orEmpty()
                ActivityBar(m, list.sumOf { it.ms }, month = true, estimated = list.any { estimated(it.day) })
            }.toList()
    }

    fun parseDay(text: String): LocalDate? = runCatching { LocalDate.parse(text) }.getOrNull()

    fun duration(ms: Long): String {
        val min = Math.round(ms / 60_000.0)
        return when {
            ms <= 0 -> "0 min"
            min < 1 -> "Under 1 min"
            min < 60 -> "$min min"
            min % 60 == 0L -> "${min / 60} h"
            else -> "${min / 60} h ${min % 60} min"
        }
    }

    /** "2 h 5 min more than the week before", or null when listening began after the earlier range did, so it is not whole. */
    fun comparison(period: ActivityPeriod, report: ActivityReport, span: ActivitySpan, running: Boolean): String? {
        val began = report.firstDay?.let(::parseDay)
        if (began != null && span.prevFrom != null && began > span.prevFrom) return null
        val prev = report.prev?.takeIf { it.ms > 0 } ?: return null
        val name = period.label.lowercase()
        val than = if (running) "this point last $name" else "the $name before"
        val diff = report.ms - prev.ms
        if (Math.abs(diff) < 60_000) return "About the same as $than"
        return "${duration(Math.abs(diff))} ${if (diff > 0) "more" else "less"} than $than"
    }

    fun title(period: ActivityPeriod, span: ActivitySpan, back: Int, today: LocalDate): String {
        val locale = Locale.getDefault()
        fun text(d: LocalDate, pattern: String) = d.format(DateTimeFormatter.ofPattern(pattern, locale))
        return when (period) {
            ActivityPeriod.WEEK -> when (back) {
                0 -> "This week"
                1 -> "Last week"
                else -> {
                    val year = if (span.to.year != today.year) " " + span.to.year else ""
                    "${text(span.from, if (span.from.month == span.to.month) "d" else "d MMM")} – ${text(span.to, "d MMM")}$year"
                }
            }
            ActivityPeriod.MONTH -> text(span.from, "MMMM yyyy")
            ActivityPeriod.YEAR -> span.from.year.toString()
            ActivityPeriod.ALL -> "All listening"
        }
    }
}
