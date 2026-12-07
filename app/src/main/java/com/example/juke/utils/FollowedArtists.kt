package com.example.juke.utils

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The artists the user follows, by Spotify id. Home reads these first when it looks for new
 * releases, ahead of the artists played most. Stored in SharedPreferences `followed_artists`, which LibrarySync backs up to the account.
 */
object FollowedArtists {
    private const val PREFS = "followed_artists"
    private const val KEY = "ids"

    private val state = MutableStateFlow<Set<String>?>(null)

    /** Followed ids; the first read loads them from disk. */
    fun ids(context: Context): StateFlow<Set<String>> {
        load(context)
        @Suppress("UNCHECKED_CAST")
        return state.asStateFlow() as StateFlow<Set<String>>
    }

    fun snapshot(context: Context): Set<String> = load(context)

    fun isFollowing(context: Context, id: String) = id in load(context)

    /** Follows or unfollows [id]; returns true when the artist is followed afterwards. */
    @Synchronized
    fun toggle(context: Context, id: String): Boolean {
        val now = load(context).toMutableSet()
        val followed = if (id in now) { now.remove(id); false } else { now.add(id); true }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putStringSet(KEY, now) }
        state.value = now
        return followed
    }

    /** Re-reads the ids from disk after account sync wrote them. */
    @Synchronized
    fun reload(context: Context) {
        state.value = (context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY, emptySet()) ?: emptySet()).toSet()
    }

    @Synchronized
    private fun load(context: Context): Set<String> = state.value ?: (context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY, emptySet()) ?: emptySet())
        .toSet().also { state.value = it }
}
