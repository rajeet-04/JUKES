# Unreleased

## Since 3.3.2-stable (2026-12-18)

The Android changes below are in beta. The server changes are already live.

### Changed

- **Personalised radio.** When your YouTube Music session expires, Juke offers to reconnect Google. Choose Later to keep listening with anonymous recommendations. You can reconnect from Audio Control at any time.
- **Play Next.** Queued songs can start streaming while Juke saves a copy in the background.
- **Now Playing.** Long song titles and artist names scroll on separate lines.

- **Spotify token kept between launches.** The token was held in memory only, so every cold start asked the server for it before the first search (about 2.6 s of a 4.7 s song start in the 12 Dec test). It is now saved in a small private file and loaded on the next launch, and the start-up thread fetches a fresh one when the saved one has under 5 minutes left. Not yet timed on a phone.

### Fixed

- **Disconnect and delete my data.** You can now disconnect even after a session expires. Juke clears its embedded Google sign-in and removes the radio session from the server. Your phone’s Google account, library and downloads stay intact. If Juke cannot confirm deletion, tap again to retry.
- **Saved lyrics.** Downloads and repeat plays preserve transliterations and timing adjustments. Juke checks saved lyrics before fetching them again.
- **Play Next downloads.** Each download uses a separate temporary file so queued songs keep the correct cached audio and lyrics.

- **Warm-up report for radio, Mix and queue songs.** The `warmup_prepare` event looked a song's warm-up up by title only, so songs warmed by video id (radio, Mix, the next songs in the queue) were reported as not warmed. It now matches by id first, then by title. This changes the analytics only, not playback.

### Desktop experiments (`desktop-libmpv-spike` only)

- **Playback.** The experimental player uses the system installation of libmpv for playback, seeking and audio effects. The desktop package does not bundle libmpv yet. The bass test measured a higher level, but libmpv reported errors when updating filters during playback. Live slider changes still need verification.
- **Rendering.** Desktop uses flat surfaces to reduce GPU work. The caption fade scales with the cover height so artwork stays visible on 1× displays.
- **Test isolation.** Desktop tests use a scratch data folder to protect the real library, settings and queue. The standalone libmpv probe lives in `tools/libmpv-probe/Probe.java`.

### Backend (server only)

- **Radio sessions.** The server can check whether Google still accepts a saved session. Temporary outages leave credentials intact. Disconnecting or replacing a session evicts the old account client from memory.
- **Resolver failover.** Two standby resolvers use separate VPN exits so a blocked exit can rotate while the other continues serving requests.

- **Resolver memory.** The warm resolver ran out of memory three times in 24 hours. Its Node heap is now 256 MB (was 192) and its container limit 448 MB (was 320). The cause of the growth is not found.
- **Resolver failure log.** A failed request now records the HTTP status Google's servers returned, to find out why about 8% of cold songs fall back to the slow path.

## Overview (earlier work, after v2.3.2-beta, 2026-04-27)

This document tracks changes, features, and bug fixes implemented after the **v2.3.2-beta** release (2026-04-27).

## 🚀 Features & Enhancements

### Startup Performance

- **Lazy Analytics Init:** PostHog initialization deferred to after first frame (`MainActivity` post-draw callback) instead of `Application.onCreate`, reducing cold-start blocking work.
- **HomeViewModel Eager Load:** `HomeViewModel` now starts `loadHomeData()` in its `init` block with `isLoading = true` to eliminate empty placeholder frames on launch.
- **TTFD Reporting:** `ReportDrawnWhen { uiState.isReady }` added to `HomeScreen` to emit accurate Time-to-First-Draw metrics when the start destination finishes loading.

### Macrobenchmark Module

- **`:benchmark` Module Added:** New `com.android.test` module targeting `:app` with `StartupBenchmark.coldStartup()` using `StartupTimingMetric` for cold-start measurement.
- **Profileable Support:** Added `<profileable android:shell="true" />` to the app manifest and `androidx.profileinstaller` dependency for on-device benchmark runs.

### Security Hardening

- **PostHog Credentials Removed from Source:** Hardcoded PostHog API key and host removed; credentials now sourced exclusively from `local.properties` and injected via `BuildConfig` at compile time.

### UI Polish

- **Swipe Row Background Fix:** `LibraryTrackItem` and `SearchResultItem` swipeable rows now use `MaterialTheme.colorScheme.background` as the foreground container color, preventing swipe-action text from bleeding through at rest.

## 🔧 Bug Fixes

- **Shuffle Crash / OOM Fixed:** `PlaybackService` previously embedded full artwork bytes into every `MediaItem` via `setArtworkData`. Repeatedly shuffling cloned artwork-heavy `MediaMetadata` and could OOM. Artwork is now stored as `artworkUri` for both local and remote images, and shuffle reorders existing queue items in-place instead of rebuilding `MediaItem` objects.
- **LibraryScreen Shuffle Recomposition Fixed:** Playback-state reads (shuffle flag, download banner) in `LibraryScreen` are now scoped to small child composables via mapped flows instead of collecting the full `MusicViewModel.uiState` at the top level, preventing whole track-list recompositions on every playback event.
