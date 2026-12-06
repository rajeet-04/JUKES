# Renderer visual spec (Stage 4)

Companion to `2026-12-06-server-driven-ui-design.md` §3.6, §6, §13. That doc defines what the server may send; this one defines how it must look. Goal: a server card is indistinguishable from a native Home card in both themes, because it is drawn by the same kit, modifiers and tokens, never by values in the JSON.

Paths below are relative to `app/src/main/java/com/example/juke/`. `Type` = `ui/theme/Type.kt`, `Glass` = `ui/theme/Glass.kt`, `Theme` = `ui/theme/Theme.kt`, `kit/` = `ui/screens/home/kit/`.

**This vocabulary replaces the token table in §3.6.** Any `style` key or value not listed here is ignored (renderer default), never an error.

---

## 1. Token vocabulary (34 tokens)

### 1.1 Type: `style.text` (6)

| Token | Kotlin | Source | Where natives use it |
|---|---|---|---|
| `display` | `typography.headlineLarge` (30/36, Bold) | Type:41 | Home greeting, `ui/screens/HomeScreen.kt:376`. **Reserved for the greeting:** a layout never gets it. The token stays in the vocabulary (34), but the validators drop it (`style_dropped`) and the node uses its default |
| `title.lg` | `typography.titleLarge` (20/26, SemiBold) | Type:44 | `SectionHeader` title, kit/SectionHeader.kt:29 |
| `title.md` | `typography.titleMedium` + `FontWeight.Bold` | Type:45 | Banner/hero title, kit/BannerCard.kt:52, kit/HeroMixCard.kt:52 |
| `body` | `typography.bodyMedium` (14/21) | Type:48 | Banner body, kit/BannerCard.kt:53; card titles with weight |
| `caption` | `typography.labelMedium` (12/16, SemiBold) | Type:51 | Card subtitle, kit/CoverCard.kt:76, kit/ReleaseCard.kt:64 |
| `label` | `typography.labelLarge` (14/20, SemiBold) | Type:50 | Pill and text buttons, `ui/components/GlassControls.kt:100`, kit/SectionHeader.kt:37 |

`style.weight` (2): `semibold` → `FontWeight.SemiBold` (kit/ReleaseCard.kt:63), `bold` → `FontWeight.Bold` (kit/CoverCard.kt:75). Default: the style's own weight. Font is always Figtree (Type:17); there is no font key.

### 1.2 Color: `style.color` (3)

| Token | Kotlin | Source | Rule |
|---|---|---|---|
| `on_surface` | `colorScheme.onSurface` | Theme:30 (dark), :49 (light) | Default for titles |
| `muted` | `colorScheme.onSurfaceVariant` | Theme:31, :50 | Default for `body` and `caption` |
| `accent` | `colorScheme.primary` (art-extracted, contrast >= 4.5 vs surface) | Theme:70-80 | Only on `label` text of a `text` button (as `SectionHeader` "See all", kit/SectionHeader.kt:37). Anywhere else → `on_surface` |

### 1.3 Surface: `style.surface` (4). Elevation is part of the surface, there is no elevation key.

| Token | Kotlin | Source | Shadow reach |
|---|---|---|---|
| `plain` | no modifier; text sits on the ambient field | - | none |
| `glass.thin` | `glassPane(GlassShapes.Card, GlassLevel.Thin)` | Glass:97, :174; used at `ui/screens/HomeScreen.kt:473` | 2 dp |
| `glass` | `glassPane(GlassShapes.Card, GlassLevel.Regular)` | Glass:98, :174; kit/CoverCard.kt:59, kit/ReleaseCard.kt:48 | 6 dp |
| `glass.raised` | `glassPane(GlassShapes.Card, GlassLevel.Thick)` | Glass:99, :174; kit/BannerCard.kt:43, kit/HeroMixCard.kt:39 | 12 dp |

`glassPane` already carries the full material: specular rim + sheen (`glassRim`, Glass:114), outside-only lifted shadow (`glassShadow`, Glass:145), live liquid path when `LocalHazeState` is present, solid path when `GlassPrefs.solid` (Glass:184-194). The renderer adds nothing on top.

### 1.4 Spacing: `style.padding`, `style.gap`, `style.size` (5)

| Token | dp | Native precedent |
|---|---|---|
| `xs` | 4 | `SectionHeader` button vertical padding, kit/SectionHeader.kt:36 |
| `s` | 8 | Mood chip gap `HomeScreen.kt:312`; grid gap `home/HomeSections.kt:275` |
| `m` | 12 | `ArrowRow` item gap `ui/components/ArrowRow.kt:36`; tile caption inset kit/CoverCard.kt:74 |
| `l` | 16 | Card inner padding and card outer inset, kit/BannerCard.kt:41,46 |
| `xl` | 24 | Row/header start inset, `ArrowRow.kt:35`, kit/SectionHeader.kt:22 |

### 1.5 Corner: `style.corner` (4)

| Token | Kotlin | Source | Allowed on |
|---|---|---|---|
| `card` | `GlassShapes.Card` (24 dp) | Glass:84 | root container only (through `surface`) |
| `art` | `RoundedCornerShape(16.dp)` | literal at kit/BannerCard.kt:48, kit/HeroMixCard.kt:44 | `image` inside a card |
| `pill` | `GlassShapes.Pill` | Glass:82 | buttons and chips only (renderer-applied, not settable) |
| `none` | no clip | - | `image` that fills a tile |

### 1.6 Image: `style.size` on `image` (4), `style.aspect` (1)

| Token | dp | Native precedent |
|---|---|---|
| `thumb` | 48 square, corner 8 | `SongLine` art, home/HomeSections.kt:255 |
| `art` | 112 square, corner `art` | kit/BannerCard.kt:48, kit/HeroMixCard.kt:44 |
| `cover` | 148 square | kit/CoverCard.kt:57, kit/ReleaseCard.kt:61 |
| `fill` | container width, `aspect` | - |

YouTube art (`i.ytimg.com/vi/<id>/hqdefault.jpg`, `sddefault.jpg`) is fetched as `mqdefault.jpg`, which is what every native card loads (home/HomeSection.kt:25); the decoder rewrites it, so a layout pays no extra bytes.

`aspect`: `1_1` only. No native card shows 16:9 or 4:3 art (YouTube thumbnails are cropped square everywhere), so §3.6's `16_9` and `4_3` are dropped until a native card uses them.

### 1.7 Layout and controls

`style.align` (3): `start` `center` `end` (Compose `Alignment`). `style.kind` on `button` (2): `pill` → `GlassPillButton` (`ui/components/GlassControls.kt:79`), `text` → `TextButton` + `label` + `accent` + SemiBold (kit/SectionHeader.kt:36-37).

**Total: 6 + 2 + 3 + 4 + 5 + 4 + 4 + 1 + 3 + 2 = 34.**

---

## 2. Node types

Common to every node: colors come from `MaterialTheme` and `isGlassDark()` at draw time, so dark mode needs nothing from the server. All text uses `sp` styles (scales with system font size), `maxLines` is always set with `TextOverflow.Ellipsis`, and no container holding text has a fixed height. Tap targets are the whole card (>= 112 dp) unless noted. A node whose action fails `parseAction` renders but is not clickable (§4 of the design doc).

### 2.1 Data-shaped nodes

| Node | Renders through | Data fields | Style tokens | Size | Image | Text lines | Pressed | Accessibility |
|---|---|---|---|---|---|---|---|---|
| `shelf` | `SectionHeader` (kit/SectionHeader.kt:19) + `ArrowRow` (`ui/components/ArrowRow.kt:33`) for `layout:row`; glass Regular column (as `RankedPane`, home/HomeSections.kt:211) for `layout:list` | `title`, `params.layout`, `params.see_all`/`play_all`, `source` or `children` | none | full width; row padding 24, gap 12 | per child | title 1 | header action: M3 `TextButton` ripple | header action label "See all"/"Play all"; `TextButton` min 48 dp. `grid2` has no generic native grid (`SpeedDialGrid` is `Track`-bound): renders as `row` |
| `tile` | `CoverCard` (kit/CoverCard.kt:41) | `title`, `subtitle?` (empty string if absent), `image` | none | 148 x 148 | full bleed, `Crop`, black 0→85% scrim from y=160 px (kit/CoverCard.kt:73); missing → `ArtImage` note placeholder (kit/ArtImage.kt:34) | title 1, subtitle 1 (white, 78%) | scale 0.97, spring 0.6 / medium (kit/CoverCard.kt:54) + haptic click | merged `contentDescription` "title, subtitle"; `onClickLabel` "Play/Open title" |
| `wide_card` | `ReleaseCard` look (kit/ReleaseCard.kt:37). Needs a plain-field overload; today it takes `SpotifyAlbum` | `title`, `subtitle?`, `image`, `badge?` | none | 148 wide, art 148 square on top, text inset 12/10 | top, `Crop`, no own corner (card clip) | title 1 (`body` SemiBold, `on_surface`), subtitle 1 (`caption`, `muted`) | none (as native) + haptic click | `badge` is **not** a pill: appended to the subtitle as `subtitle · badge`, exactly like ReleaseCard's `artist · date` (kit/ReleaseCard.kt:64). Merged description "title, subtitle, badge". The name is historical: it is a release card, not a wide one. Only valid as a `shelf` child |
| `hero` | `BannerCard` layout (kit/BannerCard.kt:37). `HeroMixCard` is bound to a song list; its static look (112 art, `title.md`, muted line, pill) is the same | `title`, `subtitle?`, `image` (**required**), `button?` | `surface`: `glass.raised` (default) or `glass` | full width, outer inset 16, inner 16 | 112 square, corner `art` | title 2, subtitle 3 | none (as native) | A hero without an image on an allowed host is dropped by the validators (without art it is a thin bar, which is a `banner`); a load failure at draw time still shows the `ArtImage` placeholder. `eyebrow` ignored: natives have none, and an eyebrow over a card is the templated look the owner rejects. Button min 48 dp (GlassControls.kt:90) |
| `banner` | `BannerCard` as is (kit/BannerCard.kt:37) | `title`, `body?`, `image?`, `button?` | none | as `hero` | as `hero` | title 2, body 3 | none | `onClickLabel` = button or title; no action → plain, no button |
| `chip` | Mood chip look (`ui/screens/HomeScreen.kt:304`): `liquidGlass(GlassShapes.Pill, fill = onSurface @ 5%, blur = 2.dp)` | `label` | none | padding 16/9, gap 8, row inset 16 | none | 1 | none + haptic click | Visual height is 38 dp like native; renderer adds `Modifier.minimumInteractiveComponentSize()` so the touch target is 48 dp. No selected state (server cannot know it). Only as `shelf` children with `layout:row` |
| `text_block` | `Text` pair; on `plain` aligned to `SectionHeader` (start 24, end 16); on glass inside the `BannerCard` chain | `title?`, `body` | `surface`: `plain` (default), `glass`; `text` on title: `title.lg` on `plain` (default), `title.md` on `glass` (as BannerCard) | full width | none | title 2, body 6 | none | `heading()` semantics on the title |

### 2.2 Primitives

| Node | Renders through | Data | Style tokens (all optional) | Defaults | Notes |
|---|---|---|---|---|---|
| `box` / `column` / `row` | `Box` / `Column` / `Row` | `children` | `surface` (root only), `padding`, `gap`, `align` | padding `l` when surfaced, else none; gap `s`; `row` align `center` | Root with `surface` gets the card chain in §3.3. A clickable root takes the card's `action` |
| `text` | `Text` | `text` | `text`, `weight`, `color`, `max_lines` (`1`..`6`) | `body`, `muted`, 2 lines | `color:accent` only allowed per §1.2 |
| `image` | `ArtImage` (kit/ArtImage.kt:30), `ContentScale.Crop` | `url`, `alt?` | `size`, `corner` (`art`, `none`), `aspect` | `art`, corner `art` | Host allowlist per §6; failing host → node dropped (no empty box). Decorative (`contentDescription = null`) unless `alt` is set; required when the image is the card's only content |
| `spacer` | `Spacer` | - | `size` | `s` | Width in `row`, height in `column` |
| `button` | `GlassPillButton` (`pill`) or `TextButton` (`text`) | `label`, `action` | `kind` | `pill` | Max one `pill` per card. Label 1 line, <= 3 words. Min 48 dp from both components |

---

## 3. Rules that keep server cards native

### 3.1 What the JSON can never express

| Not allowed | Why it is enforced, not just discouraged |
|---|---|
| Raw colors (hex, rgb, alpha) | `style` values must match `^[a-z0-9_.]{1,32}$` and the closed set; `#` cannot pass the schema |
| Arbitrary dp, sp, px, weights | Only the tokens in §1; numbers in `style` are ignored (except `max_lines` 1..6) |
| Custom fonts, letter spacing, italics, all caps | No key exists |
| Gradients, shadows, blur, borders, opacity | No key exists; the only material is `surface`, which maps to `glassPane` |
| Animations, transitions, timing | No key exists (§4) |
| Overlaid text on images, scrims on primitives | Only `tile` (through `CoverCard`) draws text over art |
| Pills as labels or badges | `pill` corner is renderer-applied to buttons and chips only; `badge` goes into the subtitle line |

### 3.2 Structure limits (renderer checks; violation drops the card and reports `ui_error{kind:"style"}`)

| Rule | Limit |
|---|---|
| Depth of a primitive card | <= 4 levels below the root (design doc §6's 8 is the whole document) |
| Children per container | <= 12; per `shelf` <= 20 |
| Surfaces per card | exactly one, on the root. Glass inside glass doubles the rim and shadow, which is the "off" look. At most one `glass.raised` card in a run of consecutive cards |
| `shelf` children | one type only (all `tile`, all `wide_card` or all `chip`): a child that differs from the first is dropped. Fewer than 2 left drops the shelf |
| Pill buttons per card | <= 1 |
| Images per card | <= 2 |
| Text | at least one `text` node with non-empty content; nothing smaller than `caption` |
| Width | cards are full width (inset 16) or the fixed kit width (148); no `width` key |

### 3.3 How a primitive card gets the glass surface

A root `box`/`column`/`row` with `style.surface` ∈ {`glass.thin`, `glass`, `glass.raised`} is wrapped in exactly BannerCard's chain (kit/BannerCard.kt:40-44):

```kotlin
Modifier.padding(horizontal = 16.dp).fillMaxWidth().glassPane(GlassShapes.Card, level).then(tap)
```

then inner padding (default `l`). Because it is the same modifier, the card follows live liquid vs solid mode, the gravity highlight and both themes with no extra code. A root without `surface` gets `glass` (no free-floating primitive cards on Home). `plain` is only valid on `text_block`.

### 3.4 Fallbacks

Unknown token → node default. Unknown node → skipped. Image missing or blocked → `image` node dropped; for `tile`/`wide_card` the kit placeholder (note icon on `surfaceVariant`). Fewer than 2 valid `shelf` children → shelf dropped (a lone card in a row looks broken). A node that draws nothing (for example `spun_card` outside 5 to 31 December or logged out) takes no space: no item and no spacer in the list.

---

## 4. Motion

None from the server. The only movement a server card has is what Home already gives every item:

| Moment | Existing motion | Source |
|---|---|---|
| Card appears or moves in the feed | `animateItem(fadeInSpec = tween(320), placementSpec = spring(0.85, 300))`, applied by the Home `LazyColumn` to every section including `RemoteCard` | `ui/screens/HomeScreen.kt:273` |
| `tile` pressed | scale 0.97, spring 0.6 / medium | kit/CoverCard.kt:54 |
| Tap / long press | `rememberJukeHaptics().click()` | kit/CoverCard.kt:69 |
| Opening a target screen | nav transitions in `Motion` | `ui/theme/Motion.kt:31` |

Other cards do not get `pressScale` (`ui/theme/Motion.kt:78`) because `BannerCard` and `ReleaseCard` do not use it; adding it would make server cards behave differently from native. Reduced motion: Compose scales `animateItem` and the press spring by the system animator scale; the glass light already stops under it (Glass:437-446). No loops, no shimmer on loaded content.

---

## 5. Example cards

Image URLs and ids are placeholders.

**A. New release shelf of `wide_card`s.** Why it looks native: it is three ReleaseCards in an ArrowRow under a SectionHeader, and the badge rides in the subtitle like the native release date, not as a pill.

```json
{ "type": "shelf", "id": "new_this_week", "title": "New this week", "min_app": 40,
  "params": { "layout": "row" },
  "children": [
    { "type": "wide_card", "action": "juke://album/ALBUM_ID_1",
      "data": { "title": "ALBUM TITLE 1", "subtitle": "ARTIST 1", "badge": "Dec 5", "image": "https://i.scdn.co/image/IMAGE_ID_1" } },
    { "type": "wide_card", "action": "juke://album/ALBUM_ID_2",
      "data": { "title": "ALBUM TITLE 2", "subtitle": "ARTIST 2", "badge": "Single", "image": "https://i.scdn.co/image/IMAGE_ID_2" } },
    { "type": "wide_card", "action": "juke://album/ALBUM_ID_3",
      "data": { "title": "ALBUM TITLE 3", "subtitle": "ARTIST 3", "badge": "Dec 4", "image": "https://i.scdn.co/image/IMAGE_ID_3" } }
  ] }
```

**B. Editorial `text_block` + source-bound shelf.** Why it looks native: plain text on the ambient field at the header inset reads as a section intro, and the shelf below is a stock `tile` row from an existing source.

```json
[
  { "type": "text_block", "id": "monsoon_intro", "min_app": 40,
    "style": { "surface": "plain", "text": "title.lg" },
    "data": { "title": "Rainy evening", "body": "Slower songs from your library and a few you have not played yet." } },
  { "type": "shelf", "id": "monsoon_row", "source": "local_rotation", "title": "Back in rotation", "min_app": 40,
    "params": { "layout": "row", "item": "tile", "see_all": true } }
]
```

**C. Promo built from primitives.** Why it looks native: it reproduces BannerCard's anatomy (raised glass, 112 art at 16 dp corner, bold title, muted body, one pill) using only tokens, so the renderer draws the same modifiers.

```json
{ "type": "row", "id": "jam_promo", "min_app": 40, "action": "juke://screen/library",
  "style": { "surface": "glass.raised", "padding": "l", "gap": "l", "align": "center" },
  "children": [
    { "type": "image", "data": { "url": "https://j.rajeet.in/promo/jam.jpg", "alt": "Two phones playing the same song" },
      "style": { "size": "art", "corner": "art" } },
    { "type": "column", "style": { "gap": "xs" }, "children": [
      { "type": "text", "data": { "text": "Listen together" }, "style": { "text": "title.md", "color": "on_surface", "max_lines": "2" } },
      { "type": "text", "data": { "text": "Start a jam and friends hear what you play." }, "style": { "text": "body", "max_lines": "3" } },
      { "type": "spacer", "style": { "size": "s" } },
      { "type": "button", "data": { "label": "Start a jam" }, "action": "juke://screen/library", "style": { "kind": "pill" } }
    ] }
  ] }
```

---

## 6. Gaps in the current theme and kit

| Gap | Effect on server cards | Fix (product code, not this doc) |
|---|---|---|
| Fallback accent is Material purple (`Purple40`/`Purple80`, `ui/theme/Color.kt:5-11`, Theme:18,37; `LocalGlassAccent` default `0xFF8E7CFF`, Glass:69) | With no art-extracted color, every `pill` button and `accent` label is purple | Neutral or brand fallback accent |
| `ReleaseCard` takes `SpotifyAlbum`, `HeroMixCard` takes `HomeSection.HeroMix` | `wide_card` and `hero` cannot reuse them directly | Plain-field overloads, same body |
| Art corner 16 dp and thumb 8 dp are literals, not `GlassShapes` | Renderer must copy the literal | `GlassShapes.Art` / `Thumb` |
| Mood chips are 38 dp tall | Under 48 dp touch target natively too | Renderer adds touch padding; native should match |
| Header/row inset 24 vs card inset 16 | Server cards inherit the same mixed edge | Native decision; renderer copies it, does not "fix" it |
| `glassPane` live path needs `LocalHazeState` (Glass:182) | Outside Home's scope a card falls back to flat fill + rim | Render `RemoteCard` only inside Home's `LazyColumn` (as §3.6 says) |
