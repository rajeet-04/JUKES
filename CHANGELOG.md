# JUKES - Release Notes

## Changelog

## [3.3.2-stable] - 2026-12-18

Android. Changes since 3.3.1-stable, from 2026-12-07. The backend changes (support replies, memory caps, yt-dlp 2026.12.06, original audio track) ship on the server and need no update.

### Added

- **Help & feedback.** The lightbulb on Home opens one sheet with three tabs: Request a feature, Report a bug and Answers. Answers to your requests are written by hand and arrive in the app, only on the phone that asked. A dot on the lightbulb says there is a new one, and answers stay readable after the server forgets them. "Report a bug" moved here from Settings.
- **Screenshots.** A request or bug report can carry one screenshot. It is private: it never goes on the public GitHub issue and is deleted after 30 days.
- **An invitation to register.** Without an account, JUKES asks every 3 days (never over an update) and says what an account gives you: your library on every phone, and Spun in December. Registered users who have not connected YouTube Music get a second invitation, to connect it for radio that follows their own taste. Both close with "Not now".

### Changed

- **Faster start.** Home's data loads while the first frame draws, the three database queries run in parallel, and the last network feed is painted from a copy on disk. Cold start on the test phone, 10 runs each: first draw 230 to 209 ms, fully drawn 394 to 248 ms.
- **Speed dial.** The 5 most played songs stay and 4 more are drawn from the next 15, new each day. Still one song per artist.
- **Smaller APK.** 133 KB less from audio-only players, and the app no longer carries the extended icon set, Gson or a second HTTP client.
- **Warmup.** The app may ask the server for up to 40 song warmups a minute, up from 20.

### Fixed

- **Wrong song on Trending and radio.** A song could be matched to another song by the same artist of about the same length, so "Jawani Pa" played "Janua Se Jeet Jayi". A match now needs the same title, and artists joined with "&" by YouTube Music count as the same artists Spotify lists.
- **Back from an artist.** Going back to an artist screen reloads that artist instead of showing the last one you opened.
- **Spun reports that did not upload.** The daily listening report is retried inside the same app open, a day the server refuses no longer holds back the days after it, and the app records why an upload failed so it can be traced.

## [3.3.1-stable] - 2026-12-07

Android. Changes since 3.3.0-stable, from 2026-12-05. The backend changes ship on the server and need no update.

### Added

- **Follow artists.** The artist screen is redesigned: a full-bleed photo hero under a transparent top bar, a Follow button, and a name that travels up into the header as you scroll. Home recommends new releases from the artists you follow, and followed artists are backed up with your library.
- **Mix tab actions.** In the player's Mix tab, long-press a song for its menu, swipe right to play it next, or add the whole mix to the queue, next or at the end.
- **Speed dial removal.** Remove a tile from its long-press menu. The next most played song fills the spot, and removals are backed up with your account.
- **Faster search.** The server searches YouTube Music and warms the top hits while Spotify's results are still loading.

### Changed

- **Album and playlist screens.** A full-bleed cover hero, a title that collapses into the header, a compact save-offline control, and track numbers instead of repeated covers on albums.
- **Filter chips.** The selected chip is a solid accent pill with dark bold text. Search chips are 44 dp tall, and "See all" links are neutral so gold marks only the selected filter.
- **Up next.** The queue tools menu sits beside "Save as playlist", and the empty strip above it is gone.
- **Song matching.** Songs are matched through the server instead of a third-party YouTube search, and playback goes by title, not by a stored video id. The Spotsaver fallback uses the same server match.
- **Smaller APK.** The Spun font keeps only the weight the app uses, 50 KB less.

### Fixed

- **Wrong length version.** Malang (Dhoom 3) could play the 5:41 music video instead of the 4:37 song. A longer upload now has to be within 30 s of the song's length, a fan upload that only names the artist in its title within 8 s, and the server retries its search with every artist named when the first list misses the right song. The app checks the length again before it plays a longer pick.
- **Titles with a dash in brackets.** The same-song check no longer rejects them.

## [3.3.0-stable] - 2026-12-05

Android. Changes since 3.2.4-stable, from 2026-11-26.

### Added

- **Spun, your year in listening.** From 5 to 31 December, Home shows a Spun card that opens your year as a story: plays, skips, minutes, active days, longest streak, distinct songs, and your top songs, artists, albums and genres, plus minutes by hour, weekday and source. The current year is marked "so far", and a section with no data shows an empty state. Any card can be shared as an image, signed "Spun by JUKES".
- **A countdown to your number one.** Your #3, #2 and #1 songs each get a card. The song plays muffled until the hook, then the strip names it. Hooks come only from synced lyrics already saved on your phone, so a song with no saved lyrics plays without one. The top five sit on a card of their own.
- **Music behind the story.** Your top song, and the top songs of your top artist, album and genre, play behind their cards, from your own copy if you have one. Otherwise they come from the sources the app already uses.
- **Older installs count.** After a reinstall or a login the app keeps the earlier install IDs and tells the server they are yours, so Spun counts that listening too. The part before your first daily report is estimated and labelled as such.
- **Loudness normalization.** One fixed gain per song, taken from measured loudness (the phone's measurement or the server's), replaces the old moving volume control. It switches exactly at the song boundary and never changes mid-song. Album mode gives songs of one album a shared gain. Song Volume in the player menu adds -6 to +6 dB per song. YouTube's loudness figure turns loud songs down before they have been measured.

### Changed

- **Smaller APK.** The player builds only audio renderers, and the OkHttp public-suffix list and PostHog's unused Session Replay and Surveys code are left out.
- **Player close.** Closing fades the solid backdrop into frosted glass, so the mini player no longer pops in after a solid block.

### Fixed

- **Wrong version of a song.** The backend now gets every credited artist, not only the first, and the video ranking skips instrumental, flute, piano and other alternate versions the request did not ask for. Haule Haule used to come back as the flute version.
- **Album gain on the first song.** A song started from an album page now shares the album's gain from its first note.

## [3.2.4-stable] - 2026-11-26

Android. Changes since 3.2.3-stable, from 2026-11-23.

### Added

- **Mix screen.** "See all" on Home song rows and mixes opens the full list as a Mix screen, and tapping a mix card opens it too.

### Changed

- **Player opens and closes as one motion.** Closing runs the opening animation in reverse at the same speed, and the mini player and backdrop fade with an eased curve instead of a hard edge.
- **Gentler artwork glass.** The glass rim over the player artwork bends less, so the art's corners don't pull in at the end of a swipe.
- **Smaller APK.** 4.28 MB to 4.17 MB. R8 no longer keeps every class in our models, database and network packages whole (the R8 config analyzer's optimization score went from 96.6% to 98.2%). Duplicate license texts, Kotlin builtins metadata and Firebase .proto sources are left out, and native libraries are compressed. The release build uses the AGP 9.3+ `optimization {}` DSL.

### Fixed

- **Player title centred.** The "Lyrics" / "Up next" / "Mix" header title sits in the middle of the screen. It used to shift left because the right side has more buttons than the left.
- **Lyrics sweep.** Word-synced lyrics fill with a soft edge instead of a hard clip, and the glow no longer spills onto the next line.
- **Romanized lyrics keep their timing.** Turning on romanization no longer drops the saved lyrics offset.
- **Home scroll position.** Going back from a detail screen keeps your scroll position. The list only jumps to the top when the mood actually changes.

## [3.2.3-stable] - 2026-11-23

Android and desktop. Changes since 3.2.1-stable, from 2026-11-23.

### Added

- **Listening history for Wrapped.** Each finished local day of listening is reported once to the Wrapped backend, so year-end Wrapped can total it. Listens are timed while the song plays (pauses don't count). Signing out or turning off analytics stops new reports, and deleting an account removes its listens. Wrapped itself is not in the app yet.
- **Landscape player.** The player works in landscape. Rotating no longer changes the song.

### Fixed

- **Background wakeups.** The app no longer wakes the main thread about 9 times a second while it's in the background. The "Play on the other device" check waited for work by re-checking every 0.1 s; it now sleeps until there's something to do, with the same check times as before.

## [3.2.1-stable] - 2026-11-23

Android and desktop. Fixes and optimisations since 3.2.0-stable, from 2026-11-21.

### Added

- **Frosted glass lyrics.** Lyrics are white frosted text. The active line glows white, and word-synced lines fill white as each word plays.
- **Rolling lyric ticker.** The one- or two-line lyrics under the player artwork roll up to the next line instead of swapping in place. The accent line beside them is gone.
- **Glass artwork tile.** The player artwork sits under a clear glass lens with a bright rim, and its shadow is no longer cut off at the sides.
- **Desktop: keep playing from the menu bar.** Closing the window while a song plays hides it and shows a menu bar icon (play/pause, next, previous, open, quit). Closing in silence quits.

### Changed

- **Background waves no longer pin the GPU** ([#41](https://github.com/rajeet-04/JUKES/issues/41)). The waves are drawn outside the glass and at a quarter size. Janky frames while playing went from 56% to about 3%. Glass still tints with the song through a still artwork glow.
- **Glass backs off with heat.** The page behind the glass is rendered once per frame and shared by every glass surface. Glass drops to a lighter quality when the phone warms up or battery saver is on.
- **Lighter player.** Position updates redraw only the seek bar, the time and the lyrics, not the whole player. The screen and waves under the open player stop drawing, and the hidden mini player stops polling.
- **Plain error messages.** Errors read as plain sentences ("Search failed. Try again.") instead of raw exception text with URLs.
- **Desktop: Haze 2.1 liquid glass**, right-click menus, a pointer light and Playing from. The desktop version now follows the Android version.
- **Build.** AGP 9.5.2, Gradle 9.9.1, KSP 2.3.14, Media3 1.11 API updates, and a Kotlin cleanup pass.

### Fixed

- **Download on songs you already have.** Search, artist, playlist and Home menus no longer offer Download for a saved song. Owned songs with slightly different Spotify credits play the saved copy instead of streaming.
- **Full lyrics view position.** The active line rests a third of the way down again instead of two-thirds.
- **Safer upgrades.** Library sync refuses to merge or upload when most of the device's library has vanished since the last sync, so a reset database can't wipe the account. Desktop backs up its database before any version change.
- **Desktop builds again** (database v13 migration, ambient waves, glass API parity).

## [3.2.0-stable] - 2026-11-21

Android and desktop. Changes since 3.1.1-stable, from 2026-11-20.

### Added

- **Endless Home feed.** Home is one scrolling feed: Quick picks as paged glass panels, a 3x3 Speed dial, Forgotten favourites, New releases, Trending songs from YouTube Music's charts and hero "Mixed for you" cards tinted by their own artwork. Three more sections load whenever the list nears its end.
- **Real mood chips on Home.** The chips are YouTube Music's regional Home chips (Relax, Romance, Energize...). Picking one turns Home into that mood, with one section per curated shelf paged endlessly and no repeats. Picking it again returns to For you.
- **Full song menu on Home.** Every song has Play, Play next, Add to queue, Add to playlist, Download, Share, Go to album and a Go to entry per artist. A feed song is matched on Spotify when its menu opens. A feed song with no Spotify match is hidden from Home for the session.
- **One player stage.** The phone player keeps its controls fixed and switches what sits above them between artwork, lyrics, the queue and a Mix view. The artwork shrinks to a header while another view is open, and Back returns to it before closing the player. Scrolling from the square artwork opens an expandable lyrics card.
- **Mix preview.** Opening Mix builds the mix in the background before you start it. The preview skips songs already queued, waiting or recently played. Start mix replaces Up Next with it.
- **Background waves.** Soft waves low on the app background, in the playing song's artwork colours. They swell with the bass, ripple with the treble and punch on each kick drum. They fade out on pause, and they turn off in battery saver, with animations removed, or from the Background waves setting. Battery saver is followed live, so the waves come back when it ends or the charger is plugged in.
- **Artist page.** A featured latest-release card, then side-scrolling Albums and Singles & EPs lanes of bare rounded covers. Releases show Single, EP or Album, the year and the song count. A NEW tag shows for releases from the last 60 days.
- **Download in more menus.** Download is in the long-press and 3-dot menus for Home, playlists, artists, Search results, album tracks and the Library song sheet. Spotify songs go to the download queue, which skips ones already saved.
- **Desktop: lyrics timing adjuster.** The full player's lyrics pane has a Sync button with the same slider as the phone (-/+0.5 s, reset, done). Changes are saved per song.
- **Liquid glass across the app.** Cards, chips, buttons, song menus and the nav bar share one glass style. The player has its own glass stage with a liquid lens that slides between Lyrics, Up next and Mix, stretches with speed, refracts the tab labels and snaps to the nearest tab on drag.
- **Tilt-driven glass highlight.** The highlight follows the gravity sensor, so the light stays up as the phone tilts. It runs only while the app is in front and stays still when animations are off.
- **Recommendations: persistent listening session.** A session lasts until nothing has played for an hour. Songs heard or skipped in a session are held back across new queues and app restarts. Favourites return after a cooldown counted in songs. Every third recommendation is a song you have never heard, when one is available.
- **Power tools: Favourite cooldown.** Replaces "Repeat threshold". Choose 10, 15, 20, 30 or 40 songs (default 20).
- **Playing from.** The player names the list the queue came from ("Playing from Playlist", with its name): a Library playlist, a Spotify playlist, an album, an artist's top tracks or the library. Tapping it opens that list. It shows while the playing song belongs to the list and is kept across app restarts, like the queue.
- **Liquid-glass song menus.** Song menus (long press or 3 dots, in Search, Library and everywhere else) are a floating card of frosted liquid glass that bends the page behind it. Drag down, tap outside or press Back to close.

### Changed

- **Haze 2.1 glass.** Floating glass (nav bar, mini player, top bars) and the nav bubble use Haze 2.1's glass with edge refraction, a specular highlight and a rainbow rim. Desktop stays on Haze 1.2.
- **Solid surfaces on Android 12 and older.** Those versions drew grey bands through the blur, so they always use solid surfaces, and the setting is locked with an explanation.
- **Tab bar lens.** The selected tab sits under a clear liquid lens that bends its icon, with the neon ring on its edge. Dragged, it stretches with the finger's speed, a flick carries it to the tab it heads for, and it gives a little past the end tabs.
- **Clear mini player.** The mini player uses the same clear liquid glass as the nav bar, with no frost.
- **Clear in-flow glass.** Cards and panes use a clear liquid style: no frost, no white wash, no accent tint.
- **Denser glass optics.** Floating glass and the nav bubble bend light like a denser fluid, with stronger edge refraction and a brighter Fresnel edge.
- **Jam listeners get full track details.** A follower takes the full Spotify track by id, so album and artist links work on a phone playing from a room.
- **Playlist and album Play on slow networks.** The first song starts alone and the rest load three at a time in parallel, in order. A newer list or a Jam stops one still loading.
- **Jam prefetch.** Once the playing song is safe, the next three room songs are fetched to disk in parallel, so a song change plays with nothing to re-buffer.
- **Desktop playback.** Prefetch of the next song waits until the current one has 20 seconds buffered (local files start at once). Requests to recover the same missing track now share one fetch instead of starting two.
- **Connect follows the account.** Connect is tied to the account's lifetime, and buffered Jam playback gets priority.
- **Search runs off the main thread.** The library is ranked and results are decoded in the background, so frames keep drawing (and the waves keep moving) during a search.
- **Build.** Kotlin 2.4.21, compileSdk 37 (targetSdk stays 36), Compose 1.12, for Haze 2.1.
- **Recommendations data.** Database version 12 to 13 adds last-play and last-skip columns to the song exposure table. Existing rows start with nothing blocked.

### Fixed

- **Sleep timer crash.** The countdown paused playback from a background thread, which Media3 rejects. It now pauses on the main thread.
- **Duplicate songs in the queue.** Removing one copy of a duplicate song no longer removes the other copy too.
- **Playlist Play.** While a list is playing, its Play button shows Pause and pauses or resumes it instead of restarting it from the first song. This covers the Library playlist card, the library's song list, Spotify playlists, albums and an artist's top tracks.
- **Second playlist import.** Pasting a second playlist link while one is importing shows that link's own progress and Import button.
- **Jam re-seek loop.** A follower no longer seeks every 3 seconds after a song change. It corrects its seek offset in one step and stops hard seeking a song after four missed seeks in a row.
- **Waves in battery saver.** The waves stay off in battery saver and come back when it ends, without a restart.
- **Fewer "Couldn't find" songs on Home.** A Home song's menu looks in your library first, so a song you already have (downloaded or favourited) is found by title and artist. If that fails, it tries the recommender match and then a looser Spotify search. YouTube title extras like "(From ...)" or "Official Video" are ignored, and a music video's longer intro no longer hides the same song by the same artist.
- **Blank sheets.** Song menus and other sheets showed only their handle and title, with a copy of the page over their buttons. Sheets and dialogs with text fields use frosted glass again; song menus use the new in-window liquid glass.
- **Recommendations after a skip.** A song skipped after 30 seconds can't come straight back. Songs in a radio that were played since it was pulled are held back, not queued.

See full release notes: [v3.1.1-stable-RELEASE_NOTES.md](docs/v3.1.1-stable-RELEASE_NOTES.md)

## [3.1.1-stable] - 2026-11-16

Android only; the desktop apps stay on 3.1.0.

### Fixed

- Resuming from the notification after a pause in the background no longer crashes the app. Playback also stays resumable for 10 minutes after a pause.
- No sound with Battery Saver Playback on phones that report audio offload but don't play it (seen on iQOO/vivo): JUKE now checks before offloading and switches back to normal output by itself if an offloaded song doesn't progress.
- The current lyric line under the artwork was missing on some screen sizes.
- The notification / lock screen media card showed a blank artwork on vivo and iQOO phones.
- The notification's favourite and download icons are the same size as previous/play/next.
- Lyrics that arrive without timings in the synced field are shown as plain lyrics instead of nothing.
- Romanized Urdu: میں is written "main" or "mein" according to the line's Hindi.

### Changed

- Media3 (the playback library) updated from 1.5.0 to 1.11.1.

See full release notes: [v3.1.1-stable-RELEASE_NOTES.md](docs/v3.1.1-stable-RELEASE_NOTES.md)

## [3.1.0-stable] - 2026-11-12

### Added

- **Word-by-word lyrics.** Songs with word timings on LRCLIB are sung word by word: the current line fills in as each word is sung. Works in the full lyrics view (phone and desktop), the phone mini player, and the line under the artwork.
- Lyrics come from the JUKES server first, which also finds timed lyrics from YouTube when LRCLIB has none, then from LRCLIB directly.
- Romanized Punjabi (Gurmukhi) is written the way people type it ("Socha tere baare"), not in academic transliteration.
- Romanized Urdu gets its short vowels back ("dukan", "mumkin", "mujhe" instead of "dakan", "mamkan", "majhe"). Saved Urdu romanizations are redone once.

### Changed

- Phone lyrics card: darker, even backdrop so every line is readable; lines already sung sit further back than the ones to come; lyrics no longer run under the sync and close buttons.
- Opening and closing the lyrics on the phone resizes the card in one motion.
- A song saved with plain lyrics only is checked again for timed lyrics once per app run.

### Fixed

- "Looking for lyrics..." no longer stays on screen forever on desktop; "Refresh lyrics" uses the new lookup.
- Dragging the phone player closed with lyrics open no longer leaves the artwork floating over the lyrics.
- Changing songs while paused (swiping the artwork, next/previous, picking from the queue) shows 0:00 right away instead of the last song's time.
- macOS Now Playing shows the JUKE icon instead of a generic one.

See full release notes: [v3.1.0-stable-RELEASE_NOTES.md](docs/v3.1.0-stable-RELEASE_NOTES.md)

## [2.7.0-beta] - 2026-10-21

### Added

- **Jam.** Start a listening room from the Home header and invite people with a 6-character code or a link (`https://j.rajeet.in/j/<code>`). No account needed.
  - Everyone hears the same song at the same time on their own phone, kept in sync automatically.
  - Everyone has equal controls and edits one shared queue. The host (longest-connected member) hands over automatically when they leave.
  - "Start with what I'm playing" seeds the room from your queue.
  - Play, Play next, Add to queue and Mix from Search, Library, Home and the player go to the room; the player, mini player and notification controls drive it too.
  - A host-run radio keeps the queue topped up; playing a new song or tapping Mix refreshes it.
  - Songs your phone has no Spotify id for are matched on Spotify so friends can play them; the next songs are prepared ahead of time.
  - The app rejoins your Jam when reopened or after a dropped connection.
  - Leaving a Jam keeps the songs that were coming up as your own queue.
- **Share a playlist by link.** Library > playlist menu > Share link creates `https://j.rajeet.in/p/<id>`; opening it in JUKES offers to save the playlist. No login needed.
- **Report a bug.** Settings > Report a bug sends your description, app info and (optionally) recent logs; it is filed as a GitHub issue and you get the issue number back. Tokens and emails are removed from logs, and logs are kept private.
- Analytics: one anonymous id per install, real value types, accurate event times, and new events for song completed/skipped, Jam, sharing, screens, playlists, queue edits and the sleep timer.

### Changed

- Analytics now use the PostHog SDK's own offline queue instead of a hand-rolled one; numbers are sent as numbers and events carry the time they happened.

### Fixed

- Home header: the Jam and Settings buttons no longer overlap.

See full release notes: [v2.7.0-beta-RELEASE_NOTES.md](docs/v2.7.0-beta-RELEASE_NOTES.md)

## [2.6.0-beta] - 2026-10-20

### Added

- Recommendations now match YouTube Music: the radio is seeded with the song's album-track (audio) upload, not a stored music-video id (about 36 of 50 picks in common instead of 16). The backend does the same.
- Personalised radio from a connected YouTube Music account (Settings toggle: personalised backend radio first, or anonymous direct radio first).
- Android Auto: list-style browse (Recently Played, Favorites, Downloaded), voice and search playback, resume on reconnect, and cover art.
- Playlists: "Custom order" sort with drag-to-reorder; the order is saved per playlist and kept across restarts.
- Queue: dragging a song slides the other rows aside to make room; the queue changes once on drop.
- Albums: Play, Shuffle, Play next and Add to queue (queueing places the songs saved offline).
- Home: press and hold any card or row for Play, Play next and Add to queue (album cards: Open album, Play, Shuffle).
- Player: with synced lyrics, the artwork rides up and the current lyric line shows under it (tap opens the full lyrics).

### Changed

- Spotify credentials moved off the device into a Cloudflare Worker (token cached in KV); builds need `SPOTIFY_TOKEN_KEY` instead of the client id and secret.
- Lyrics are fetched from `lrclib.net` directly; the shared worker was rate-limited and has been removed (older builds lose lyrics).

### Fixed

- Search no longer fails when Spotify returns a playlist with a missing owner.
- Restarting the app no longer fetches recommendations when the restored queue is already full.
- Synced lyrics keep the active line at its reading position; unsynced lyrics are left-aligned, larger and remember their scroll position per song; inline word timestamps no longer show in lyric lines.
- The search field no longer takes focus or shows the keyboard while the full player is open.
- Playlists no longer get the same song twice, existing repeats are cleaned up once (database v12), and reordering a playlist with repeats no longer crashes.

See full release notes: [v2.6.0-beta-RELEASE_NOTES.md](docs/v2.6.0-beta-RELEASE_NOTES.md)

## [2.5.1-beta] - 2026-10-12

### Fixed

- Playback no longer pauses and stutters about 3 seconds into every song: the delayed notification-artwork refresh replaced the playing item and seeked, which flushed the audio buffer. It now does nothing when the artwork and text are already right, and only seeks if a replace really reset the position.
- The notification and lock-screen artwork and title now follow track changes while the app is in the background or the screen is off. Updates were skipped whenever the app wasn't in the foreground, so they only refreshed once playback paused (seen on an OriginOS phone).

See full release notes: [v2.5.1-beta-RELEASE_NOTES.md](docs/v2.5.1-beta-RELEASE_NOTES.md)

## [2.5.0-beta] - 2026-10-12

### Added

- Save the queue as a playlist from the "Save as playlist" button in Up Next or the player's ⋮ menu: name it (suggested "<first song> Mix"), and optionally bring the greyed waiting songs, which are matched on Spotify and download in the background like a playlist import.
- Playlists made in the app get cover art from their songs when they have none: one song fills it, two split it, three are one large plus two stacked, four make a 2x2 mosaic; an empty playlist gets a tinted tile with a note instead of a blank square.
- Up Next shows the whole YouTube Music radio at once. Songs not fetched yet are greyed (desaturated artwork, dimmed text) and colour up as they become ready; tapping one fetches it right away and plays it (the waiting songs above it are skipped, as in any queue).
- Swipe right on a queued song to play a copy next while the original keeps its place. A waiting song swiped right is fetched first and held greyed as "Plays next"; if the current song ends before it is ready, playback continues with ready songs and the pick slots in after whatever is playing once it loads.
- New app icon, fully vector: a black J-note over a grey vinyl record on white, with a monochrome layer for Android 13 themed icons. The PNG/WebP launcher bitmaps are gone; `app/src/main/ic_launcher-playstore.svg` is the master.
- Neon edge on the selected Home / Search / Library tab, in the open tab bar and in the folded button beside the mini player: a rim of light in the album accent, a soft bloom and a glowing icon; it flares while the selection slides between tabs.

### Changed

- The mini player and the full player are now one surface: opening grows the glass bar into the full-screen player and minimising shrinks it back into the bar (container transform with shared artwork), instead of a black sheet sliding over the bar. Motion uses a critically damped spring, and a swipe-down hands its release velocity to the settle. The header, title row, progress bar, controls and bottom actions arrive in stages and leave in reverse. Honors Remove animations.
- One motion language across the app: screens no longer use Navigation's default 700 ms fade. Switching Home / Search / Library is a quick fade-through, and opening a detail screen (album, artist, playlist, settings) slides in on a critically damped spring and slides back out on Back. Track rows and cards settle slightly in on press and spring back (`ui/theme/Motion.kt`).
- The mini player stays visible on the Settings pages (including Power tools and Purge) so you can see and control what's playing while adjusting the equalizer or volume; the tab bar stays hidden there, and the settings sub-pages no longer show it either.
- Smoother lyrics: they fade in over the artwork instead of popping, the active line eases between emphasis states without re-wrapping the text or bouncing, the list glides to the next line on a spring, and switching between synced, loading and plain lyrics crossfades.
- Recommendations follow the playing song's YouTube Music radio in its own order. One radio at a time; the next starts only when it runs out, seeded from the last queued song. Songs heard, skipped or shown a lot lately wait at the end. The weighted random mix of several radios is gone.
- Only the songs about to play are fetched: the Recommendation Queue setting (5–15) is how many load ahead, and each one joins the player as soon as it (and the ones before it) is ready instead of after the whole batch. This also cuts load on the backend.
- Up Next rows are flat Library-style rows with hairline separators, and swiping uses the same glass reveal as Library and Search.
- Song identity reads brackets instead of cutting them: upload labels (Official Video, Lyrics, HD, From "Movie", Remastered, a year) are ignored, versions (Remix, Live, Acoustic, Slowed, Female Version, Lo-fi...) count as different songs, and credits (feat., with) plus alternate titles are decided by length, so "Pal Pal" and the longer "Pal Pal (with Talwiinder)" are two songs. Spotify's " - Female Version" matches YouTube's "(Female Version)", "A&B" artist lists match "A, B", and Spotify matching penalises a different version (`network/SongTitle.kt`).

### Fixed

- Downloading a streamed song no longer resets its favourite, play count or last played: the download kept the stats of the queue's (older) copy of the song instead of the stored ones.
- "Fetch from another source" now really swaps in the new audio and starts it from 0:00; the player used to keep playing what it had open because the new file has the same path.
- Glass sheet headers (Up Next's back, title and menu) were nearly invisible: sheets now set their own text colour instead of inheriting the player's tint.
- Recommended songs no longer repeat in blocks or get queued twice: the player queue is extended only with the songs the engine just fetched (it used to re-append every song it had queued this session that the player lacked, e.g. after Clear played or while a previous add was still in flight), and the player skips IDs it already holds.
- Reordering the queue or reopening the app no longer restarts the recommendation session and forgets what was already played; auto-advanced songs now count as played.
- A YouTube radio that doesn't start with its seed song (an unrelated generic list YouTube sometimes returns) is ignored instead of filling the queue with off-topic songs.
- Library snackbars (removal, undo, "will play next") and the selection bar sit directly above the player chrome and follow it as it folds into the merged player, instead of floating above a gap.

- Downloading a song within its first few seconds no longer restarts it from 0:00; the delayed notification-artwork refresh keeps the current source and playback position.
- Opening the app while a later song is playing no longer briefly shows (and then switches to) another song; the UI queue sync now follows the player's live index.
- Starting a mix, enqueueing a whole playlist or clearing the queue no longer causes a blink/delay in the player; cache eviction and media-item file checks run on a background thread.

See full release notes: [v2.5.0-beta-RELEASE_NOTES.md](docs/v2.5.0-beta-RELEASE_NOTES.md)

## [2.4.2-beta] - 2026-10-09

### Added

- Weighted cross-session variety for recommendations: decaying play/skip/recommended exposure per song (DB v11) so the same seed no longer yields the same radio picks every session.
- Progressive playback, on by default (switch in Audio settings): start on the backend's HLS stream while the song downloads.
- Spotify and YouTube / YouTube Music links open in JUKES from the share sheet and as tapped links, including `spotify.link` short links.
- Manual "Check for updates" button in Audio settings (bypasses the 6-hour and "Not now" throttles).
- Faster cold start: baseline and startup profile, background warm-up of the HTTP client, database and stream cache.

### Fixed

- Evicted or cache-cleared stream and download audio is re-downloaded ahead of playback and on ENOENT instead of being skipped.
- The Spotify token response is no longer written to logcat.
- Queue restore no longer blocks on the network; unplayable tracks are dropped and stale `localUri` values are cleared.

See full release notes: [v2.4.2-beta-RELEASE_NOTES.md](docs/v2.4.2-beta-RELEASE_NOTES.md)

## [2.4.1-beta] - 2026-10-07

### Added

- Home discovery feed (new releases from your artists, history-based picks) with per-section skeletons, offline notice and auto-reload.
- Flat Library and Search with glass swipe reveals, offline album saving, JukeIcons icon set.
- Update sheet with live download progress and a smarter GitHub check.
- Softer haptic feel with a tab-change tap and a long buzz for delete.

### Changed

- Recommendations use YouTube Music directly first, the shared backend only as fallback.
- Smaller release APK: ARM-only (arm64-v8a, armeabi-v7a), unused libraries removed, tighter R8 shrinking.

See full release notes: [v2.4.1-beta-RELEASE_NOTES.md](docs/v2.4.1-beta-RELEASE_NOTES.md)

## [2.3.5-beta] - 2026-10-04

### Added

- Power Tools (locked until the version line is tapped 7 times): preferred audio source, repeat threshold, mini-player gestures, diagnostics and JSON export.
- Queue tools (shuffle upcoming, sort A–Z, clear played, save as playlist) and a Search tab re-tap that selects the query.

### Fixed

- Player backdrop reaches the bottom edge; Power Tools list scrolls.
- 30-second previews and wrong-length audio are rejected: fetched length is verified against Spotify and the source is switched and remembered.

See full release notes: [v2.3.5-beta-RELEASE_NOTES.md](docs/v2.3.5-beta-RELEASE_NOTES.md)

## [2.3.4-beta] - 2026-10-04

### Added

- Liquid glass UI revamp with redesigned player, search, and library screens; reserve-based recommendations.
- In-pipeline volume/bass boost with stable volume AGC, edge-only skip silence, playback speed, and queue status.
- Call handling via audio focus and a shared audio controller.
- Resumable Spotify playlist imports that survive app close and network loss.
- Repeat-aware recommendations (daily plays), reseeding from recent songs when a radio runs dry, and offline recommendations scored from play statistics.

### Fixed

- Forward seeking while a track is still streaming now switches to the completed local file at the requested position.
- Crashes opening Search and during playback with idle audio processors; tab navigation returns to the tab root.

See full release notes: [v2.3.4-beta-RELEASE_NOTES.md](docs/v2.3.4-beta-RELEASE_NOTES.md)

## [2.3.2-beta] - 2026-04-27

### Added

- Three-stage lyrics fallback chain: LRCLib primary lookup with YouTube Music lyrics and YouTube captions fallbacks.
- Search UX upgrade with YouTube Music autocomplete, debounced typing suggestions, and submit-only full Spotify metadata searches.
- Search tab multi-tap behavior in `MainActivity` (single tap navigate, double tap reset-and-focus, triple tap focus-without-clear).
- Mini-player lyrics intelligence: music-symbol filtering and adaptive gap threshold fallback.

### Fixed

- Spotmate queue responses (`queued`/`processing`) now trigger typed queue handling instead of hard-failing convert requests.
- Playback/download resilience improved through immediate provider fallback and deferred Spotmate task polling recovery.
- Search keyboard handling refined with scroll-to-dismiss and reliable delayed focus triggers.

See full release notes: [v2.3.2-beta-RELEASE_NOTES.md](v2.3.2-beta-RELEASE_NOTES.md)

## [2.3.1-beta] - 2026-04-15

### Added

- Ensemble Recommendation Engine improvements (robust seed pool, parallel network intersections, offline fallback scoring).
- Streaming playback & download resilience (seamless stream promotion, optimized source routing, async lyrics and YouTube ID hydration).
- UI & UX polish: bottom action pill, mini-player redesign, animated play/pause transition, Material 3 player menu refresh, Search/Home/AudioSettings M3 updates.
- Haptics engine upgrade with semantic haptics and `VIBRATE` permission.

### Fixed

- Queue race condition and duplication resolved via atomic `replaceMediaItem()` swaps.
- LRU streaming stability fixes (eviction protection, redundant download prevention).
- Duplicate stream request avoidance and related stability improvements.

See full release notes: [v2.3.1-beta-RELEASE_NOTES.md](v2.3.1-beta-RELEASE_NOTES.md)

## [2.3.0-beta] - 2026-04-12
 
### Added
 
- **LRU Streaming Cache**: Implemented a 15-file LRU disk cache for streaming playback. Temporary stream files are automatically evicted as the limit is reached, optimizing storage usage.
- **Dual Download Sources**: Integrated "Gamepvz" as a secondary download source alongside "Spotmate". Includes load-balanced source selection and automatic fallback on errors or duration mismatches.
- **Stream/DB Decoupling**: Streaming tracks are no longer persisted to the database by default, keeping the user's library clean and focused on permanent downloads.
 
### Fixed
 
- **Lyrics Auto-Scroll**: Fixed a bug where synced lyrics wouldn't scroll to the active line when toggled on during paused playback.
- **Library Bloat**: Updated library queries to filter out streaming tracks, ensuring an organized view across the app.
- **Startup Cleanup**: Added a background process to purge legacy stale stream entries from the persistent database.
 
### See full release notes
 
[v2.3.0-beta-RELEASE_NOTES.md](v2.3.0-beta-RELEASE_NOTES.md)
 
---

## [2.2.0-beta] - 2026-03-18

### Added

- **Stream Playback Caching**: Integrated ExoPlayer `SimpleCache` with a 256MB LRU disk cache. Seeking back to already-buffered parts of a stream is now instant and doesn't require re-fetching from the network.
- **Artist Blacklist UI**:
  - Added "Blacklist Artist" option to the Player Screen more options menu.
  - Added a dedicated Blacklist toggle button on the Artist Detail screen.
  - Added a "Blacklisted Artists" management section in Audio Settings.

### Fixed

- **Radio Mode Pause**: Optimized `startRadio` to surgically trim the playback queue using `removeMediaItem` instead of resetting the entire player. This prevents the noticeable audio drop when starting radio mode.
- **Foreground Service Crash**: Added robust exception handling for `ForegroundServiceStartNotAllowedException` when the app is in the background on Android 12+.
- **Shuffle Logic**: Fixed a bug where the shuffle toggle failed to correctly update the playback queue or track sequencing.
- **Search Screen Crash**: Resolved `IllegalArgumentException` in the search results list caused by duplicate keys in `LazyColumn`.
- **Stream Seek Crash**: Fixed `MalformedURLException` (no protocol) when playing local files through the new `CacheDataSource` by using `DefaultDataSource` as the upstream factory.

### See full release notes

[v2.2.0-beta-RELEASE_NOTES.md](v2.2.0-beta-RELEASE_NOTES.md)

---

## [2.1.1-beta] - 2026-03-03

### Fixed

- Swipe-to-Add-Next firing multiple times per gesture
- Player pausing/freezing on 403 HTTP error

### See full release notes

[v2.1.1-beta-RELEASE_NOTES.md](v2.1.1-beta-RELEASE_NOTES.md)

---

## [2.1.0-beta] - 2026-03-02

### Added

- **Secure API Key via Cloudflare KV**: Spotdown API key is no longer bundled in the APK. Fetched at runtime from a Cloudflare Worker backed by KV storage. Key can be rotated without an app update.
- **Referer Header for Spotdown**: All Spotdown download/check requests now include `Referer: https://spotdown.org/` as required by the API.
- **Automatic Download Fallback**: Spotdown ↔ Spotmate auto-fallback on any error or duration mismatch exceeding 10%. Silent, no user action required.
- **Emergency Update Dialogs**: Update checker now distinguishes emergency (`hotfix`/`critical`/`emergency` tags) from normal updates — red themed, non-dismissible for emergencies.
- **Scrollable Update Changelog**: Release notes inside the update dialog are now fully scrollable.
- **Fully Responsive Player Screen**: `BoxWithConstraints` used to scale all player elements (artwork, icons, spacers, typography) based on 3 device height breakpoints — compact, normal, and large/tablet.
- **HomeScreen Settings Button Fix**: `Modifier.weight(1f)` on greeting column prevents the settings button from being pushed off-screen by long greetings.

### Fixed

- Spotdown API 403 due to missing Referer and API key headers
- Download silently failing when Spotdown rejected request
- Duration mismatch not triggering download source fallback
- Update dialog text unreadable on dynamic dark/light themes
- Emergency updates dismissible (should be forced)
- Player album art overflowing into controls on small-screen phones
- Lyrics close button displaced due to wrong `statusBarsPadding` in clipped lyrics frame
- Player controls using fixed sizes regardless of device screen size

### See full release notes

[v2.1.0-beta-RELEASE_NOTES.md](v2.1.0-beta-RELEASE_NOTES.md)

---

## [2.0.0-stable] - 2026-02-20

### Overview

**First Major Stable Release** - JUKE v2.0.0-stable consolidates all features from v1.0.0 through v1.0.8-beta into a production-ready, battle-tested music streaming application.

### Status: Production Ready

- ✅ Proven stability through 8 beta releases
- ✅ Zero breaking changes from v1.0.x
- ✅ Seamless upgrade path for all users
- ✅ Complete feature parity with v1.0.8-beta

### Key Achievements

- **50+ Features**: Comprehensive music streaming platform
- **4 API Integrations**: Spotify, YouTube Music, Spotdown, LRCLib
- **Zero Crashes**: < 0.1% crash rate from beta testing
- **Professional Audio**: 10-band equalizer, volume booster, sleep timer
- **Offline-First**: Download and keep music forever
- **Beautiful UI**: Material Design 3 with glassmorphism

---

## [1.0.8-beta] - 2026-02-18

### See full release notes

[release-v1.0.8-beta.md](release-v1.0.8-beta.md)

---

## [1.0.7-beta] - 2026-02-15

### Added

- **Purge Redundant Tracks**: New storage cleanup feature in Audio Settings. Identifies and deletes unused songs based on: low play count (< 5 plays, > 14 days old), never-played downloads (> 30 days), short audio (< 60s), and incomplete metadata. Excludes Favorites and playlisted tracks. Shows estimated storage savings with multi-select deletion.
- **Radio Mode**: One-tap radio button on the Player Screen. Resets the current queue to only the playing song, clears recommendation history, and fetches fresh recommendations based on the current track for an infinite, discovery-driven listening session.
- **Repeat Mode**: Added Repeat One, Repeat All, and Repeat Off modes. Cycle through modes via a new Repeat button in the player controls next to the Next button.
- **Notification Favorites**: Added a Heart (Favorite) toggle button to the media notification. Tapping it toggles the current track's favorite status in real-time with filled/border heart icon updates.
- **Shuffle Button in Player Controls**: Shuffle toggle now available directly in the player controls for easier access.

### Fixed

- **Shuffle Queue Premature End**: Fixed critical bug where shuffle mode would stop playing after ~14 tracks. Root cause was `player.replaceMediaItem()` in `onMediaItemTransition` which reset ExoPlayer's internal shuffle order/seed. Removed the offending call; metadata is now correctly set when tracks are initially added to the queue.
- **Spotdown API Key Requirement**: Updated `SpotifyApi` to include the required `x-api-key` header for `checkDirectDownload` and `downloadSong` requests. Added `SpotdownCheckResponse` data class for structured error handling. Prevents `Unexpected JSON token` parsing failures.
- **Spotdown Error Handling**: Implemented robust JSON parsing error handling and network exception catching in `SpotifyApi` to gracefully handle API failures and fall through to Spotmate.
- **Shuffle Recommendation Trigger**: Fixed recommendations triggering prematurely during shuffle play. Added `getRemainingTracksCount()` to `PlaybackManager` which traverses ExoPlayer's timeline using `getNextWindowIndex` to accurately count remaining songs in the shuffle order instead of relying on the linear queue index.

---

## [1.0.6-beta] - 2026-01-08

### Added

- **Local Audio Import**: Seamlessly import audio files from device storage. Copied to internal storage `imported_music/` with cover art extraction.
- **Batch Operations**: Multi-select songs in Library to "Add to Queue", "Play Next", or "Add to Playlist".
- **Playlist Management**: Added "Add to Queue" for entire playlists and inline "Rename" functionality.
- **Library UI Refinements**: Updated Library header to display active playlist name and integrated quick action buttons.
- **Player Visuals**: Solid black background for tracks with missing album art.
- **Audio Settings**: Added "Skip Silence" option to skip silent parts at start/end of tracks.

### Fixed

- **Queue Synchronization**: Fixed critical bug where deleting the playing track desynchronized the UI. `MusicViewModel` now observes `queueFlow` for real-time updates.
- **LRCLib Source**: Updated lyrics API endpoint to `https://lrclib.meek.workers.dev` for improved reliability.
- **Batch Deletion**: Optimized deletion logic to use batch database operations.
- **Compilation**: Fixed `PlayerScreen` crash by updating `AddToPlaylistDialog` signature.
- **Queue Duplication**: Implemented intelligent deduplication logic—new tracks are added and duplicates are moved to the end while excluding the currently playing song.
- **Playback Continuity**: Fixed playback restarts and random skips when updating queue structure by precisely maintaining current position and calculating shifted indices.

---

## [1.0.5-beta] - January 2026 (Emergency Release)

> ⚠️ **Emergency Release**: Critical fixes for queue, player, and lyrics issues.

### Added

- **Spotify Region Selector**: New option in Audio Settings to choose your Spotify market region (ISO 3166-1 alpha-2). Includes 20 popular markets (IN, US, GB, PK, NP, BD, LK, etc.) with a searchable dialog. All Spotify API searches now use the selected region for personalized results.
- **Instant Playback with Concurrent Lyrics**: Songs now start playing immediately via streaming while downloading in the background. Lyrics are fetched concurrently and appear within 1-2 seconds of playback start.
- **Queue Persistence for Streaming**: Streaming tracks are now saved to the database immediately, allowing queue restoration across app restarts. When downloads complete, the same track record is updated with the local file path.
- **Deleted Track Safety**: Critical safety features to prevent crashes when tracks are deleted:
  - Deleted tracks are automatically removed from the playback queue
  - If a deleted track is playing, playback automatically skips to the next song
  - File-not-found errors gracefully skip to next track instead of crashing
- **Play Statistics Preservation**: Play count and last played time are now preserved when streaming tracks are downloaded, maintaining accurate listening history.
- **Create Playlist from Player**: Added "Create Playlist" option to the "Add to Playlist" dialog on both Player Screen and Library Screen for quick playlist creation.
- **Improved Delete UX**: When deleting multiple tracks rapidly, pending deletes are now committed immediately before starting a new countdown, allowing true one-swipe deletion.
- **Player Screen Swipe Gestures**: Swipe left/right on the album art to skip to next/previous track.
- **Swipe-to-Open Queue**: Swipe up from the Player Screen bottom controls to open the queue.
- **Refresh Lyrics**: Added "Refresh Lyrics" option to the player 3-dots menu to re-fetch lyrics from LRCLib.
- **Smart Lyrics Fallback**: If primary lyrics search fails for multi-artist tracks, the app now retries with each artist individually (5% duration tolerance for strict matching).
- **Add to Playlist on Player**: Added a "+" button on the Player Screen to manage playlist membership for the current track.
- **Spotmate Fallback**: Added Spotmate as a secondary download source if Spotdown fails, with CSRF token handling.
- **Search Screen Redesign**: Premium redesign with glassmorphic search bar, filter chips (All, Tracks, Artists, Playlists, Albums), and frosted glass track cards. Enhanced empty states and polished result list.
- **Save Playlist Offline**: Added "Save Playlist Offline" button to Playlist Detail screens to download all tracks with progress indicator.

### Fixed

- **Refined Lyrics Selection**: Improved lyrics selection logic to prioritize synced lyrics and tie-break equal scores using duration proximity. This ensures the most accurate version (e.g., standard vs. extended/lo-fi) is selected.
- **Queue Synchronization Fix**: Fixed UI desynchronization when duplicate tracks exist in the queue. The player now uses the exact queue index for state updates instead of `indexOfFirst`, ensuring correct track highlighting.
- **Rapid Skip Race Condition**: Fixed a race condition where quickly skipping tracks caused metadata updates to overwrite the wrong track's info. The player now validates the current track before applying delayed updates.

## [Beta-Released]

### Added

- **Multi-Selection Bulk Delete**: Long-press any track to enter selection mode; features "Select All", batched deletion, and haptic feedback.
- **Enhanced Haptics**: Integrated tactile feedback for track selection, long-press gestures, and destructive confirmations.
- **Undo Timeout Update**: Increased deletion undo window from 3 seconds to 5 seconds for better recoverability.
- **Service Termination Lifecycle**: Application now explicitly stops playback and terminates background service when swiped away from recents.
- **Spotify Navigation Integration**:
  - Clickable artist names in Player Screen with a selection dialog for multi-artist tracks.
  - "Go to Album" and "Share Track" options added to the player context menu.
- **AI & OCR Modules**:
  - Integrated OpenRouter Gemma 3 model for image processing.
  - Local Image-to-Text extraction using Ollama and DeepSeek model.
  - On-device offline OCR using Google ML Kit with CameraX and Text-to-Speech support.
- **Playlist Deletion**: Added option to delete playlists via a context menu on playlist chips.
- **Robust Artist Matching**: Improved duplicate detection for playlist imports and smart downloads (handles multi-artists/case variations).
- **Library Screen Rework**: New UI layout with 70% search field and 10% sort button; includes persistent sort order and shuffle/play controls.
- **Tap-to-Seek**: Added tap gesture to seek bar for instant position changes.
- **Audio Focus Handling**: Music now pauses for other apps and auto-resumes correctly.

### Fixed

- **Samsung Media Notification Sync**: Fixed issue on Samsung devices where playback controls disappeared. Synchronized Notification IDs between manual `startForeground` and Media3 `DefaultMediaNotificationProvider` (ID 1).
- **Playlist Sync**: Fixed `track_count` desynchronization when tracks are deleted from the library.
- **UI Crash (Duplicate Keys)**: Fixed `IllegalArgumentException` in playlist `LazyColumn` by implementing a unique key strategy for duplicate tracks.
- **Background Resume Crash**: Resolved `ForegroundServiceStartNotAllowedException` when resuming playback from background on Android 12+.
- **Library UI**: Fixed Sort button height alignment with search field.
- **Queue Shuffle Logic**: Queue now correctly respects shuffle state when adding tracks.
- **Duplicate Download Bug**: Fixed race condition and cross-path duplication issues when adding songs to the download queue via different methods (swipe vs. click).
- **Lyrics Persistence Bug**: Refreshed lyrics now persist correctly when navigating between queue tracks.
- **Notification Thumbnail Repaint**: Added 500ms delay to notification metadata update to force thumbnail refresh on track change.

### Performance & Build

- **Queue Recommendation Reliability**: Fixed critical issue where recommendations stopped generating after prolonged use or app restart.
  - Implemented proper lifecycle reset for `QueueManager` to prevent "zombie" instance state.
- **ProGuard Optimization**: Updated rules to safely strip logging for battery saving while preserving critical data models and Room database classes.

## [1.0.1-beta_2] - December 2025

This release brings significant UI/UX improvements, enhanced queue management, and several bug fixes for a more polished music experience.

---

## ✨ New Features

### Playlist Management

- **Create Playlists**: Create custom playlists directly from the Library screen via the "New" chip button.
- **Add/Remove Tracks**: Easily add tracks to playlists using the **+** icon, or remove them with the **-** icon when viewing a playlist.
- **Context-Aware Dialog**: The "Add to Playlist" dialog now shows which playlists a track is already in and allows removing from those playlists directly.
- **Shuffle Play**: Shuffle any list of tracks (All Tracks, Favorites, or a specific Playlist) with a single tap from the Library header.

### Smart Recommendation System

- **Intelligent Queue Generation**: Automatic recommendations based on currently playing tracks using YouTube Music API integration.
- **Spotify Validation**: All recommendations are validated against Spotify to ensure high-quality matches (70% minimum confidence).
- **Background Downloads**: Concurrent download management with pre-buffering of next 2 songs for seamless playback.
- **Infinite Queue**: Automatic queue replenishment when songs drop to ≤2 remaining.
- **Spam Filtering**: Automatic filtering of remixes, covers, karaoke, and low-quality variants.
- See [RECOMMENDATION_SYSTEM.md](RECOMMENDATION_SYSTEM.md) for comprehensive documentation and [QUICK_START_RECOMMENDATIONS.md](QUICK_START_RECOMMENDATIONS.md) for integration guide.

### Enhanced Artist Matching

- **Multi-Artist Parsing**: Intelligent parsing of artist strings to handle collaborations and featured artists.
- **Order-Independent Matching**: Artist order no longer affects recommendation matching (e.g., "Drake, The Weeknd" matches "The Weeknd, Drake").
- **Flexible Similarity Scoring**: Uses Levenshtein distance for name matching with >60% threshold for valid matches.
- **Weighting System**: 70% average artist similarity + 30% matched artist ratio for balanced scoring.
- **Confidence Boosts**: Contextual confidence boosts based on artist match quality (0.05 to 0.15).
- See [ARTIST_MATCHING_ENHANCEMENT.md](ARTIST_MATCHING_ENHANCEMENT.md) for technical details and [ARTIST_MATCHING_QUICK_REFERENCE.md](ARTIST_MATCHING_QUICK_REFERENCE.md) for quick reference.

### App Update Checker

- **Automatic Updates**: Checks for new releases (including betas) on app launch.
- **In-App Notification**: Alerts the user with a dialog if a newer version is available on GitHub.
- **Direct Download**: Provides a direct link to the release page for easy downloading.

### Call Handling

- **Smart Pause**: Playback automatically pauses on incoming calls (`RINGING`) via `BroadcastReceiver`.
- **Manual Control**: Users can manually resume playback during a call (`OFFHOOK`). This is enabled by disabling ExoPlayer's automatic Audio Focus handling, preventing the system from blocking manual play requests during active calls.
- **Runtime Permissions**: Integrated `READ_PHONE_STATE` permission request in `MainActivity` on app launch.

### Notification Thumbnails

- **Optimized Thumbnails**: Separate 64x64 thumbnails are now stored for media notifications, reducing memory usage while maintaining 640x640 images for the player screen.
- **Database Migration**: Existing songs are gracefully handled; notifications fall back to the larger image if the new thumbnail is unavailable.

---

## 🎨 UI/UX Enhancements

### Search Screen Redesign

- **Modern Search Bar**: Visually refreshed search input with improved clarity and feedback.
- **Enhanced Track Display**: Better visual indicators for download status and improved spacing/typography.
- **Polished Empty States**: More informative and visually appealing empty and error states.

### MiniPlayer Redesign

- **Progress Line**: The MiniPlayer now displays a progress line indicating the current track position.
- **Swipe Gestures**: Swipe left to skip to the next track, swipe right for the previous track.

### Library Screen Redesign

- **Unified Filter Row**: All filter options (All Tracks, Favorites, Playlists) are now in a single, horizontally scrollable row.
- **Lazy Loading**: Optimized performance with "load when needed" patterns.
- **Centered Empty States**: Improved text alignment for empty library messages.

---

## 🔧 Improvements & Bug Fixes

### Queue Management Enhancements

- **Recommendation Variety**: Recently played artists are now tracked to influence future song recommendations, preventing repetitive suggestions.
- **Duplicate Prevention**: The system now prevents duplicate songs from being added to the queue, whether through recommendations or manual user additions.
- **"Move" Functionality**: Adding a song already in the queue now moves it to the new position instead of creating a duplicate.
- **Queue Hydration Safety**: Fixed queue contamination issue where selecting a new song while recommendations were downloading would pollute the new queue with old recommendations.
- **App Restart Duplication Fix**: Fixed issue where tracks from index 0 were duplicated and added below the last track when app was restarted. Removed duplicate `QueueManager.initializeQueue()` call in `MusicViewModel.loadRestoredQueue()`.
- **Auto-Resume After Call**: Implemented smart playback handling for phone calls. Music now explicitly pauses on incoming/outgoing calls and automatically resumes when the call ends, provided it was playing before the interruption.
- See [QUEUE_HYDRATION_FIX.md](QUEUE_HYDRATION_FIX.md) for technical details on the fix.

### Track Matching Accuracy

- **Exact Match Logic**: Database lookups for tracks now use exact matching for title and artist (case-insensitive) and include a duration check (±2 seconds tolerance). This prevents issues like "Jhol" incorrectly playing "Jhol - Acoustic".

### Equalizer Fix

- **Sound Output Debugging**: Addressed issues where adjusting the equalizer in Audio Settings did not affect sound output. Ensured equalizer settings are correctly applied to the audio player's session.

### Notification Visibility Fix (Samsung One UI 6.x+)

- **Media Notification Fix**: Fixed notification not appearing on Samsung Galaxy S25 and Tab S11+ devices (Android 14/15). Uses platform MediaStyle notification formatting to ensure Samsung devices recognize it as a valid media player notification.
- **Background Playback Crash Fix**: Fixed `ForegroundServiceStartNotAllowedException` crash when resuming playback from notification while app is in background. Added manual `startForeground()` call with proper Android 14+ service type (`FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK`).

### Navigation & State Fixes

- **Search Tab Behavior**: Detail screens (Artist, Playlist, Album) now correctly navigate back to the main Search screen when the Search tab is clicked, and the Search tab remains highlighted on these screens.
- **Playlist URL Flag**: Fixed a bug where the "Import Playlist" button could incorrectly appear for non-playlist URLs.
- **Library Scroll Reset**: Prevented unwanted scroll reset in the Library when deleting tracks or toggling favorites.
- **Lyrics Reset**: Lyrics now correctly reset to the beginning when a new track starts playing.

---

## 📦 Technical Notes

- `PlaylistDao` updated with `getPlaylistsForTrack` for reverse lookup.
- `LibraryViewModel` methods (`addToPlaylist`, `removeFromPlaylist`) are now `suspend` functions for better state synchronization.
- `TrackDao.findTrackByTitleArtist` signature updated to include `durationSec` for accurate matching.
- `ValidatedRecommendation` now includes `durationSec`.
