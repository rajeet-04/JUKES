package com.example.juke.report

import org.junit.Assert.assertEquals
import org.junit.Test

class SupportRepliesTest {
    private val a = SupportReply("a", "q", "one", 10)
    private val b = SupportReply("b", "q", "two", 20)

    @Test fun onlyUnseenRepliesAreShown() =
        assertEquals(listOf(b), SupportReplies.unseen(listOf(a, b), setOf(SupportReplies.key(a))))

    @Test fun anEditedReplyShowsAgain() =
        assertEquals(listOf(a.copy(replied_at = 11)), SupportReplies.unseen(listOf(a.copy(replied_at = 11)), setOf(SupportReplies.key(a))))

    @Test fun mergeKeepsOldAnswersNewestFirstAndReplacesEdits() {
        val edited = a.copy(reply = "one, edited", replied_at = 30)
        assertEquals(listOf(edited, b), SupportReplies.merge(listOf(a, b), listOf(edited)))
    }

    @Test fun mergeKeepsOnlyTheLatest50() {
        val many = (1L..60L).map { SupportReply("r$it", null, "x", it) }
        val out = SupportReplies.merge(emptyList(), many)
        assertEquals(50, out.size)
        assertEquals(60L, out.first().replied_at)
    }

    @Test fun waitingQuestionsFollowAnswersAndExpireWithTheServersCopy() {
        val day = 86_400_000L
        val now = 100 * day
        val answeredSent = SentRequest("a", "q", now - 5 * day)
        val waiting = SentRequest("w", "still open", now - 2 * day)
        val stale = SentRequest("s", "too old", now - 40 * day)
        val out = SupportReplies.entries(listOf(answeredSent, waiting, stale), listOf(a.copy(replied_at = now - day)), now)
        assertEquals(listOf("a", "w"), out.map { it.id }.sortedBy { if (it == "a") 0 else 1 }) // answered once, stale dropped
        assertEquals(2, out.size)
        assertEquals("one", out.first { it.id == "a" }.reply)
        assertEquals(null, out.first { it.id == "w" }.reply)
    }
}
