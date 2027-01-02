package com.example.juke.services

/** Decides when a song counts as played: once it passes halfway, and once per queue. */
class PlayCounter {
    private var current: String? = null
    private val counted = mutableSetOf<String>()

    /** Whether the first half of the current song was heard, rather than jumped over by a restored or swapped item. */
    private var heardFirstHalf = false

    val currentCounted: Boolean get() = current in counted

    fun isCounted(id: String) = id in counted

    /** [queueChanged]: the queue was replaced, which also happens when the playing item's source is swapped mid-song. */
    fun songChanged(id: String?, queueChanged: Boolean) {
        if (queueChanged) counted.clear()
        heardFirstHalf = !queueChanged
        current = id
    }

    /** The song to count now, or null. */
    fun check(positionMs: Long, durationMs: Long): String? {
        val id = current ?: return null
        if (durationMs <= 0 || positionMs <= 0 || id in counted) return null
        if (positionMs < durationMs / 2) {
            heardFirstHalf = true
            return null
        }
        if (!heardFirstHalf) return null
        counted += id
        return id
    }
}
