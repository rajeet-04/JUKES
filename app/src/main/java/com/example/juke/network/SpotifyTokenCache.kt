package com.example.juke.network

/**
 * The Spotify token, kept in memory and in a small store, so a fresh process starts with the last
 * one instead of asking the Worker before the first search.
 */
internal class SpotifyTokenCache(
    private val load: () -> Pair<String, Long>? = { null },
    private val save: (token: String, expiresAtMs: Long) -> Unit = { _, _ -> },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var token: String? = null
    private var expiresAt = 0L
    private var loaded = false

    /** A token with more than [MARGIN_MS] left, or null. */
    fun valid(): String? {
        if (!loaded) {
            loaded = true
            load()?.let { (t, e) -> token = t; expiresAt = e }
        }
        return token?.takeIf { now() < expiresAt - MARGIN_MS }
    }

    fun put(newToken: String, expiresInSeconds: Int) {
        loaded = true
        token = newToken
        expiresAt = now() + expiresInSeconds * 1000L
        save(newToken, expiresAt)
    }

    companion object {
        const val MARGIN_MS = 300_000L // the Worker never hands out a token with less left either
    }
}
