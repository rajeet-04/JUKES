package com.example.juke.config

import android.content.Context

interface GuardStore {
    var applying: String?
    var bad: Set<String>
}

class SharedPrefsGuardStore(context: Context) : GuardStore {
    private val prefs = context.applicationContext.getSharedPreferences("layout_guard", Context.MODE_PRIVATE)
    override var applying: String?
        get() = prefs.getString("applying", null)
        // commit(): the marker has to be on disk before the first render, or it cannot catch the crash that render causes
        set(v) { prefs.edit().apply { if (v == null) remove("applying") else putString("applying", v) }.commit() }
    override var bad: Set<String>
        get() = prefs.getStringSet("bad", emptySet()).orEmpty()
        set(v) { prefs.edit().putStringSet("bad", v).commit() }
}

/**
 * Crash-loop guard for remote layouts. A marker `<id>@<etag>` is written before a non-default layout is first rendered
 * and cleared a few seconds after Home is up. A marker still there at the next start means the layout took the app
 * down: that exact version (id and etag) is ignored from then on, and a new etag gets a fresh chance.
 */
class LayoutGuard(private val store: GuardStore) {
    /** Process start. Returns the marker left by a run that died while a layout was applied, and bans it. */
    fun recoverFromCrash(): String? {
        val marker = store.applying ?: return null
        store.bad = store.bad + marker
        store.applying = null
        return marker
    }

    fun isBad(key: String) = key in store.bad
    fun begin(key: String) { store.applying = key }
    fun rendered() { if (store.applying != null) store.applying = null }

    companion object {
        fun key(id: String, etag: String?) = "$id@${etag.orEmpty()}"
    }
}
