package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MentionTest {
    private fun typed(text: String, caret: Int = text.length): String? = Mention.query(text, caret)?.typed

    @Test
    fun aMentionIsReadRightBeforeTheCaret() {
        assertEquals("", typed("@"))
        assertEquals("sud", typed("@sud"))
        assertEquals("Sudipta-Das_d", typed("Thanks @Sudipta-Das_d"))
        assertEquals("a", typed("line\n@a"))
        assertEquals("a", typed("(@a"))
        // The caret in the middle of the text, and in the middle of the login.
        assertEquals("su", typed("Hi @su, look", 6))
        assertEquals("s", typed("Hi @sudipta", 5))
        assertEquals(Mention.Query(3, 6, "su"), Mention.query("Hi @su there", 6))
    }

    @Test
    fun whatIsNotAMentionGivesNothing() {
        assertNull(typed(""))
        assertNull(typed("hello"))
        assertNull(typed("@sud "))
        assertNull(typed("@sud."))
        // An address, a doubled sign and a scoped package are not mentions.
        assertNull(typed("mail me at a@b"))
        assertNull(typed("@@a"))
        assertNull(typed("see .@a"))
        assertNull(typed("Hi @su, look", 2))
        // A caret from another, longer text does not crash.
        assertNull(Mention.query("@a", 7))
        assertNull(Mention.query("@a", -1))
    }

    @Test
    fun suggestionsPutAMatchingStartFirstAndStopAtTheLimit() {
        val people = listOf("Anirban-Deb", "sudipta-das", "Ievgen", "das-other", "SUD-two").map { Owner(it) }
        assertEquals(listOf("Anirban-Deb", "sudipta-das"), Mention.suggestions("", people, limit = 2).map { it.login })
        assertEquals(listOf("sudipta-das", "SUD-two"), Mention.suggestions("Sud", people).map { it.login })
        assertEquals(listOf("das-other", "sudipta-das"), Mention.suggestions("das", people).map { it.login })
        assertEquals(listOf("Anirban-Deb"), Mention.suggestions("e", people, limit = 1).map { it.login })
        assertTrue(Mention.suggestions("zzz", people).isEmpty())
        assertTrue(Mention.suggestions("a", emptyList()).isEmpty())
    }

    @Test
    fun theLoginReplacesWhatWasTypedAndTheCaretLandsAfterIt() {
        assertEquals(Mention.Inserted("Hi @sudipta , look", 12), Mention.insert("sudipta", "Hi @su, look", Mention.Query(3, 6, "su")))
        assertEquals(Mention.Inserted("@sudipta ", 9), Mention.insert("sudipta", "@", Mention.Query(0, 1, "")))
        // A space that is there already is not doubled, and the caret goes past it.
        assertEquals(Mention.Inserted("@sudipta please", 9), Mention.insert("sudipta", "@s please", Mention.Query(0, 2, "s")))
    }

    @Test
    fun peopleOfThePullRequestComeFirstEachOnceWithoutTheWriter() {
        val people = Mention.people(
            inPullRequest = listOf(Owner("author"), Owner("Me"), Owner("author")),
            inRepository = listOf(Owner("AUTHOR"), Owner("other"), Owner("me")),
            except = "me",
        )
        assertEquals(listOf("author", "other"), people.map { it.login })
        assertEquals(listOf("a"), Mention.people(emptyList(), listOf(Owner("a")), except = null).map { it.login })
    }
}
