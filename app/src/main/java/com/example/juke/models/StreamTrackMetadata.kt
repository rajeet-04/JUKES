package com.example.juke.models

// A permanent download may finish while the queued stream is still caching.
internal fun mergeCompletedStream(snapshot: Track, latest: Track): Track =
    if (latest.isStream) latest.copy(localUri = snapshot.localUri) else latest

// Re-streaming a song must not drop what was saved for it: the caller writes the result over its database row.
internal fun Track.withSavedDetails(saved: Track?): Track = if (saved == null) this else copy(
    ytVideoId = ytVideoId ?: saved.ytVideoId,
    syncedLyrics = saved.syncedLyrics,
    plainLyrics = saved.plainLyrics,
    romanizedSyncedLyrics = saved.romanizedSyncedLyrics,
    romanizedPlainLyrics = saved.romanizedPlainLyrics,
    lyricsOffsetMs = saved.lyricsOffsetMs
)
