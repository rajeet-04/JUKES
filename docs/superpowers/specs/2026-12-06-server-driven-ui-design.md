# Server-driven UI and experiments: design

Date: 2026-12-06. Branch: `server-driven-ui`. Source of truth: the approved plan (stages 0-5) and the brainstorm decisions. This doc fixes everything the plan left open, so an implementer can build without asking.

Paths below are short: `app/` = `app/src/main/java/com/example/juke/`, `test/` = `app/src/test/java/com/example/juke/`, `worker/` = `spotdown-kv-worker/`.

---

## 1. Intent, goals, constraints

**Intent.** Change Home's structure, card types, recommendation tuning, logging and constants from the server, and A/B test them, without shipping an APK for each change.

| Goals | Non-goals (not in this design) | Anti-goals (never) |
|---|---|---|
| Typed flags with compiled defaults, remote values, QA overrides | Web admin UI | Downloaded code: DEX/JAR/APK/`.so`, script engines (QuickJS/Rhino/Lua), WebView with an app bridge |
| Home order, titles, cutoffs from a server manifest (Stage 2) | Own bucketing in the Worker | WebView home |
| Closed `juke://` action set (Stage 3) | Server-driven player or library | Raw colors/sizes in layouts (tokens only) |
| New card types as data for pre-shipped native renderers (Stage 4) | Worker `/recs`, bandits, FCM push (later) | Sending listening history off the phone for ranking |
| Recipe tunables and logging rules as config (Stage 5) | Mood mode sections (stay as today) | Touching `daily_listening_report` |
| Old APKs never break on new layouts | | A layout that can blank or crash Home |

**Constraints.**

| Constraint | Consequence |
|---|---|
| Zero cost: Workers Free (100k req/day), KV/D1 free, PostHog free (1M events, 1M flag requests / month) | Layouts bundled in the Worker (no KV reads); one layout request per cold start, mostly 304; events capped per device per day |
| Sideloaded APK, users update when they accept | Every remote node carries `min_app`/`max_app`; skip-unknown everywhere |
| Single developer | Layouts authored as TypeScript in repo, validated by `bun test`, published by `wrangler deploy`; no admin UI |
| PostHog setup runs 1.5 s after launch (`JukeApplication.onCreate` posts `AnalyticsManager.setup`) | Flags must be readable before PostHog: values are a frozen snapshot of the last PostHog answer, taken at process start |
| PostHog skips flag loading while opted out (`PostHog.kt:583`) | Opted-out installs run on defaults + overrides only (section 2.6) |
| Compose has no try/catch around composition | "Error boundary" = decode and validate every node into a typed model before composition; render only validated models |

---

## 2. Flags facade (Stage 1)

### 2.1 Files and API

`app/config/Flag.kt`, `app/config/Flags.kt`, `app/config/FlagStore.kt`.

```kotlin
package com.example.juke.config

import java.time.LocalDate

/** Where a remote value comes from in PostHog. */
sealed interface Remote {
    /** A field of a JSON payload of PostHog flag [flag] (boolean or multivariate). */
    data class Field(val flag: String, val field: String) : Remote
    /** The variant key of multivariate PostHog flag [flag] is the value. */
    data class Variant(val flag: String) : Remote
}

sealed class Flag<T : Any>(
    val key: String,              // "group.name", lowercase [a-z0-9_.]
    val default: T,
    val expires: LocalDate,       // review date; unit test fails after it
    val remote: Remote = Remote.Field("cfg-" + key.substringBefore('.'), key.substringAfter('.')),
    val experiment: Boolean = false, // true: sticky per device + exposure events
) {
    /** null = invalid remote value (ignored, falls to the next source). */
    abstract fun parse(raw: kotlinx.serialization.json.JsonElement): T?
}

class IntFlag(key: String, default: Int, val range: IntRange, expires: LocalDate,
              remote: Remote? = null, experiment: Boolean = false) : Flag<Int>(...)
class DoubleFlag(key: String, default: Double, val range: ClosedFloatingPointRange<Double>, expires: LocalDate, ...) : Flag<Double>(...)
class BoolFlag(key: String, default: Boolean, expires: LocalDate, ...) : Flag<Boolean>(...)
class StringFlag(key: String, default: String, val pattern: Regex, expires: LocalDate, ...) : Flag<String>(...)

enum class Source { OVERRIDE, POSTHOG, CACHE, DEFAULT }

object Flags {
    /** JukeApplication.onCreate, before anything reads a flag. One prefs read + JSON parse; budget 5 ms (trace it). */
    fun init(context: android.content.Context)
    /** Test hook: init from an in-memory store and a fixed clock. */
    internal fun init(store: FlagStore, today: LocalDate, analyticsOn: Boolean)

    /** Frozen for the process lifetime. Never blocks, never throws. */
    operator fun <T : Any> get(flag: Flag<T>): T
    fun source(flag: Flag<*>): Source

    /** Called by the code that makes [flag] visible. Once per process per PostHog flag; no-op unless
     *  flag.experiment and source is POSTHOG or CACHE. Captures $feature_flag_called with the APPLIED value. */
    fun expose(flag: Flag<*>)

    /** Wired to PostHog.onFeatureFlags { loaded -> ... }. Validates and persists for the NEXT cold start. */
    fun onPostHogFlags(loaded: PostHogAnswer)

    /** null clears. Applies on next cold start (Power Tools offers "Restart now"). */
    fun setOverride(flag: Flag<*>, value: Any?)

    /** Registry: every declared flag, for Power Tools and the expiry test. */
    val all: List<Flag<*>>
}

/** What the facade needs from PostHog; built in AnalyticsManager from getFeatureFlagResult(key, sendFeatureFlagEvent = false). */
data class PostHogAnswer(
    val errorsLoading: Boolean,
    val flags: Map<String, Result?>,   // every PostHog key the registry references; null = absent/disabled
) { data class Result(val variant: String?, val payload: kotlinx.serialization.json.JsonElement?) }

interface FlagStore {           // SharedPreferences "remote_config" in prod
    fun read(): StoredConfig?
    fun write(c: StoredConfig)
}
```

PostHog SDK facts (posthog core 7.0.2 under posthog-android 4.0.2, checked in sources): `onFeatureFlags(callback)` gives `PostHogFeatureFlagsLoaded(featureFlags, errorsLoading)`; `getFeatureFlagResult(key, sendFeatureFlagEvent)` returns `FeatureFlagResult(key, enabled, variant, payload)`; `config.sendFeatureFlagEvent` exists. Set `config.sendFeatureFlagEvent = false` in `AnalyticsManager.ensurePostHogInitialized`, so only `Flags.expose` reports exposure.

### 2.2 Key naming

| Thing | Rule | Example |
|---|---|---|
| App flag key | `group.name`, `[a-z0-9_]` parts | `feed.quick_picks` |
| PostHog tunables flag | `cfg-<group>`, boolean 100% (or multivariate for an experiment), JSON payload `{name: value}` | `cfg-feed` → `{"quick_picks":20}` |
| PostHog variant flag | kebab case, variant key = value | `home-layout`, variants `default`, `releases-first` |
| Sentinel | `jukes-config`, boolean, 100%, never deleted | proves an answer is real |
| Test flags | `test-*`, deleted after use | `test-sticky` |

PostHog flag keys allow only letters, digits, `-`, `_`; dots stay app-side.

### 2.3 Precedence and the snapshot

Resolved once per flag at `Flags.init`, frozen for the process:

```
OVERRIDE  local override (Power Tools)                         if set and parse() != null
POSTHOG   latest persisted PostHog answer, field present+valid  (answer from the previous session(s))
CACHE     last-good: last valid value for this flag, when the latest answer had it present but INVALID
DEFAULT   compiled-in
```

| Latest answer for the field | Result |
|---|---|
| present, valid | POSTHOG, and it becomes last-good |
| present, invalid (type, range, pattern, payload > 4 KiB) | CACHE if a last-good exists, else DEFAULT |
| absent: PostHog flag disabled/deleted, or field missing | DEFAULT (this is the remote kill switch) |
| no answer ever stored | DEFAULT |

Answer acceptance in `onPostHogFlags`: drop the whole answer (keep the previous one) if `errorsLoading` is true, or the sentinel `jukes-config` is absent (PostHog returns no flags when the project is over quota, which must not reset everyone to defaults). Otherwise store it whole.

Live PostHog values never change a running process. A new answer takes effect on the next cold start. This is the "apply on cold start" rule for flags.

### 2.4 Persistence

SharedPreferences `remote_config`, one key `state`, JSON:

```json
{
  "v": 1,
  "answer": { "at": "2026-12-06T10:00:00Z", "app": 36,
              "flags": { "cfg-feed": {"variant": null, "payload": {"quick_picks": 20}},
                         "home-layout": {"variant": "releases-first", "payload": {"gen": 1}} } },
  "last_good": { "feed.quick_picks": 20 },
  "overrides": { "feed.row_max": 12 },
  "pins": { "home.layout": {"value": "releases-first", "gen": 1} }
}
```

Unparseable `state` → treated as empty (defaults), overwritten on next good answer. Overrides and pins survive logout and app updates; "Clear app data" clears everything.

### 2.5 Experiment flags: stickiness and exposure

- `experiment = true` flags are **pinned per device**: the first POSTHOG value applied is stored in `pins`; later answers do not move it. A pin is replaced only when the variant flag's payload `gen` differs from the pinned `gen` (bump `gen` in PostHog to re-randomize), or dropped when the flag is absent (→ DEFAULT).
- Exposure: `Flags.expose(flag)` captures `$feature_flag_called` with `$feature_flag = <posthog key>`, `$feature_flag_response = <applied variant>`, once per process. It is called where the value becomes visible: `home.layout` at the first `section_impression`; `cfg-feed` when the first radio section is impressed; `cfg-recs` same; never for DEFAULT/OVERRIDE values.
- Because the reported variant is the applied one, PostHog attribution matches what the user saw even if PostHog's current answer has moved.

### 2.6 Analytics opted out

`AnalyticsManager.isEnabled == false` → `Flags` ignores `answer`, `last_good` and `pins` (sources: OVERRIDE or DEFAULT only), never exposes, and the layout is the compiled DEFAULT. Reason: PostHog loads no flags while opted out, and experiments need exposure events.

### 2.7 Expiry rule

`test/config/FlagsTest.kt::noFlagIsExpired` fails when `LocalDate.now() > flag.expires` for any flag in `Flags.all`. Runtime ignores expiry (a date must never change behaviour on users' phones). Tunables: review date at most 12 months out. Experiment flags: at most 90 days. Power Tools shows expired flags in red.

### 2.8 Initial flags (values = today's code)

| Key | Default | Range | PostHog | Expires | Replaces |
|---|---|---|---|---|---|
| `feed.page_size` | 3 | 1..6 | `cfg-feed` | 2027-12-31 | `FeedPager.PAGE_SIZE` |
| `feed.max_attempts` | 6 | 1..12 | `cfg-feed` | 2027-12-31 | `FeedPager.MAX_ATTEMPTS` |
| `feed.quick_picks` | 20 | 4..40 | `cfg-feed` | 2027-12-31 | `FeedPager.QUICK_PICKS` |
| `feed.row_max` | 16 | 4..40 | `cfg-feed` | 2027-12-31 | `FeedPager.ROW_MAX` |
| `feed.min_songs` | 4 | 1..10 | `cfg-feed` | 2027-12-31 | `FeedPager.MIN_SONGS` |
| `feed.hero_every` | 4 | 0..12 (0 = never) | `cfg-feed` | 2027-12-31 | `n % 4 == 3` in `FeedPager.build` → `k > 0 && n % k == k - 1` |
| `local.forgotten_after_days` | 30 | 7..365 | `cfg-local` | 2027-12-31 | `LocalSections.FORGOTTEN_AFTER` |
| `local.speed_dial_max` | 9 | 3..12 | `cfg-local` | 2027-12-31 | `take(9)` in `speedDial` |
| `local.forgotten_max` | 12 | 3..30 | `cfg-local` | 2027-12-31 | `take(12)` in `forgottenFavourites` |
| `local.rotation_max` | 12 | 3..30 | `cfg-local` | 2027-12-31 | `take(12)` in `HomeViewModel.fetchData` |
| `home.min_speed_dial` | 4 | 1..12 | `cfg-home` | 2027-03-31 | `>= 4` in `publish()`; removed in Stage 2 (manifest `min_items`) |
| `home.min_forgotten` | 3 | 1..12 | `cfg-home` | 2027-03-31 | `>= 3` in `publish()`; removed in Stage 2 |
| `home.trending_max` | 10 | 1..50 | `cfg-home` | 2027-03-31 | `trending.take(10)`; removed in Stage 2 (`params.limit`) |
| `home.releases_days` | 120 | 14..365 | `cfg-home` | 2027-12-31 | `minusDays(120)` in `newReleasesFor` |
| `home.releases_artists` | 6 | 1..12 | `cfg-home` | 2027-12-31 | `take(6)` in `newReleasesFor` |
| `home.releases_max` | 12 | 1..30 | `cfg-home` | 2027-12-31 | `take(12)` in `newReleasesFor` |
| `home.cache_fresh_min` | 30 | 0..240 | `cfg-home` | 2027-12-31 | `DiscoveryCache.FRESH_MS` |
| `recs.seed_count` | 8 | 1..20 | `cfg-recs` | 2027-12-31 | both `take(8)` in `loadDiscovery` |
| `home.layout` | `"default"` | `^[a-z0-9_-]{1,40}$` | `Remote.Variant("home-layout")`, experiment | 2027-12-31 | new (Stage 2) |

Stage 5 adds `recs.*` recipe flags and `cfg-log` (section 7.3). Timeouts (`SECTION_TIMEOUT`, `PAGE_TIMEOUT`) stay compiled.

`FeedPager` stays pure: it takes `FeedPager.Tuning(pageSize, maxAttempts, quickPicks, rowMax, minSongs, heroEvery)` with today's values as defaults; `HomeViewModel.newPager()` builds it from `Flags`. `LocalSections` functions take their limits as parameters with today's defaults. Existing tests keep passing unchanged.

---

## 3. Layout wire format

### 3.1 One envelope, two levels

Decision: Stage 2 and Stage 4 share one envelope and one node shape. The discriminator is `type` in both (the plan's Stage 4 sketch says `renderer`; it is spelled `type` so v1 is a strict subset). v1 = depth-1 nodes whose `type` is a source-bound shape. Stage 4 adds node types, `data`, `style`, `action`, `children`. `v` is informational; compatibility is decided per node (`type` known, `min_app`/`max_app`). A breaking envelope change would get a new path (`/ui/v2/...`); none is planned.

```
Screen  { v, id, screen, sections: Node[] }
Node    { type, id, min_app?, max_app?, start?, end?,
          source?, title?, params?, min_items?,          // v1
          data?, style?, action?, children? }            // Stage 3/4
```

### 3.2 v1 JSON Schema (Stage 2)

```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "$id": "juke:ui/home/v1",
  "type": "object",
  "required": ["v", "id", "screen", "sections"],
  "properties": {
    "v": { "const": 1 },
    "id": { "type": "string", "pattern": "^[a-z0-9_-]{1,40}$" },
    "screen": { "const": "home" },
    "sections": { "type": "array", "maxItems": 40, "items": { "$ref": "#/$defs/section" } }
  },
  "$defs": {
    "section": {
      "type": "object",
      "required": ["type", "id", "source"],
      "properties": {
        "type": { "enum": ["auto", "quick_picks", "speed_dial", "song_row", "local_row", "releases", "hero_mix", "ranked"] },
        "id": { "type": "string", "pattern": "^[a-z0-9_-]{1,40}$" },
        "source": { "type": "string", "pattern": "^[a-z_]+(:[0-9]{1,2})?$" },
        "title": { "type": "string", "maxLength": 120 },
        "min_items": { "type": "integer", "minimum": 1, "maximum": 50, "default": 1 },
        "min_app": { "type": "integer", "minimum": 1 },
        "max_app": { "type": "integer", "minimum": 1 },
        "start": { "type": "string", "format": "date-time" },
        "end": { "type": "string", "format": "date-time" },
        "params": {
          "type": "object",
          "properties": {
            "limit": { "type": "integer", "minimum": 1, "maximum": 50 },
            "see_all": { "type": "boolean" },
            "play_all": { "type": "boolean" }
          },
          "additionalProperties": { "type": ["string", "number", "boolean"] }
        }
      },
      "additionalProperties": true
    }
  }
}
```

Lenient client rules (Kotlin, `JsonObject` per section, never a strict class decode of the whole list):

| Case | Client behaviour | Reported (`ui_error`, section 7) |
|---|---|---|
| unknown top-level or section field | ignored | no |
| `v` > supported | parsed anyway (additive) | no |
| unknown `type` or `source`, section `min_app` <= this app | skip section | yes (`unknown_type`): the server claimed support |
| unknown `type`/`source` with `min_app` > app, or app outside `min_app`/`max_app` | skip | no |
| outside `start`/`end` (device clock, instants with offset) | skip | no |
| bad `id`, duplicate `id`, missing `source`, wrong JSON type | skip | yes (`bad_section`) |
| `type` incompatible with the source's data (table 3.4) | skip | yes (`bad_section`) |
| fewer than `min_items` items after `limit` | skip (today's behaviour) | no |
| title template slot unknown | use the source's default title | no |
| whole document unparseable, or zero sections survive on this app | reject document: keep previous cached copy, else DEFAULT | yes (`layout_invalid`) |

### 3.3 Section sources (v1 registry)

`app/home/layout/SectionSource.kt`: `fun interface SectionSource { fun produce(parts: HomeParts, params: Params): Produced? }` where `HomeParts` is today's private state of `HomeViewModel` (`page1`, `local`, `releases`, `trending`) and `Produced` = items + default shape + default title + template slots.

| Source | Maps to (existing code) | Data | Default shape | Default title | Slots |
|---|---|---|---|---|---|
| `radio_page:N` (N = 0..page_size-1) | `page1.getOrNull(N)` from `FeedPager.nextPage()` | the pager's `HomeSection` (`QuickPicks`/`SongRow`/`HeroMix`) | pager's choice (`auto`) | pager's title | `{seed_title}`, `{seed_artist}` |
| `local_speed_dial` | `LocalSections.speedDial(mostPlayed)` | `List<Track>` | `speed_dial` | Speed dial | – |
| `local_forgotten` | `LocalSections.forgottenFavourites(favorites, now)` | `List<Track>` | `local_row` | Forgotten favourites | – |
| `local_rotation` | `(recentlyPlayed + mostPlayed.take(10)).distinctBy{uuid}.take(rotation_max)` | `List<Track>` | `local_row` | Back in rotation | – |
| `spotify_releases` | `HomeViewModel.newReleasesFor(known)` | `List<SpotifyAlbum>` | `releases` | New releases | – |
| `ytm_trending` | `YtmCharts.trending()` | `List<FeedSong>` | `ranked` | Trending songs | – |
| `ytm_moods` | `YtmMoods.moods()` | reserved for Stage 4 (`chips`); v1 clients skip it as unknown | – | – | – |

Rules:
- Radio sections in page 1 that no `radio_page:N` slot references are appended after the manifest sections, in pager order, so fetched songs are never lost. The endless tail (pages 2+) is always appended after that; it is not configurable in v1.
- Section `HomeSection.id` stays what it is today (radio: `s{n}-{uuid}`; local: the manifest `id`) so LazyColumn keys do not change. Telemetry uses the manifest slot id, kept in `HomeUiState.slots: Map<String /*HomeSection.id*/, Slot(id, source, position)>`; tail sections get slot `tail_<n>`.
- Mood mode is unchanged: when a mood is selected, `moodSections` replace the feed and the manifest is not consulted. The moods chip row and the Spun card (`HomeScreen.kt` items `moods`, `wrapped`) stay fixed chrome above the sections in v1 and become nodes in Stage 4.
- `see_all`: `LocalRow` gets a `seeAll: Boolean = false` field; `HomeSectionView` uses it instead of `section.id == "rotation"`. `play_all` likewise for `QuickPicks`/`Ranked` headers (default true for them, as today).

### 3.4 Shape compatibility

| Data | Allowed `type` |
|---|---|
| radio section | `auto` (pager's shape), `song_row`, `hero_mix` (seed required: radio always has one), `quick_picks`, `ranked` |
| `List<FeedSong>` (trending) | `ranked`, `song_row`, `quick_picks` (seed = null) |
| `List<Track>` | `local_row`, `speed_dial` |
| `List<SpotifyAlbum>` | `releases` |

### 3.5 Compiled-in DEFAULT (equals today's `publish()`)

`app/home/layout/DefaultLayout.kt`: `const val DEFAULT_LAYOUT_JSON = """..."""`, parsed once. Layout id `default` is reserved: it is never fetched.

```json
{
  "v": 1,
  "id": "default",
  "screen": "home",
  "sections": [
    { "type": "auto",       "id": "radio_0",    "source": "radio_page:0" },
    { "type": "speed_dial", "id": "speed_dial", "source": "local_speed_dial", "title": "Speed dial", "min_items": 4 },
    { "type": "auto",       "id": "radio_1",    "source": "radio_page:1" },
    { "type": "local_row",  "id": "forgotten",  "source": "local_forgotten", "title": "Forgotten favourites", "min_items": 3 },
    { "type": "releases",   "id": "releases",   "source": "spotify_releases", "title": "New releases" },
    { "type": "auto",       "id": "radio_2",    "source": "radio_page:2" },
    { "type": "ranked",     "id": "trending",   "source": "ytm_trending", "title": "Trending songs", "params": { "limit": 10, "play_all": true } },
    { "type": "local_row",  "id": "rotation",   "source": "local_rotation", "title": "Back in rotation", "params": { "see_all": true } }
  ]
}
```

Test `test/home/layout/DefaultLayoutTest.kt`: for fixture parts (full; page1 with 1 section; no releases; speed dial 3 tracks; trending 12 songs; empty everything) the resolver's output (ids, classes, titles, item counts) equals the characterization snapshot taken from today's `publish()` before it is replaced.

### 3.6 Stage 4 renderer tree (v2)

Same envelope, `"v": 2`. A section node is either source-bound (as v1) or static (`children`). New node types:

| Level | `type` | Fields | Native mapping |
|---|---|---|---|
| shelf | `shelf` | `title`, `params.layout` = `row`/`grid2`/`list`, `source` (+ `params.item` = item type) **or** `children` | `SectionHeader` + `ArrowRow`/grid/column |
| item | `tile` | `data: {title, subtitle?, image}`, `action` | `CoverCard` |
| item | `wide_card` | `data: {title, subtitle?, image, badge?}`, `action` | `ReleaseCard`-like |
| item | `hero` | `data: {title, subtitle?, image?, eyebrow?}`, `action` | `HeroMixCard` |
| item | `chip` | `data: {label}`, `action` | mood chip |
| item | `text_block` | `data: {title?, body}`, `style.text` | `Text` in glass pane |
| item | `banner` | `data: {title, body?, image?, button?}`, `action` | Stage 3 kit: header + hero + action |
| chrome | `chips` | `source: "ytm_moods"` | moods row |
| chrome | `spun_card` | – | `WrappedHomeCard` |
| primitive | `box` `row` `column` | `children`, `style.{surface, padding, gap, align, corner}` | `Box`/`Row`/`Column` + `glassPane` |
| primitive | `text` | `data.text`, `style.{text, color, max_lines}` | `Text` |
| primitive | `image` | `data.url`, `style.{aspect, corner}` | Coil `AsyncImage` |
| primitive | `spacer` | `style.size` | `Spacer` |
| primitive | `button` | `data.label`, `action`, `style.kind` = `pill`/`text` | `GlassPillButton`/`TextButton` |

Node schema additions (v2):

```json
{
  "data":     { "type": "object", "additionalProperties": { "type": ["string", "number", "boolean"], "maxLength": 500 } },
  "style":    { "type": "object", "additionalProperties": { "type": "string", "pattern": "^[a-z0-9_.]{1,32}$" } },
  "action":   { "type": "string", "pattern": "^juke://", "maxLength": 1000 },
  "children": { "type": "array", "maxItems": 50, "items": { "$ref": "#/$defs/node" } }
}
```

Style tokens (closed; unknown token → renderer default):

| Key | Tokens |
|---|---|
| `text` | `title.lg` `title.md` `body.md` `body.sm` `label.md` (MaterialTheme typography) |
| `color` | `on_surface` `on_surface_variant` `primary` `accent` |
| `surface` | `none` `glass` `glass.thin` (GlassLevel) |
| `padding`, `gap`, `size` | `xs` 4 · `s` 8 · `m` 12 · `l` 16 · `xl` 24 dp |
| `corner` | `card` `pill` `none` (GlassShapes) |
| `aspect` | `1_1` `16_9` `4_3` |
| `align` | `start` `center` `end` |

Data-bound items: a `shelf` with `source` renders each produced item with `params.item`, filling `data` from closed slots (`{item.title}`, `{item.subtitle}`, `{item.image}`, `{item.action}`); the action defaults to the source's native click (play/queue as today).

Example (a new promo card shipped as JSON, plus Home as a tree):

```json
{ "v": 2, "id": "home-2027-01", "screen": "home", "sections": [
  { "type": "chips", "id": "moods", "source": "ytm_moods", "min_app": 40 },
  { "type": "auto", "id": "radio_0", "source": "radio_page:0" },
  { "type": "banner", "id": "spun_promo", "min_app": 40, "end": "2027-01-15T00:00:00+05:30",
    "data": { "title": "Your 2026 is ready", "body": "Spun: your year in music", "button": "Open" },
    "action": "juke://screen/spun" },
  { "type": "shelf", "id": "rotation", "source": "local_rotation", "title": "Back in rotation",
    "params": { "layout": "row", "item": "tile", "see_all": true }, "min_app": 40 }
]}
```

v1 → v2 migration: none needed. v1 documents are valid v2 documents. v1 clients skip v2-only types (they carry `min_app` of the Stage 4 release). The Stage 2 resolver becomes the source-bound branch of the Stage 4 decoder; `HomeSection.RemoteCard(id, node: UiNode)` carries static nodes into the existing LazyColumn.

---

## 4. Actions (Stage 3)

Grammar:

```
action = "juke://" verb [ "/" arg ] [ "?" query ]      ; query values percent-encoded UTF-8
verb   = "play" / "queue" / "album" / "artist" / "mix" / "mood" / "screen" / "url" / "p" / "j"
```

| URI | Behaviour (existing code) | From cards | From outside (intent) |
|---|---|---|---|
| `juke://play/<videoId>?t=<title>&a=<artist>` | `musicViewModel.playRec(FeedSong(...))` | yes | no |
| `juke://queue/<videoId>?t=&a=` | add to end of queue (same match path as play) | yes | no |
| `juke://album/<spotifyAlbumId>` | navigate `album/{albumId}` | yes | no |
| `juke://artist/<spotifyArtistId>` | navigate `artist/{artistId}` | yes | no |
| `juke://mix?seed=<videoId>&title=<t>` | `JukesApi.fullRadio(seed)` → `onOpenMix(title, songs)` | yes | no |
| `juke://mood/<moodTitle>` | `homeViewModel.selectMood(mood with that title)`; no match → no-op | yes | no |
| `juke://screen/<name>`, name ∈ `home search library settings spun` | navigate / switch tab | yes | no |
| `juke://url?u=<https url>` | Custom Tab, only `https` and host ∈ {`github.com`, `j.rajeet.in`, `rajeet.in`} (compiled) | yes | no |
| `juke://p/<shareId>` | existing `ShareRepository.parsePlaylistId` flow | yes | yes (today) |
| `juke://j/<code>` | existing `JamSession.parseCode` flow | yes | yes (today) |

Code: `app/home/layout/Action.kt` (`sealed interface Action` + `fun parseAction(uri: String): Action?`, pure, unit tested), `app/home/layout/ActionRouter.kt` (`fun dispatch(a: Action, origin: Origin)`, `enum Origin { CARD, INTENT }`). `MainActivity.handlePlayerIntent` calls the same router with `Origin.INTENT`, which accepts only `p` and `j` (no new attack surface from web links). Cards call the router directly with `Origin.CARD` (no intent round trip).

Unknown verb, bad argument, disallowed host → `parseAction` returns null → the card renders but is not clickable (no ripple), and `ui_error{kind:"unknown_action"}` is sent once per process per verb.

---

## 5. Worker API

### 5.1 Endpoint

`GET /ui/layout/:id` (also `HEAD`), id `^[a-z0-9_-]{1,40}$`. Public (no `X-App-Secret`): the content is UI, not data, and staying public keeps it cacheable.

| Case | Status | Headers | Body |
|---|---|---|---|
| known id, no/old `If-None-Match` | 200 | `Content-Type: application/json; charset=utf-8`, `ETag: "<first 16 hex of sha256(body)>"`, `Cache-Control: public, max-age=300` | layout JSON |
| `If-None-Match` matches (handles `W/` and lists) | 304 | `ETag`, `Cache-Control` | – |
| unknown id (incl. `default`) | 404 | `Cache-Control: public, max-age=60` | `{"error":"Not Found"}` |
| other method | 405 | – | – |

ETag and body are computed once per isolate (memoized `Map<id, {body, etag}>`). No KV, no D1, no Cache API: the cost is one Worker request per app cold start.

### 5.2 Where layouts live: bundled TypeScript (decided)

| Option | Publish | Cost | Rollback | Verdict |
|---|---|---|---|---|
| **Bundled TS** in `worker/src/layouts/*.ts` | `wrangler deploy` | 0 KV ops | flip `home-layout` variant (instant) or `wrangler rollback` | **chosen** |
| KV + upload script | `wrangler kv key put` | 1 KV read per request (100k/day free) | re-upload | revisit if hot edits without deploy are ever needed |

Files:
- `worker/src/layouts/types.ts`: `Layout`, `Node` types mirroring section 3.
- `worker/src/layouts/validate.ts`: `validateLayout(x: unknown): string[]` (errors), same rules as the Kotlin client, plus authoring rules: ids unique, every section has a `min_app` when its type is newer than v1, encoded size <= 64 KiB, depth <= 8, nodes <= 500.
- `worker/src/layouts/index.ts`: `export const LAYOUTS: Record<string, Layout> = { 'releases-first': releasesFirst, ... }`. Each file: `export default { ... } satisfies Layout`.
- `worker/src/ui.ts`: `export async function uiLayout(request: Request, id: string): Promise<Response>`.
- `worker/src/index.ts`: before the final `/spotify-token` check: `const ui = pathname.match(/^\/ui\/layout\/([a-z0-9_-]{1,40})$/); if (ui) return uiLayout(request, ui[1]);`

Convention: a layout that is part of a running experiment is not edited; change = new id. (Editing is allowed for layouts not in an experiment; the ETag carries the change.)

### 5.3 Tests (bun)

- `worker/src/ui.test.ts`: 200 with ETag + Cache-Control; 304 on matching `If-None-Match` (plain, weak, list); 404 for unknown id and for `default`; 405 for POST; 404 for ids failing the regex.
- `worker/src/layouts/layouts.test.ts`: every entry in `LAYOUTS` passes `validateLayout`; its key equals its `id`; each validates against shared fixtures; writes/compares `worker/test/fixtures/layouts/bundled-<id>.json` (fails if stale; `UPDATE=1 bun test` rewrites).
- Shared corpus `worker/test/fixtures/layouts/*.json` (valid, unknown type, unknown source, bad id, duplicate id, min_app future, expired `end`, oversized) with an `expect` sidecar (`<name>.expect.json`: surviving section ids). Both `layouts.test.ts` and `test/home/layout/HomeLayoutParseTest.kt` (reads `../spotdown-kv-worker/test/fixtures/layouts`) assert the same expectations, so the two parsers cannot drift.

### 5.4 How the app gets a layout

```
cold start ─ Flags.init ─ id = Flags[home.layout]
          ├─ id == "default" or opted out ─► DEFAULT
          ├─ cache file files/ui/home-<id>.json present + crash marker clear ─► cached layout (expose on first impression)
          └─ else ─► DEFAULT (no exposure for home-layout this session)

PostHog onFeatureFlags (≈1.5 s after start) ─ Flags.onPostHogFlags ─ RemoteConfig.prefetch(nextId, appliedId)
          GET {Account.BASE}/ui/layout/<id>  If-None-Match: <cached etag>   (ApiClient.httpClient, 10 s timeout)
          200 ─► size <= 64 KiB, parses, >= 1 section survives on this app ─► write files/ui/home-<id>.json + .etag (atomic: tmp + rename)
          304 ─► nothing        404/error/invalid ─► keep cache, ui_error(layout_invalid|layout_fetch) once
pull-to-refresh ─ re-read cache for the APPLIED id (content may update; the variant never changes mid-process)
```

`app/config/RemoteConfig.kt` holds the loader and cache (same "process-wide object" pattern as `DiscoveryCache`, plus files). Variant membership starts at the first session where the variant's layout is actually cached, which keeps exposure honest.

---

## 6. Safety rules

| Rule | Mechanism |
|---|---|
| Skip unknown | unknown `type`, `source`, action verb, style token, field: skipped/ignored, never fatal |
| `min_app` / `max_app` | compared with `BuildConfig.VERSION_CODE` (36 today), per node, at decode |
| Per-node error boundary | decode each node with `runCatching` into a typed model (`UiNode` sealed classes); invalid → dropped + reported; composables receive only validated models and have no parsing or `!!` |
| Crash-loop guard | before first render of a non-default layout write prefs `layout_applying = <id>@<etag>`; clear 5 s after Home's first frame. Marker found at next start → use DEFAULT, add the etag to `bad_layouts` (ignored until its etag changes), report `ui_error{kind:"crash_loop"}` |
| Apply on cold start | flags frozen at `Flags.init`; layout chosen at Home's first resolve; pull-to-refresh only refreshes the applied layout's content |
| Offline chain | cached layout (applied id) → compiled DEFAULT. Section data: local sources work offline; network sources fall back to `DiscoveryCache` or drop via `min_items` |
| Size limits | layout response <= 64 KiB (reject larger, check `Content-Length` and bytes read); <= 40 top-level sections; depth <= 8; <= 500 nodes; strings <= 500 chars (titles 120); PostHog payload <= 4 KiB per flag |
| Images | `https` only, host ∈ {`i.ytimg.com`, `lh3.googleusercontent.com`, `i.scdn.co`, `j.rajeet.in`}; other URLs → image omitted (no tracking pixels via layouts) |
| Templates | `{slot}` replacement from a closed per-source slot list; no expressions, no loops, no conditionals |
| No remote code | data only; enforced by review: no `DexClassLoader`, no script engine dependency, no `addJavascriptInterface` |

---

## 7. Telemetry

### 7.1 Section events (`AnalyticsEvent.kt`)

| Event | When | Props |
|---|---|---|
| `section_impression` | first time a section is >= 50% visible in Home's `LazyColumn` (`visibleItemsInfo`), once per section per Home instance (reset on cold start, refresh, mood exit). Positions > 20 not logged | `section_id` (slot id), `source`, `shape`, `position`, `layout_id`, `variant`, `items` |
| `section_click` | an item, header action or card in a section is tapped | same + `item_index`, `action` (verb: `play`, `see_all`, `play_all`, `album`, ...) |
| `ui_error` | dropped section/node, invalid layout, fetch failure, unknown action, crash loop; once per process per (`kind`, `section_id`) | `kind`, `section_id?`, `layout_id`, `etag?`, `detail` (<= 100 chars) |

`variant` = applied `home.layout` value; `layout_id` = layout actually rendered (`default` when fallen back). New `EventProperty` constants: `SECTION_ID`, `POSITION`, `LAYOUT_ID`, `VARIANT`, `SHAPE`, `ITEMS`, `ITEM_INDEX`, `ACTION`, `KIND`, `DETAIL`.

### 7.2 Exposure semantics

- Experiment exposure = `$feature_flag_called` from `Flags.expose`, applied value, once per process, only when the experiment's treatment is on screen (section 2.5). PostHog experiments use their default exposure event; no custom exposure config needed.
- Section exposure = `section_impression` (render-based, not fetch-based).
- Experiment metrics in PostHog: `section_click` / `section_impression` per variant, `song_played` count, Home-sourced plays, day-1/day-7 retention.

### 7.3 Logging rules (Stage 5)

PostHog flag `cfg-log` payload, read through `Flags` (a `JsonFlag` added in Stage 5) and enforced in `AnalyticsManager.trackEvent` only:

```json
{ "daily_cap": 1500,
  "rules": { "section_impression": { "on": true, "sample": 1.0 },
             "screen_viewed": { "on": true, "sample": 0.25 } },
  "debug": { "install_id": "<uuid>", "until": "2026-12-07T10:00:00Z" } }
```

| Rule | Semantics |
|---|---|
| `on: false` | event dropped |
| `sample` 0..1 | deterministic per device: keep if `hash(installId + event) / 2^32 < sample`; kept events carry `$sample_rate` |
| `daily_cap` (default 1500) | per device, non-exempt events, counter in prefs reset at local midnight; at the cap, drop and send `log_cap_hit` once that day |
| `debug` | for that install id until `until` (max 24 h ahead, else ignored): all rules and the cap bypassed |
| Exempt (never sampled, capped or disabled) | `$`-prefixed events (`$exception`, `$identify`, `$feature_flag_called`, `$set`, `$screen`), `ui_error`, `log_cap_hit` |
| `daily_listening_report` | untouched by construction: `DailyReport` posts directly to PostHog over HTTP (`DailyReport.kt`), not via `trackEvent`. A unit test asserts `trackEvent` rules have no entry for it and the gate is not on that path |

---

## 8. Identity and bucketing

Problem: the PostHog distinct id is the install id until login, then `identify(email)` merges; logout calls `PostHog.reset()` (new install id). Flag hashing uses the distinct id, so a variant can flip at login or logout.

Two layers:

1. **PostHog**: tick "Persist flag across authentication steps" on every experiment flag (`home-layout`, any multivariate `cfg-*`). The SDK sends `$anon_distinct_id` with the flags request after identify (`PostHog.kt:2279`), which this option uses.
2. **Device pins** (section 2.5): the app keeps the first applied variant per experiment flag regardless of later answers; pins survive login, logout and the id reset. Exposure always reports the applied variant, so attribution follows the screen.

A user on two phones may see two variants; PostHog marks such persons as multi-variant. Accepted.

**Verification (Stage 1, before the first real experiment):**

| Step | Expect |
|---|---|
| 1. Create `test-sticky`, multivariate with 10 equal variants `v0..v9`, persistence ON, payload `{"gen":1}`; `test-sticky-off`, same, persistence OFF. Add both to the registry as debug-only `StringFlag`s, `experiment = true` | – |
| 2. Fresh install on the emulator, logged out, cold start twice | Power Tools shows both values, source POSTHOG |
| 3. Temporarily disable pins (debug toggle in Power Tools), log in, cold start twice | `test-sticky` unchanged; `test-sticky-off` changed with ~90% chance (proves the test can see a flip; repeat with a new install if it did not change) |
| 4. Re-enable pins, log out, cold start | both values equal the pinned ones |
| 5. PostHog: the merged person's `$feature_flag_called` for `test-sticky` | one `$feature_flag_response` value |
| Result | if step 3 shows `test-sticky` flipping, persistence is not working: rely on pins alone (already built) and note it here. Delete the test flags and registry entries after |

---

## 9. Stage 4 spike: own registry vs DivKit

One day, own worktree (`../JUKES-spike`), not merged. Same three cards in both: (1) `banner` with image, title, body, pill button with an action; (2) 2x2 grid of `tile`s; (3) `text_block` in a glass pane. Plus one "new" card added by JSON only.

| Measure | How | Gate |
|---|---|---|
| APK size | `assembleRelease` (R8 on) for baseline, (a), (b); `ls -l` + `apkanalyzer apk file-size`; check `aapt2 dump badging` has no `testOnly` | (b) - baseline <= 2.0 MB |
| Dex methods | `apkanalyzer dex references` | recorded |
| Decode + bind | `System.nanoTime` around JSON string → models, 20 runs on the emulator, median | recorded |
| First render | cold start, Home with the 3 cards on top, `am start -W` TotalTime and `reportFullyDrawn`, 10 runs alternating A,B,A,B, median; same-build spread reported | (b) <= (a) × 1.2 |
| Look | screenshots side by side with native `CoverCard`/`HeroMixCard`; liquid glass (`glassPane`) reproduced? | glass and typography identical to native |
| Code | LOC for the 3 cards + registry; can the new card be added by JSON only? | both yes |
| Safety | unknown type skipped; DivKit expressions/variables/actions restricted to `juke://` | both yes |

Decision rule: default is (a), own registry. Pick (b) DivKit only if it passes every gate **and** (a) needs more than 2x its LOC for the same cards. Record numbers, screenshots and the choice in a new section 13 of this doc before Stage 4 implementation starts.

---

## 10. Approaches considered

| Approach | For | Against | Decision |
|---|---|---|---|
| Downloaded code (DEX, script engine) | unlimited freedom | remote code execution on a phone holding listening history | rejected (user, 2026-12-06) |
| WebView home | free layout | no play/library access without a bridge; bridge = remote code; slow, offline-broken, non-native | rejected |
| Server-driven native, own registry (Spotify Hubs / YTM renderers) | native look, small, full control | vocabulary grows by APK | Stage 4 default |
| DivKit | rich vocabulary now | APK size, foreign look, glass effects unclear | spike decides |
| PostHog flags only (layout JSON in payload) | one system | payload size limits, no ETag, layouts not code-reviewed or tested | rejected: PostHog picks the id only |
| Worker only (own bucketing) | full control | rebuilds what PostHog does; no experiment stats | rejected |
| Hybrid: PostHog variant → Worker layout | PostHog stats + tested layouts in repo | two systems | **chosen** |
| Layouts in KV vs bundled TS | KV: edit without deploy | KV reads, upload script, drift from repo | bundled TS (5.2) |
| Live flag updates mid-session | faster changes | UI jumps; experiment noise | rejected: cold start only |

---

## 11. Task list (micro commits, in order)

Each line = one commit, tests first where code is logic. App test command: `./gradlew :app:testDebugUnitTest > /tmp/t.log 2>&1; echo $?`. Worker: `cd spotdown-kv-worker && bun test`.

### Stage 1: Flags

1. `config/Flag.kt`: flag types + parse/validation; `test/config/FlagTest.kt` (ranges, patterns, bad JSON → null).
2. `config/FlagStore.kt` + `config/Flags.kt`: snapshot, precedence table 2.3, overrides; `FlagsTest` with an in-memory store (every row of the table).
3. `Flags.onPostHogFlags`: acceptance (errorsLoading, sentinel), last-good update; tests.
4. Pins + `gen`; tests (login/logout simulation = new answers).
5. `Flags.expose` dedupe + opted-out behaviour; tests with a fake capture function.
6. Registry with the table 2.8 flags + `noFlagIsExpired` test.
7. `AnalyticsManager`: `sendFeatureFlagEvent = false`, `PostHog.onFeatureFlags` → `PostHogAnswer` → `Flags.onPostHogFlags`; `JukeApplication.onCreate` → `Flags.init`.
8. `FeedPager.Tuning` (defaults = today) + `hero_every`; `FeedPagerTest` unchanged + one test for `heroEvery = 0`.
9. `LocalSections` limit params; `HomeViewModel` reads `local.*`, `home.*`, `recs.seed_count`, `home.cache_fresh_min`.
10. Power Tools "Experiments" panel: key, value, source, expiry, override editor, Restart now.
11. Owner: create PostHog flags `jukes-config`, `cfg-feed`, `cfg-local`, `cfg-home`, `cfg-recs` with today's values (table 2.8).
12. Runner: identity verification (section 8) on the emulator; record result in section 8.

### Stage 2: Layout manifest

1. Extract `publish()` head-building into pure `home/layout/HomeHead.kt` (old logic verbatim) + characterization test.
2. `home/layout/HomeLayout.kt`: lenient parser (table 3.2) + `HomeLayoutParseTest`.
3. Worker: `src/layouts/types.ts`, `validate.ts`, shared fixtures + expect sidecars, `layouts.test.ts`; Kotlin parse test reads the same corpus.
4. `DefaultLayout.kt` + `DefaultLayoutTest` equal to the characterization snapshot.
5. `SectionSource.kt` registry + resolver; `HomeHead` switches to the resolver; `LocalRow.seeAll`, `play_all`; `HomeUiState.slots`. Remove flags `home.min_*`, `home.trending_max`.
6. Worker: `src/ui.ts` + route in `index.ts` + `ui.test.ts`.
7. Worker: first layout `src/layouts/releases-first.ts` (releases and trending before radio_1) + bundled fixture export.
8. App: Kotlin test parses `bundled-*.json`.
9. `config/RemoteConfig.kt`: prefetch with ETag, 64 KiB limit, atomic cache files; tests with Ktor `MockEngine` (already a test dependency).
10. Wire: applied id from `Flags[home.layout]` + cache presence; prefetch from the PostHog callback; refresh re-reads.
11. Crash-loop guard + test of marker logic.
12. Telemetry: events and props, impression tracker in `HomeScreen.kt`, click props in `HomeSectionView`, `ui_error`; `Flags.expose(home.layout)`.
13. Owner: `wrangler deploy`; PostHog `home-layout` (variants `default`, `releases-first`, persistence ON); emulator checks from the plan's Verification list.

### Stage 3: Actions + kit

1. `Action.kt` parser + `ActionTest` (every row of table 4, bad args, hosts, encoding).
2. `ActionRouter.kt` + origin gating; `MainActivity.handlePlayerIntent` routes `p`/`j` through it (behaviour unchanged; existing tests pass).
3. Move `SectionHeader`, `ArrowRow` usage, `CoverCard`, `ReleaseCard`, `HeroMixCard` into `ui/screens/home/kit/` (move only, no visual change; screenshot compare).
4. `banner` section type (v1 + `data`/`action`, `min_app` = this release's versionCode) with kit pieces; parser + render.
5. Worker: types/validator know `banner`; fixture.

### Stage 4: Native renderer tree

1. Spike (section 9) in its own worktree; record results in section 13.
2. `home/layout/UiNode.kt` sealed models + decoder (limits, tokens, image hosts) + tests.
3. `RendererRegistry` (`Map<String, NodeRenderer>`), `HomeSection.RemoteCard(id, node)` in `HomeSectionView`.
4. Item renderers `tile`, `wide_card`, `hero`, `chip`, `text_block` on the kit; one commit each with a screenshot.
5. `shelf` (static + source-bound with `params.item`).
6. Primitives `box`/`row`/`column`/`text`/`image`/`spacer`/`button`.
7. `chips` (`ytm_moods`) and `spun_card` nodes; Home chrome becomes layout-driven; DEFAULT gains them at the top (still equal to today's screen).
8. Worker: v2 types/validator/fixtures; first v2 layout behind `home-layout`.

### Stage 5: Recipes and logging

1. `recs.*` recipe flags (seed mix recent/most-played/favourites, familiarity ratio, artist diversity) + ranker parameters; ranker stays pure, tests.
2. `JsonFlag` + `cfg-log` rules gate in `trackEvent` + tests (sample determinism, exempt list, `daily_listening_report` untouched).
3. Daily cap + `log_cap_hit` + tests.
4. Debug switch + Power Tools display of the active rules.

---

## 12. What we'd revisit as it grows

| Trigger | Revisit |
|---|---|
| Need to change a layout without a deploy | move layouts to KV with an upload script; keep the validator as the gate |
| Many app versions in the wild | server-side `?app=` filtering or per-version variants; the app reporting its renderer list (header) |
| Layout edits during experiments | a lock file of layout hashes that fails `bun test` on in-place edits |
| PostHog flag requests near 1M/month | longer reload interval, fewer identify-triggered reloads |
| Event volume near 1M/month | lower `daily_cap`, sample impressions |
| Config should apply sooner than next cold start | FCM "config changed" push, or apply at next Home cold resolve |
| Recipes outgrow on-device ranking | Worker `/recs` seam; nightly HogQL bandit weights |
| More screens | same envelope for Search/Library headers, release notes, next year's Spun cards |
| Desktop app | share the manifest and renderer vocabulary |
| Opted-out users need remote fixes | a non-experiment config endpoint on the Worker (no PostHog) |

---

## 13. Spike results (Stage 4 renderer, 2026-12-06)

Branch `spike/renderer`, throwaway. Same sample in every candidate: one shelf (header + 6 tiles) and one hero card (image, title, body, button). Native = today's kit (`SectionHeader`, `CoverCard`, `BannerCard`); (a) = own registry over kotlinx-serialization `Node` (`ui/spike/OwnRenderer.kt`; `tile`/`hero` map to the kit, plus `shelf` and the seven primitives); (b) = DivKit **33.14.0** (`com.yandex.div:div`, latest on Maven Central 2026-11-30) in `AndroidView` (`ui/spike/DivKitSample.kt`). DivKit has no Compose renderer: `compose-interop` hosts Compose *inside* a Div card, the reverse of what we need. The screen is Power Tools, Renderer spike (debug builds, or `-Pspike=true` for release builds).

### 13.1 Numbers

Method: release APK = `./gradlew :app:assembleRelease` (R8 on, debug-signed as the project does; `aapt2 dump badging` shows no `testOnly`), built at baseline (commit before the spike), +own, +DivKit; `-Pspike=true` for the last two so the entry is not dead-stripped. Render: emulator-5554, debug build, 3 cold app starts, each 10 mounts per candidate (fresh composition each, candidate order rotated every round), `nanoTime` from the candidate's first composition to first layout / first draw, logcat tag `RendererSpike`. The own and DivKit numbers include JSON decode (own decode alone: 0.3-0.6 ms average of 20).

| Measure | Baseline | (a) own | (b) DivKit | Gate |
|---|---|---|---|---|
| Release APK bytes | 4,352,578 | 4,360,142 (+7,564) | 5,670,256 (+1,317,678 = 1.26 MiB) | (b) - baseline <= 2.0 MB: **pass** |
| Dex methods (sum of dex headers) | 54,445 | 54,487 (+42) | 69,584 (+15,139) | recorded |
| Dex bytes | 7,883,260 | 7,904,028 | 10,199,852 (+2.3 MB) | recorded |
| New runtime artifacts | - | 0 | 37 (15 `com.yandex.div:*` modules, AppCompat, RecyclerView, ViewPager2, androidsvg, yatagan, kotlinx-datetime, atomicfu, ...) | recorded |

First render, median of 10 mounts, ms (per app start: run1 / run2 / run3, then median of the three):

| Candidate | First draw | First layout | First-ever mount in the process (draw) |
|---|---|---|---|
| native | 14.4 / 14.2 / 15.4 = **14.4** | 12.3 / 12.2 / 12.8 = 12.3 | 24.5 / 26.7 / 25.8 |
| (a) own | 14.4 / 14.3 / 15.2 = **14.4** | 12.2 / 12.3 / 13.0 = 12.3 | 16.8 / 33.3 / 25.4 |
| (b) DivKit | 10.9 / 10.8 / 11.8 = **10.9** | 10.3 / 10.2 / 11.0 = 10.3 | 102.0 / 97.1 / 111.0 |

Gate "(b) <= (a) x 1.2" on the 10-mount median: 10.9 <= 17.3, **pass**. Own equals native (the registry adds nothing measurable). DivKit's warm mount is faster only because it draws less (no `glassPane`, no `LazyRow` subcomposition); its first mount in a process costs about 100 ms (Div2Context/Dagger graph, class loading), 4-6x the others. A first Home with a DivKit card would pay that once per cold start. Same-build spread between app starts is about 1 ms, so the ranking is not noise.

Screenshots (light theme, native, own, DivKit stacked, then the JSON-only primitive card):
`/private/tmp/claude-501/s/470177364577/scratchpad/spike-light-1-native-own.png`, `.../spike-light-2-own-divkit.png`, `.../spike-light-3-divkit-primitive.png`.

### 13.2 Other gates

| Gate | (a) own | (b) DivKit |
|---|---|---|
| Look: glass and typography identical to native | **yes**: uses the kit and tokens, so identical by construction (screenshot 1) | **no**: layout and type match closely, but `glassPane` (specular rim, sheen, lifted shadow) cannot be expressed; the spike falls back to a flat translucent fill plus 1 dp stroke. Colors are baked into the JSON from the theme at bind time (DivKit cannot read Compose tokens); app font needs a `DivTypefaceProvider` (not done) |
| Code: LOC for the cards + registry | 106 (registry, 7 primitives, shelf, tile, hero) + about 12 of JSON; tile/hero reuse about 90 existing kit lines | 116 total, of which about 65 are JSON, plus image loader (Coil 2 adapter), action handler, context. So (a) needs nowhere near 2x |
| New card by JSON only | yes, exercised (box/column/image/text/button card in screenshot 3) | yes by construction, not exercised |
| Safety: unknown type skipped | yes (`registry[type]?.invoke`) | DivKit tolerates unknown fields but not our vocabulary rules |
| Safety: actions limited to `juke://` | yes (single `act`) | yes, by overriding `DivActionHandler.handleAction` and not calling super (drops typed actions and `div-action://`); but DivKit's expression language (`@{...}`), variables and any image URL stay live unless a separate JSON pre-validator forbids them, and that validator is the same work as our own decoder |

### 13.3 Decision (rule in section 9)

**(a) own registry.** The default holds: DivKit fails the look gate (glass cannot be reproduced) and, although it passes the size gate (+1.26 MiB, 4.35 to 5.67 MB, about 30%) and the warm-render gate, it adds 15k methods, 37 artifacts including AppCompat, a 100 ms first-mount cost, and a second vocabulary to validate; and (a) does not need more than 2x its LOC. Stage 4 proceeds as written in 3.6 and the task list (item 1 done by this section).

Things the spike surfaced for Stage 4:
- Registry composables must take only validated models; the spike's `Node` is a loose map model and is not the final `UiNode`.
- `tile`/`hero` as kit wrappers cost 0 ms and 7.5 KB; most Stage 4 work is the decoder, limits and tests, not drawing.
- The spike did not implement image host allowlisting, depth/size limits or per-node error boundaries (section 6); those are Stage 4 items 2-3.
- If DivKit is ever revisited: cache its context per activity lifecycle, not per process (the spike's cached `Div2Context` lost its images after a dark-mode activity recreation).
