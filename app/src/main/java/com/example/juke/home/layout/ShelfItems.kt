package com.example.juke.home.layout

import com.example.juke.home.FeedSong
import com.example.juke.models.SpotifyAlbum
import com.example.juke.models.Track
import java.net.URLEncoder
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Turns what a source produced on this phone into the children of a source-bound `shelf`: `tile` by default, `wide_card`
 * for albums, or whatever `params.item` says (tile or wide_card). Nothing is fetched and no server data is involved; the
 * action is the source's own click as a card action (a song plays, an album opens) and is left off when the item has no id.
 */
object ShelfItems {
    private const val MAX_ITEMS = 20
    private val DATE = DateTimeFormatter.ofPattern("MMM d")

    fun build(items: Items, item: String?, limit: Int?): List<UiNode> {
        val n = minOf(limit ?: MAX_ITEMS, MAX_ITEMS)
        val cards: List<Card> = when (items) {
            is Items.Songs -> items.songs.take(n).map(::card)
            is Items.Tracks -> items.tracks.take(n).map(::card)
            is Items.Albums -> items.albums.take(n).map(::card)
        }
        val type = item ?: if (items is Items.Albums) "wide_card" else "tile"
        return cards.mapIndexed { i, c ->
            val data = buildMap {
                put("title", c.title); c.subtitle?.let { put("subtitle", it) }; c.badge?.let { put("badge", it) }
                c.image?.takeIf(HomeHead::allowedImage)?.let { put("image", HomeHead.art(it)) }
            }
            UiNode.Leaf(type, "i$i", emptyMap(), c.action, null, data)
        }
    }

    private class Card(val title: String, val subtitle: String?, val image: String?, val action: String?, val badge: String? = null)

    private fun enc(s: String) = URLEncoder.encode(s, Charsets.UTF_8).replace("+", "%20")
    private fun play(id: String, title: String, artist: String) = "juke://play/$id?t=${enc(title)}&a=${enc(artist)}"

    private fun card(s: FeedSong) = Card(s.title, s.artist.ifEmpty { null }, s.art, play(s.videoId, s.title, s.artist))
    private fun card(t: Track) = Card(t.title, t.artist.ifEmpty { null }, t.thumbnailUri, t.ytVideoId?.let { play(it, t.title, t.artist) })
    private fun card(a: SpotifyAlbum): Card {
        val date = a.releaseDate?.let { runCatching { LocalDate.parse(it).format(DATE) }.getOrNull() }
        return Card(a.name, a.artists.joinToString(", ") { it.name }.ifEmpty { null }, a.images.firstOrNull()?.url, a.id?.let { "juke://album/$it" }, date)
    }
}
