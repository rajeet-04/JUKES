package com.example.juke.cleanup

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Remembers the filter in use and the ones the user saved, on this device. */
class CleanupFilterStore(context: Context) {
    private val prefs = context.getSharedPreferences("cleanup_filters", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val savedSerializer = ListSerializer(SavedCleanupFilter.serializer())

    /** Null means the built-in suggestions. */
    var active: CleanupFilters?
        get() = prefs.getString("active", null)?.let { runCatching { json.decodeFromString(CleanupFilters.serializer(), it) }.getOrNull() }
        set(value) = prefs.edit {
            if (value == null) remove("active") else putString("active", json.encodeToString(CleanupFilters.serializer(), value))
        }

    var saved: List<SavedCleanupFilter>
        get() = prefs.getString("saved", null)?.let { runCatching { json.decodeFromString(savedSerializer, it) }.getOrNull() }.orEmpty()
        set(value) = prefs.edit { putString("saved", json.encodeToString(savedSerializer, value)) }
}
