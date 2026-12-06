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
 * Crash-loop guard for remote layouts. A marker `<id>@<etag>|<time>` is written before a non-default layout is first
 * rendered and cleared a few seconds after Home is up. At the next start a leftover marker only means the app died: if
 * a crash was saved since the marker was written ([recoverFromCrash]'s `crashedSince`) it was this layout, and that exact
 * version (id and etag) is ignored from then on; a new etag gets a fresh chance. Swiping the app away leaves no crash, so
 * it bans nothing.
 */
class LayoutGuard(private val store: GuardStore, private val now: () -> Long = System::currentTimeMillis) {
    /** Process start. Returns the layout key if the last run crashed while it was applied (and bans it). The marker is cleared either way. */
    fun recoverFromCrash(crashedSince: (Long) -> Boolean): String? {
        val marker = store.applying ?: return null
        store.applying = null
        val key = marker.substringBeforeLast('|')
        val at = marker.substringAfterLast('|', "").toLongOrNull() ?: return null
        if (!crashedSince(at)) return null
        store.bad = store.bad + key
        return key
    }

    fun isBad(key: String) = key in store.bad
    fun begin(key: String) { store.applying = "$key|${now()}" }
    fun rendered() { if (store.applying != null) store.applying = null }

    companion object {
        fun key(id: String, etag: String?) = "$id@${etag.orEmpty()}"
    }
}
