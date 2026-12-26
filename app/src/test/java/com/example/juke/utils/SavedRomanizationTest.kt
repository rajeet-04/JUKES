package com.example.juke.utils

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SavedRomanizationTest {
    @Test fun completeSavedUrduIsNotRomanizedAgain() = runBlocking {
        var calls = 0
        val result = LyricsRomanizer.current("[00:01.00]دل", "[00:01.00]Dil") { calls++; "[00:01.00]Other" }
        assertEquals("[00:01.00]Dil", result)
        assertEquals(0, calls)
    }
}
