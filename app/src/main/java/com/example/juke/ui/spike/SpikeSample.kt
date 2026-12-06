package com.example.juke.ui.spike

/** The same content in every candidate: one shelf (header + 6 tiles) and one hero/banner card. */
object SpikeSample {
    data class Tile(val title: String, val subtitle: String, val image: String)
    val tiles = listOf(
        Tile("Night Drive", "Mix", "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"),
        Tile("Golden Hour", "Playlist", "https://i.ytimg.com/vi/9bZkp7q19f0/hqdefault.jpg"),
        Tile("Slow Mornings", "Mix", "https://i.ytimg.com/vi/kJQP7kiw5Fk/hqdefault.jpg"),
        Tile("Gym Floor", "Playlist", "https://i.ytimg.com/vi/JGwWNGJdvx8/hqdefault.jpg"),
        Tile("Rainy Day", "Mix", "https://i.ytimg.com/vi/fJ9rUzIMcZQ/hqdefault.jpg"),
        Tile("Old Favourites", "Playlist", "https://i.ytimg.com/vi/60ItHLz5WEA/hqdefault.jpg"),
    )
    const val SHELF_TITLE = "Back in rotation"
    const val HERO_TITLE = "Your 2026 is ready"
    const val HERO_BODY = "Spun: your year in music"
    const val HERO_BUTTON = "Open"
    const val HERO_IMAGE = "https://i.ytimg.com/vi/hTWKbfoikeg/hqdefault.jpg"

    private fun q(s: String) = "\"$s\""

    /** Own-registry JSON (spec 3.6 shape). */
    val ownJson: String = """
{ "type": "column", "style": { "gap": "m" }, "children": [
  { "type": "shelf", "title": ${q(SHELF_TITLE)}, "children": [
    ${tiles.joinToString(",\n    ") { """{ "type": "tile", "data": { "title": ${q(it.title)}, "subtitle": ${q(it.subtitle)}, "image": ${q(it.image)} }, "action": "juke://noop" }""" }}
  ] },
  { "type": "hero", "id": "spun", "data": { "title": ${q(HERO_TITLE)}, "body": ${q(HERO_BODY)}, "button": ${q(HERO_BUTTON)}, "image": ${q(HERO_IMAGE)} }, "action": "juke://screen/spun" }
] }"""

    /** A card that exists only as JSON: glass box, image, text, button, built from primitives. */
    val primitiveJson: String = """
{ "type": "box", "style": { "surface": "glass", "padding": "l", "corner": "card" }, "children": [
  { "type": "column", "style": { "gap": "s" }, "children": [
    { "type": "image", "data": { "url": ${q(HERO_IMAGE)} }, "style": { "aspect": "16_9", "corner": "card" } },
    { "type": "text", "data": { "text": "New card, JSON only" }, "style": { "text": "title.md" } },
    { "type": "text", "data": { "text": "box, column, image, text, button" }, "style": { "text": "body.md", "color": "on_surface_variant" } },
    { "type": "button", "data": { "label": "Go" }, "action": "juke://noop" }
  ] }
] }"""
}
