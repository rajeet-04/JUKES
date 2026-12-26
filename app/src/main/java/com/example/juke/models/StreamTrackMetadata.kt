package com.example.juke.models

// A permanent download may finish while the queued stream is still caching.
internal fun mergeCompletedStream(snapshot: Track, latest: Track): Track =
    if (latest.isStream) latest.copy(localUri = snapshot.localUri) else latest
