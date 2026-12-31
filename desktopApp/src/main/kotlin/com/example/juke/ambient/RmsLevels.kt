package com.example.juke.ambient

import kotlin.math.pow

/**
 * RMS in dB (full signal, lows, highs) to the 0..1 levels the background waves read, with the same gains
 * Android's LevelAnalyzer uses on PCM.
 */
fun levelsFromRms(fullDb: Float, bassDb: Float, trebleDb: Float): Levels {
    fun level(db: Float, gain: Float) = (10f.pow(db / 20f) * gain).coerceIn(0f, 1f)
    if (fullDb <= -90f) return Levels.Silent
    return Levels(energy = level(fullDb, 3f), bass = level(bassDb, 5f), treble = level(trebleDb, 8f))
}
