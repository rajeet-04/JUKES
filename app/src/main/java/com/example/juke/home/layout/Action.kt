package com.example.juke.home.layout

import com.example.juke.jam.JamSession
import com.example.juke.repositories.ShareRepository
import java.net.URI
import java.net.URLDecoder

/** What a card or link may ask the app to do. A closed set: anything else parses to null (design section 4). */
sealed interface Action {
    data class Play(val videoId: String, val title: String?, val artist: String?) : Action
    data class Queue(val videoId: String, val title: String?, val artist: String?) : Action
    data class Album(val spotifyId: String) : Action
    data class Artist(val spotifyId: String) : Action
    data class Mix(val seedVideoId: String, val title: String?) : Action
    data class Mood(val title: String) : Action
    data class Screen(val name: String) : Action
    data class Url(val url: String) : Action
    data class Playlist(val shareId: String) : Action
    data class Jam(val code: String) : Action
}

private val SCREENS = setOf("home", "search", "library", "settings", "spun")
private val URL_HOSTS = setOf("github.com", "j.rajeet.in", "rajeet.in")
private val VIDEO = Regex("^[A-Za-z0-9_-]{11}$")
private val SPOTIFY = Regex("^[0-9A-Za-z]{22}$")
private const val MAX_TEXT = 200

/** The verb of a `juke://` action, or null if [uri] is not one. Used to report an action that did not parse. */
fun actionVerb(uri: String): String? = uri.takeIf { it.startsWith("juke://") }?.substring(7)?.takeWhile { it != '/' && it != '?' }?.take(20)

/** Parses `juke://<verb>[/<arg>][?query]`. Never throws; null means "not an action this app knows". */
fun parseAction(uri: String): Action? {
    if (!uri.startsWith("juke://") || uri.length > 1000) return null
    val u = runCatching { URI(uri) }.getOrNull() ?: return null
    val verb = u.rawAuthority ?: return null
    val arg = u.rawPath.orEmpty().removePrefix("/").takeIf { it.isNotEmpty() }?.let { decode(it, plus = false) ?: return null }
    val q = query(u.rawQuery) ?: return null
    fun text(key: String) = q[key]?.take(MAX_TEXT)
    return when (verb) {
        "play" -> arg?.takeIf(VIDEO::matches)?.let { Action.Play(it, text("t"), text("a")) }
        "queue" -> arg?.takeIf(VIDEO::matches)?.let { Action.Queue(it, text("t"), text("a")) }
        "album" -> arg?.takeIf(SPOTIFY::matches)?.let(Action::Album)
        "artist" -> arg?.takeIf(SPOTIFY::matches)?.let(Action::Artist)
        "mix" -> q["seed"]?.takeIf(VIDEO::matches)?.let { Action.Mix(it, text("title")) }
        "mood" -> arg?.takeIf { it.length <= 60 }?.let(Action::Mood)
        "screen" -> arg?.takeIf { it in SCREENS }?.let(Action::Screen)
        "url" -> q["u"]?.takeIf(::allowedUrl)?.let(Action::Url)
        "p" -> ShareRepository.parsePlaylistId(uri)?.let(Action::Playlist)
        "j" -> JamSession.parseCode(uri)?.let(Action::Jam)
        else -> null
    }
}

private val GRAMMAR = Regex("^juke://([a-z]+)(?:/([^?]*))?(?:\\?(.*))?$")

/**
 * The Worker's `actionError` grammar (verb and argument present, screen and url hosts allowed) without the id formats:
 * a layout card is clickable when this holds. [parseAction] stays the final gate when the card is tapped.
 */
internal fun actionGrammarOk(uri: String): Boolean {
    val m = GRAMMAR.find(uri) ?: return false
    val (verb, arg, rawQuery) = m.destructured
    val q = query(rawQuery.ifEmpty { null }) ?: emptyMap()
    return when (verb) {
        "play", "queue", "album", "artist", "mood", "p", "j" -> arg.isNotEmpty()
        "mix" -> !q["seed"].isNullOrEmpty()
        "screen" -> arg in SCREENS
        "url" -> q["u"]?.let(::allowedUrl) == true
        else -> false
    }
}

/** What an incoming intent (a tapped link, a shared text) may carry: only a Jam or a shared playlist, found anywhere in [text]. */
fun externalAction(text: String): Action? =
    JamSession.parseCode(text)?.let(Action::Jam) ?: ShareRepository.parsePlaylistId(text)?.let(Action::Playlist)

internal fun allowedUrl(s: String) = runCatching { URI(s) }.getOrNull()?.let { it.scheme == "https" && it.host?.lowercase() in URL_HOSTS && it.rawUserInfo == null } == true

private fun decode(s: String, plus: Boolean) =
    runCatching { URLDecoder.decode(if (plus) s else s.replace("+", "%2B"), Charsets.UTF_8) }.getOrNull()

/** null = malformed (a bad percent escape). */
private fun query(raw: String?): Map<String, String>? {
    if (raw == null) return emptyMap()
    val out = HashMap<String, String>()
    for (pair in raw.split('&')) {
        if (pair.isEmpty()) continue
        val k = decode(pair.substringBefore('='), true) ?: return null
        val v = decode(pair.substringAfter('=', ""), true) ?: return null
        out.putIfAbsent(k, v)
    }
    return out
}
