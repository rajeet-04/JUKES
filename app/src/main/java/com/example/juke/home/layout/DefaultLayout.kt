package com.example.juke.home.layout

import java.time.Instant

/** What Home looked like before layouts existed; the layout id `default` is reserved for it and is never fetched. */
const val DEFAULT_LAYOUT_JSON = """
{
  "v": 2,
  "id": "default",
  "screen": "home",
  "sections": [
    { "type": "chips",      "id": "moods",      "source": "ytm_moods", "min_app": 36 },
    { "type": "spun_card",  "id": "spun",       "min_app": 36 },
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
"""

val DEFAULT_LAYOUT: HomeLayout by lazy {
    HomeLayoutParser.parse(DEFAULT_LAYOUT_JSON, app = Int.MAX_VALUE, now = Instant.EPOCH).layout
        ?: error("compiled-in default layout is invalid")
}
