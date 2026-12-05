# Adaptive Loudness Normalization — System Design

Status: draft, 2026-12-01. Source session: `.planning/brainstorming/brainstorm-adaptive-loudness-2026-12-01/.memlog.md`

## 1. Problem

"Keep loudness steady across tracks" is implemented as a running AGC in `BoostAudioProcessor`
(400 ms RMS window, 60 ms attack, 1.5 s release, fixed target -16 dBFS RMS, ±12 dB). Those
time constants make it a compressor: choruses get pulled down, quiet verses pushed up. The song's
dynamics change, which is the complaint.

Goal: level-match songs to each other, leave everything inside a song alone, and let the target
adapt to the listener instead of a hard-coded number.

## 2. Requirements

**Functional**
- F1. One gain per track, known before (or within the first second of) playback, constant for the
  whole track.
- F2. Gain = adaptive target − track integrated loudness (ITU-R BS.1770, LUFS), capped by peak headroom.
- F3. Adaptive target learned from the user's listening (library median), with Quiet / Balanced / Loud offsets.
- F4. Album mode: when an album or playlist plays in order, use one gain for the album
  (SHOULD, phase 2).
- F5. Old AGC stays available as a separate opt-in "Even out quiet parts" (night mode).
- F6. Per-track user offset ±dB (SHOULD).

**Non-functional**
- No mid-song gain moves; transitions and toggles ramp over ≤300 ms.
- CPU: meter adds < 1% of a core during playback; no separate decode pass.
- Zero recurring backend cost (free tier rule). No new paid services.
- Works offline for downloaded tracks.
- Never write estimates into a shared store (LRCLIB lesson): only measured values from full plays.

**Constraints**
- Existing pipeline: ExoPlayer → `BoostAudioProcessor` (16-bit PCM) in our own audio sink. Vendor
  audio effects are unreliable on vivo/iQOO, so everything stays in-process.
- Room DB at version 16; `tracks` entity in `MusicDatabase.kt`.
- Streams come from the backend (`/v1/streams/{id}.m3u8`, VM ytmusic resolver) or local files.

## 3. High-level design

```
                ┌──────────────────────── Loudness source chain ────────────────────────┐
 MediaItem ──►  │ 1. Room: track_loudness (measured, by videoId/trackId)                 │
 transition     │ 2. Resolver hint: YouTube loudnessDb → LUFS estimate (stream header)   │
                │ 3. Unknown → provisional gain 0 dB (or target-relative default)        │
                └───────────────┬────────────────────────────────────────────────────────┘
                                │ integratedLufs, peakDb, source
                                ▼
 TargetModel (library median EMA + preset offset + device offset)  ──►  GainPlanner
                                                                         gain = clamp(target − lufs,
                                                                                 −15 dB, headroom)
                                                                         + userOffset
                                                                                │ gainDb
                                                                                ▼
 ExoPlayer PCM ──► BoostAudioProcessor ──────────────────────────────────────────────────►  sink
                   ├ static gain stage (ramped 300 ms at track start only)
                   ├ true-peak-ish limiter (only active when gain > 0)
                   ├ booster/bass (unchanged)
                   ├ optional AGC (night mode only)
                   └ LoudnessMeter (BS.1770 K-weighting, 400 ms blocks, gating, peak)  ─┐
                                                                                         │ on ≥80% played
                                                                                         ▼
                                                                    Room: track_loudness (source=measured)
                                                                    TargetModel.update(lufs)
```

Components:

| Component | Where | Job |
|---|---|---|
| `LoudnessMeter` | new, `services/audio/` | Pure-Kotlin BS.1770-4 meter fed per frame from the processor. |
| `BoostAudioProcessor` | existing | Adds static normalize gain + limiter; AGC only if night mode. Feeds the meter pre-gain. |
| `LoudnessRepository` | new | Room DAO wrapper: get/put measured loudness, source priority. |
| `TargetModel` | new | Keeps library median LUFS (prefs), applies preset/device offsets. |
| `GainPlanner` | new, pure function | Turns (lufs, peak, target, mode, offset) into gainDb. Unit-tested. |
| `PlaybackService` | existing | On media item transition: look up loudness, plan gain, configure processor; on end, persist meter result. Replaces the `agc_gains` block (line ~774). |
| Resolver | backend VM | Optional: return `loudnessDb` from the YouTube player response as a header/field. |
| `AudioSettingsScreen` | existing | New controls (section 7). |

## 4. Deep dive

### 4.1 Loudness measurement (on device)

BS.1770-4 integrated loudness, implemented inside the processor loop that already touches every
sample:
- K-weighting = two biquads per channel (high-shelf +4 dB @ ~1.68 kHz, high-pass @ ~38 Hz),
  coefficients computed per sample rate (the standard 48 kHz values re-derived via bilinear transform).
- Mean square accumulated into 100 ms sub-blocks; 400 ms blocks with 75% overlap.
- Gating: absolute −70 LUFS, then relative −10 LU below the ungated mean.
- Store block loudness in a growable `FloatArray` (4-min track ≈ 2,400 floats, ~10 KB). Compute
  integrated value once, at end of track.
- Sample peak (max |x|) as a cheap stand-in for true peak; add 0.5 dB margin. True-peak via 4×
  oversampling is a later upgrade.
- Meter taps the signal **before** the normalize gain and booster, so the measurement reflects the file.
- Cost: ~10 multiply-adds per sample per channel, negligible next to the current loop.

Validity rules before persisting: played ≥ 80% contiguous (or reached end), no seek past more than
20% of the track, sample rate unchanged. Seeks reset nothing; we just mark the measurement partial
and drop it.

### 4.2 Loudness sources and priority

| Priority | Source | Accuracy | Available |
|---|---|---|---|
| 1 | `measured` (on device, full play) | exact for this file | 2nd play onward, downloads after 1st play |
| 2 | `manual` user offset | user intent | stacked on top, not a replacement |
| 3 | `youtube` loudnessDb | ±1–2 dB; YouTube uses its own reference, value is dB relative to their target (~−14 LUFS), so `lufs ≈ −14 + loudnessDb` | first play, if resolver passes it |
| 4 | `server` ebur128 (optional, phase 3) | exact for the served file | first play |
| 5 | none | – | gain 0 dB until measured |

First play with no data: play at 0 dB normalize gain (exactly what "off" sounds like), measure, use
it next time. Do **not** fall back to the AGC; a jump mid-song is the bug we are removing. An optional
"early estimate" (apply measured short-term loudness once at 20 s, ramped over 2 s) is a single
correction, gated behind a flag, and off by default.

Server-side option: the VM already downloads and caches each stream file, so running
`ffmpeg -af ebur128=peak=true` once per file would cost ~0.3 s CPU per new track and give exact
values on first play. It lives on infrastructure we already pay nothing extra for, but it adds load to
the shared VM. Defer until the YouTube hint proves too coarse.

### 4.3 Adaptive target

```
libraryMedian: running estimate of median integrated LUFS of tracks the user finishes
               (P² quantile estimator or a 200-entry ring buffer → median; persisted in prefs)
base   = clamp(libraryMedian, −18, −10)      // default −14 until 20 measurements exist
target = base + preset (Quiet −4, Balanced 0, Loud +3)
              + deviceOffset (speaker +1, wired/BT 0)        // phase 2
```

Why the median and not the mean: one brickwalled EDM track or one quiet classical piece shouldn't
move the target. Why a clamp: so a library of only brickwalled masters doesn't push the target
up to −8 and force constant limiting.

The target only changes between tracks. It moves slowly (each finished track shifts the estimator
a little), so consecutive songs never hear a step.

### 4.4 Gain planning

```kotlin
fun planGain(lufs: Float?, peakDb: Float?, target: Float, userOffset: Float, allowBoost: Boolean): Float {
    if (lufs == null) return userOffset.coerceIn(-6f, 6f)
    var g = target - lufs
    val headroom = if (peakDb != null) (-1f - peakDb) else 3f   // keep peaks ≤ −1 dBFS
    if (!allowBoost) g = min(g, 0f)
    g = min(g, max(headroom, 0f) + LIMITER_ALLOWANCE)            // allowance = 2 dB into the limiter
    return (g + userOffset).coerceIn(-15f, 12f)
}
```

- Cuts are always safe. Boosts are limited by headroom, plus at most 2 dB pushed into a fast
  lookahead limiter (5 ms lookahead, 50 ms release), so the limiter only catches transients.
- If a quiet, dynamic track can't reach the target, it stays a bit quiet. That trade is deliberate:
  the alternative is compression.
- Replaces the 0.8 soft-clip on the normalize path. The soft clip stays for the manual booster.

### 4.5 Album mode (phase 2)

When the queue source is an album (or a playlist played in order, shuffle off): album gain = target −
loudness of the album, where album loudness is the energy-weighted mean of the track LUFS values
we have (missing tracks fall back to track mode). Shuffle or radio → track mode. A setting can force
Track / Album / Auto.

### 4.6 Data model (Room v16 → v17)

New table instead of columns on `tracks`, because streams that aren't in the library
(radio, search plays) need loudness too:

```kotlin
@Entity(tableName = "track_loudness")
data class TrackLoudness(
    @PrimaryKey @ColumnInfo(name = "media_key") val mediaKey: String, // videoId, or local file id
    @ColumnInfo(name = "integrated_lufs") val integratedLufs: Float,
    @ColumnInfo(name = "peak_db") val peakDb: Float?,
    @ColumnInfo(name = "lra") val lra: Float?,           // loudness range, for later use
    @ColumnInfo(name = "source") val source: String,     // measured | youtube | server
    @ColumnInfo(name = "user_offset_db") val userOffsetDb: Float = 0f,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
```

- Migration is additive (CREATE TABLE only). It doesn't touch user data, but test it on a copy of a
  real DB anyway, as the memory note on upgrades requires.
- Not part of cloud sync in phase 1 (device-local measurement; different files per device).
- Delete the `agc_gains` SharedPreferences file on first launch of the new version. It stores AGC
  end gains, not loudness, so it can't be converted.

### 4.7 Resolver contract (optional, phase 1b)

The resolve/stream response gains one optional field: `loudnessDb: number | null`, copied from the
YouTube player response `playerConfig.audioConfig.loudnessDb`. The app treats a missing field as
unknown. Older apps ignore it. Never written back anywhere.

### 4.8 Processor changes

```
configure(normalizeGainDb, nightMode, boosterEnabled, boostDb, bassDb)
setTrackGain(gainDb, rampMs = 300)      // called from PlaybackService on transition
meter.reset(); meter.snapshot(): LoudnessResult?
```

- `@Volatile` target gain; ramp a smoothed linear gain over 300 ms in the audio thread.
- Gapless/crossfade: ExoPlayer feeds tracks through one processor instance. The transition callback
  arrives slightly after the boundary, so the outgoing track's tail may get the new gain for a few
  ms. Acceptable at 300 ms ramp; revisit if crossfade is added (then gain must be per-source
  before mixing).
- Meter reset happens on `onFlush()` too (seek/track change), with the partial flag set on seek.

## 5. Error handling

| Case | Behaviour |
|---|---|
| Meter result invalid (seek, short play, NaN) | drop, keep previous value |
| Measured value disagrees with YouTube hint by > 4 dB | trust measured, log once to analytics (count only) |
| Room write fails | log, play continues; retry next play |
| Sample rate / channel change mid-track | `onConfigure` resets meter; measurement marked partial |
| Non-16-bit PCM | processor already throws `UnhandledAudioFormatException`; normalization is bypassed (same as today) |
| User toggles normalization | ramp to new gain over 300 ms; no restart |

## 6. Scale and reliability

All per-device. Load: one Room read per track transition, one write per finished track, ~10 KB
transient memory. Library of 10k tracks = 10k rows × ~60 B ≈ 0.6 MB. No backend load in phase 1
(phase 1b adds one JSON field). Phase 3 server ebur128: ~2.3 CPU-s per cached file on the VM (see §12).

Monitoring (PostHog, counts only, no audio data): share of plays by loudness source
(measured / youtube / none), average |gain|, how often the limiter engages, and how often the
normalize toggle is switched off within a week of the update (regret signal).

## 7. Settings UI

```
Volume normalization                    [ On ]
  Level            Quiet · Balanced · Loud
  Mode             Auto · Track · Album          (phase 2)
  Allow boosting quiet songs            [ On ]
  Your library sits at −12.3 LUFS (target −12.3 LUFS)
Even out quiet parts (night mode)       [ Off ]  ← the old AGC, renamed
```

Debug row (debug builds): current track LUFS, source, applied gain, peak, limiter hits.

## 8. Trade-offs

| Decision | Chosen | Alternative | Why |
|---|---|---|---|
| Gain behaviour | static per track | slower AGC | Any time-varying gain alters dynamics; static is how Spotify/Apple/ReplayGain do it. |
| First play with no data | 0 dB, measure | AGC on first play | Avoids mid-song movement; cost is one un-normalized play per new track (or none with the YouTube hint). |
| Measurement location | on device, inline | server ffmpeg; separate decode pass | Zero backend cost, exact for the file actually played, no extra battery for a second decode. |
| Target | library median, clamped | fixed −14; queue median | Matches the user's own taste; queue median can jump when a queue changes. |
| Storage | new `track_loudness` table | columns on `tracks` | Non-library plays need it too; additive migration is safest. |
| Peak | sample peak + margin | true peak (4× oversampling) | Simpler, cheaper; the limiter covers the gap. |
| Boost | headroom-capped + 2 dB into limiter | uncapped boost; no boost | Keeps quiet tracks close to target without becoming compression. |

## 9. Rollout

1. **Phase 1:** `LoudnessMeter` + tests (EBU Tech 3341 signals: 1 kHz sine at −23 dBFS → −23.0 ± 0.1 LUFS,
   gating cases), `GainPlanner` + tests, Room v17 table, processor static gain + limiter,
   PlaybackService wiring, AGC moved behind night mode, settings UI. Debug build, A/B on the same
   tracks (alternating runs).
2. **Phase 1b:** resolver passes `loudnessDb`; app uses it as first-play estimate.
3. **Phase 2:** album/auto mode, device offset, per-track user offset UI.
4. **Phase 3 (if needed):** server ebur128 on cache fill; crossfade with per-source gain.

Test with `:app:testDebugUnitTest` (Android-only change).

## 10. Revisit later

- If the first-play un-normalized experience bothers people, enable the server-side measurement.
- True-peak metering if the limiter engages often on boosted tracks.
- Sync `track_loudness` across devices only if devices play the same files (they may not).
- Perceptual (ISO 532) loudness if bass-heavy tracks still feel mismatched at equal LUFS.
- Level-matched crossfade and jam-room shared target reuse the same table.

## 11. Phase 1 as built (deviations from the above)

- **Storage:** a separate SharedPreferences file `track_loudness` (`mediaId -> "lufs|peak"`), loaded
  into memory once, instead of a Room v17 table. No schema bump of `music_database` at all, which
  removes the migration risk to the user's library. Revisit if the file grows past ~20k entries.
- **No limiter:** boost is capped strictly at the peak ceiling (−1 dBFS), so normalization never
  needs one. The soft clip now runs only when the manual booster or night mode is on.
- **Track boundary:** the processor learns which item it is processing from
  `AudioProcessor.StreamMetadata` (timeline + periodUid) in `onFlush`, which Media3 1.11 calls at
  every item change, including gapless reuse of the AudioTrack. The gain switches on the first
  sample of the new track; the service no longer seeds anything on transition.
- **Validity:** a measurement is kept when ≥ 30 s and ≥ 80% of the item's duration were heard
  (≥ 60 s when the duration is unknown). Skipped/seeked-through tracks are dropped.
- **Library target:** plain median over all stored measurements (recomputed on each write),
  default −14 LUFS until 20 songs are measured. It only affects the next track, never mid-song
  (except once, if the stored values finish loading just after playback starts).
- **Night mode:** the old AGC lives on as "Even Out Quiet Parts" (`even_out_enabled`), off by
  default; it also disables offload like the other effects.
- YouTube `loudnessDb` hint (phase 1b) is not done: new songs play unchanged on their first full play.

## 12. Phases 1b, 2 and 3 as built

- **1b, YouTube figure:** the sidecar sends `X-Loudness-Lufs` from `perceptual_loudness_db`
  (absolute LUFS; fallback `-14 + loudness_db`), Flask keeps it per video in memory and returns
  `loudness_lufs` on warmup/prepare/job responses. On one song YouTube said −8.19 and the on-device
  meter −8.41, so the earlier "±1–2 dB, relative to −14" assumption was too pessimistic. The app stores
  it under `yt:<videoId>` and uses it until the song is measured; it has no peak, so it only ever
  turns down. Songs already cached on the server before the deploy have no figure until re-downloaded.
- **2, album mode:** queue items carry `juke_album_key` (Spotify album id) in their metadata extras.
  When 3+ neighbours in queue order share it, the processor passes the run; album gain = target −
  energy-mean loudness of the run (needs ≥2 songs and ≥half known), boosted only if every peak is
  known. Auto = album when shuffle is off; Track / Album force it.
- **2, output offset:** +1 dB target on the phone speaker, read at song start only.
- **2, per-song offset:** "Song Volume" in the player menu (−6..+6 dB, 0.5 dB steps), stored as
  `o:<mediaId>`; positive offsets stop at the peak ceiling when the peak is known.
- **3, server measurement (built 2026-12-01):** YouTube's figure is close but has no peak, so it can
  never boost. The backend (`flask-server/jukes/loudness.py`) now runs `ffmpeg -af ebur128=peak=true`
  once per cached file and keeps `(lufs, true peak)` per video in `jukes_loudness` (kept after eviction).
  Warmup/prepare/job responses carry `loudness_lufs`, `loudness_peak` and `loudness_source`
  (`measured` | `youtube`), so every client gets the same figures. The app stores the peak with the hint
  (`yt:<id>` = `lufs|peak|album`), so a quiet song can be boosted on its first play; a figure found by
  video id is copied under the media id and replaces an older peak-less copy there.
  - **CPU budget:** the VM is a Standard_B2als_v2 (2 vCPU, 30% baseline; above it spends credits). One
    pass is ~2.3 CPU-s for a 5-min song (true peak doubles the cost of sample peak). The worker runs one
    song at a time, ffmpeg `-threads 1` at nice 19, rests 4x the CPU it used (20% of one core =
    10% of the VM; `JUKES_LOUDNESS_DUTY`), and waits while the 1-min load is above 1.0. Measured: the
    whole VM at 11% while it runs. The 7,491 songs cached at deploy take about a day.
  - **Order:** newest unmeasured first, re-picked before every song, so a fresh download is measured
    within ~15 s. Its very first play still gets YouTube's figure (the file is measured after it
    completes); the device then measures it itself on a full play.
  - **Saved files:** every download path (`streamTrackInstant`, `resolveStreamToLocalFile`,
    `smartDownloadAndIndex`) records which backend video the file came from (`v:<mediaId>` = video id;
    removed when another source supplied it). `tracks.yt_video_id` is not used: it comes from a separate
    matcher and can name a different upload. Lookup order: on-device measurement, then the figure of the
    linked/streamed video (copied under the media id), then the media id's own copy.
  - **Refresh:** `GET /v1/loudness?ids=` (100 per call) returns measurements only. The app asks it for
    saved songs with no figure with a peak, at startup and when such a song plays, at most every
    10 minutes (500 ids max), so songs saved before the server measured them catch up.
  - **Remaining gap:** files saved before this change have no link; they rely on on-device measurement.
    A backend redeploy clears the in-memory YouTube figures, so until the backfill finishes some cached
    songs have no figure at all.
