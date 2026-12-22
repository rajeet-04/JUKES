package com.example.juke.desktop

import kotlinx.coroutines.delay

/**
 * `withFrameMillis` capped near 30 fps. A desktop window redraws whole, glass blur included, for every
 * frame anyone asks for, so an every-vsync loop (lyrics sweep, waves) pinned the GPU on 120 Hz screens.
 */
suspend fun <R> withFrameMillis(onFrame: (Long) -> R): R {
    delay(25)
    return androidx.compose.runtime.withFrameMillis(onFrame)
}
