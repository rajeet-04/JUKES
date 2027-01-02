package com.example.juke.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayCounterTest {
    private val counter = PlayCounter()

    @Test fun `the song a queue starts with counts at halfway, once`() {
        counter.songChanged("old", queueChanged = false)
        counter.songChanged("tapped", queueChanged = true)
        assertNull(counter.check(1_000, 200_000))
        assertEquals("tapped", counter.check(100_000, 200_000))
        assertNull(counter.check(150_000, 200_000))
    }

    @Test fun `later songs count even when the first check is past halfway`() {
        counter.songChanged("a", queueChanged = true)
        counter.songChanged("b", queueChanged = false)
        assertEquals("b", counter.check(120_000, 200_000))
    }

    @Test fun `a song restored past halfway is not counted again`() {
        counter.songChanged("restored", queueChanged = true)
        assertNull(counter.check(150_000, 200_000))
    }

    @Test fun `swapping a counted song's source does not count it twice`() {
        counter.songChanged("a", queueChanged = true)
        counter.check(1_000, 200_000)
        assertEquals("a", counter.check(110_000, 200_000))
        counter.songChanged("a", queueChanged = true)
        assertNull(counter.check(111_000, 200_000))
    }

    @Test fun `playing the same song again in a new queue counts again`() {
        repeat(2) {
            counter.songChanged("a", queueChanged = true)
            counter.check(1_000, 200_000)
            assertEquals("a", counter.check(100_000, 200_000))
        }
    }

    @Test fun `an unknown length never counts`() {
        counter.songChanged("a", queueChanged = false)
        assertNull(counter.check(100_000, -1))
    }
}
