package com.example.juke.config

import java.time.LocalDate

/** Every flag the app declares. Defaults equal what the code did before flags existed. See the server-driven UI design doc, section 2.8. */
object Cfg {
    val feedPageSize = IntFlag("feed.page_size", 3, 1..6, LocalDate.of(2027, 12, 31))
    val feedMaxAttempts = IntFlag("feed.max_attempts", 6, 1..12, LocalDate.of(2027, 12, 31))
    val feedQuickPicks = IntFlag("feed.quick_picks", 20, 4..40, LocalDate.of(2027, 12, 31))
    val feedRowMax = IntFlag("feed.row_max", 16, 4..40, LocalDate.of(2027, 12, 31))
    val feedMinSongs = IntFlag("feed.min_songs", 4, 1..10, LocalDate.of(2027, 12, 31))
    val feedHeroEvery = IntFlag("feed.hero_every", 4, 0..12, LocalDate.of(2027, 12, 31))
    val localForgottenAfterDays = IntFlag("local.forgotten_after_days", 30, 7..365, LocalDate.of(2027, 12, 31))
    val localSpeedDialMax = IntFlag("local.speed_dial_max", 9, 3..12, LocalDate.of(2027, 12, 31))
    val localForgottenMax = IntFlag("local.forgotten_max", 12, 3..30, LocalDate.of(2027, 12, 31))
    val localRotationMax = IntFlag("local.rotation_max", 12, 3..30, LocalDate.of(2027, 12, 31))
    val homeMinSpeedDial = IntFlag("home.min_speed_dial", 4, 1..12, LocalDate.of(2027, 3, 31))
    val homeMinForgotten = IntFlag("home.min_forgotten", 3, 1..12, LocalDate.of(2027, 3, 31))
    val homeTrendingMax = IntFlag("home.trending_max", 10, 1..50, LocalDate.of(2027, 3, 31))
    val homeReleasesDays = IntFlag("home.releases_days", 120, 14..365, LocalDate.of(2027, 12, 31))
    val homeReleasesArtists = IntFlag("home.releases_artists", 6, 1..12, LocalDate.of(2027, 12, 31))
    val homeReleasesMax = IntFlag("home.releases_max", 12, 1..30, LocalDate.of(2027, 12, 31))
    val homeCacheFreshMin = IntFlag("home.cache_fresh_min", 30, 0..240, LocalDate.of(2027, 12, 31))
    val recsSeedCount = IntFlag("recs.seed_count", 8, 1..20, LocalDate.of(2027, 12, 31))
    /** Which Home layout to render (Stage 2); the variant key of PostHog flag home-layout. */
    val homeLayout = StringFlag("home.layout", "default", Regex("^[a-z0-9_-]{1,40}$"), LocalDate.of(2027, 12, 31), Remote.Variant("home-layout"), experiment = true)

    val all: List<Flag<*>> = listOf(
        feedPageSize,
        feedMaxAttempts,
        feedQuickPicks,
        feedRowMax,
        feedMinSongs,
        feedHeroEvery,
        localForgottenAfterDays,
        localSpeedDialMax,
        localForgottenMax,
        localRotationMax,
        homeMinSpeedDial,
        homeMinForgotten,
        homeTrendingMax,
        homeReleasesDays,
        homeReleasesArtists,
        homeReleasesMax,
        homeCacheFreshMin,
        recsSeedCount,
        homeLayout,
    )
}
