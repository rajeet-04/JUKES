package com.example.juke.utils

import android.content.Context
import androidx.core.content.edit

/**
 * Songs the user removed from Home's Speed dial, by track uuid. The dial skips them and fills the
 * tile with the next most played song. Stored in SharedPreferences `speed_dial_hidden`, which
 * LibrarySync backs up to the account.
 */
object SpeedDialHidden {
    private const val PREFS = "speed_dial_hidden"
    private const val KEY = "uuids"

    fun all(context: Context): Set<String> = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY, emptySet())?.toSet() ?: emptySet()

    @Synchronized
    fun hide(context: Context, uuid: String) {
        val now = all(context) + uuid
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putStringSet(KEY, now) }
    }

    @Synchronized
    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { remove(KEY) }
    }
}
