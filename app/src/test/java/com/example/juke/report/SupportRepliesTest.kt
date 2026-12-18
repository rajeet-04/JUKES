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
}
