package com.example.juke.services

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * How far each running download is, for any row that shows the song. Downloads carry no track id
 * until they finish, so entries are keyed by title and artist.
 */
object DownloadProgress {
    /** The source is still getting the file ready, so no bytes have arrived. */
    const val PREPARING = -1

    private val _active = MutableStateFlow<Map<String, Int>>(emptyMap())
    /** Percent (0 to 100) or [PREPARING] by [key]; songs that aren't downloading are absent. */
    val active: StateFlow<Map<String, Int>> = _active.asStateFlow()

    fun key(title: String, artist: String) = "$title|$artist".lowercase()

    fun preparing(key: String) = set(key, PREPARING)

    /** Emits only when the whole percent changes, not for every network chunk. */
    fun report(key: String, bytes: Long, total: Long) {
        if (total > 0) set(key, (bytes * 100 / total).toInt().coerceIn(0, 100))
    }

    fun finish(key: String) = _active.update { it - key }

    private fun set(key: String, value: Int) {
        if (_active.value[key] != value) _active.update { it + (key to value) }
    }
}
