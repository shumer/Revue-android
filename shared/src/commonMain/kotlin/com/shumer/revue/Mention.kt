package com.shumer.revue

/**
 * Mentioning a person in a comment: what is being typed after an "@", who fits it, and the text with
 * the login put in. Positions are offsets into the text, as a text field counts them.
 */
object Mention {
    /** The "@" with what follows it (`start` until `end`), and what follows it alone. */
    data class Query(val start: Int, val end: Int, val typed: String)

    /** The text with a login put in, and where the caret then stands. */
    data class Inserted(val text: String, val caret: Int)

    /**
     * The login being typed right before the caret, if the caret stands in one. An "@" inside a word
     * is an address or a package, not a mention.
     */
    fun query(text: String, caret: Int): Query? {
        if (caret < 0 || caret > text.length) return null
        var start = caret
        while (start > 0 && isLoginCharacter(text[start - 1])) start -= 1
        if (start == 0 || text[start - 1] != '@') return null
        val at = start - 1
        if (at > 0) {
            val previous = text[at - 1]
            if (isLoginCharacter(previous) || previous == '@' || previous == '.') return null
        }
        return Query(at, caret, text.substring(start, caret))
    }

    /**
     * The people whose login fits what is typed: those that start with it, then those that contain it,
     * each group in the order given. Nothing typed yet gives the first of the list.
     */
    fun suggestions(typed: String, people: List<Owner>, limit: Int = 6): List<Owner> {
        if (typed.isEmpty()) return people.take(limit)
        val needle = typed.lowercase()
        val (starting, rest) = people.partition { it.login.lowercase().startsWith(needle) }
        return (starting + rest.filter { needle in it.login.lowercase() }).take(limit)
    }

    /** The text with the login in place of what was typed, a space after it unless one is there, and the caret past that space. */
    fun insert(login: String, text: String, query: Query): Inserted {
        val head = text.substring(0, query.start)
        val tail = text.substring(query.end)
        val hasSpace = tail.firstOrNull()?.isWhitespace() == true
        val mention = "@$login" + if (hasSpace) "" else " "
        return Inserted(head + mention + tail, head.length + mention.length + if (hasSpace) 1 else 0)
    }

    /** Everyone worth offering, the people of the pull request before the rest of the repository, each once, without the one who is writing. */
    fun people(inPullRequest: List<Owner>, inRepository: List<Owner>, except: String?): List<Owner> {
        val seen = mutableSetOf<String>()
        if (except != null) seen += except.lowercase()
        return (inPullRequest + inRepository).filter { seen.add(it.login.lowercase()) }
    }

    /** GitHub logins are letters, digits and hyphens; managed accounts add an underscore. */
    private fun isLoginCharacter(character: Char): Boolean =
        character in 'a'..'z' || character in 'A'..'Z' || character in '0'..'9' || character == '-' || character == '_'
}
