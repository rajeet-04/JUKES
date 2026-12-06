package com.example.juke.config

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CfgTest {
    @Test fun noFlagIsExpired() {
        val expired = Flags.all.filter { LocalDate.now() > it.expires }.map { it.key }
        assertEquals("flags past their review date: $expired", emptyList<String>(), expired)
    }

    // Measured from today, so it cannot rot: an existing flag only gets further inside the window.
    @Test fun `review dates stay within 90 days for experiments and the end of next year for the rest`() {
        val today = LocalDate.now()
        Flags.all.forEach {
            val limit = if (it.experiment) today.plusDays(90) else LocalDate.of(today.year + 1, 12, 31)
            assertTrue("${it.key} expires ${it.expires}, limit $limit", it.expires <= limit)
        }
    }

    @Test fun `keys are unique and well formed`() {
        assertEquals(Flags.all.size, Flags.all.map { it.key }.toSet().size)
        Flags.all.forEach { assertTrue(it.key, Regex("[a-z0-9_]+\\.[a-z0-9_]+").matches(it.key)) }
    }

    @Test fun `every default is valid for its own flag`() {
        Flags.all.forEach { f ->
            val ok = when (f) {
                is IntFlag -> f.default in f.range
                is DoubleFlag -> f.default in f.range
                is StringFlag -> f.pattern.matches(f.default)
                is BoolFlag, is JsonFlag -> true
            }
            assertTrue(f.key, ok)
        }
    }
}
