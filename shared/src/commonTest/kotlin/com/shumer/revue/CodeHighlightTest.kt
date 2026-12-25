package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CodeHighlightTest {
    private fun pieces(text: String, path: String) = CodeHighlight.lines(text, path).mapIndexed { index, spans ->
        val line = text.split("\n")[index]
        spans.map { line.substring(it.start, it.end) to it.token }
    }

    @Test
    fun coloursCommentsStringsNumbersAndKeywords() {
        val lines = pieces("val x = 42 // answer\nreturn \"a \\\" b\" + name1", "src/A.kt")
        assertEquals(listOf("val" to CodeToken.KEYWORD, "42" to CodeToken.NUMBER, "// answer" to CodeToken.COMMENT), lines[0])
        assertEquals(listOf("return" to CodeToken.KEYWORD, "\"a \\\" b\"" to CodeToken.STRING), lines[1])
    }

    @Test
    fun aBlockCommentRunsOverLinesAndIsCutAtEachEnd() {
        val lines = pieces("a /* one\ntwo\nthree */ if", "a.swift")
        assertEquals(listOf("/* one" to CodeToken.COMMENT), lines[0])
        assertEquals(listOf("two" to CodeToken.COMMENT), lines[1])
        assertEquals(listOf("three */" to CodeToken.COMMENT, "if" to CodeToken.KEYWORD), lines[2])
    }

    @Test
    fun eachKindOfFileHasItsOwnComments() {
        assertEquals(listOf("# note" to CodeToken.COMMENT), pieces("x: 1 # note", "ci.yml")[0].takeLast(1))
        assertEquals(listOf("-- note" to CodeToken.COMMENT), pieces("select -- note", "q.sql")[0])
        assertEquals(listOf("<!-- note -->" to CodeToken.COMMENT, "\"b\"" to CodeToken.STRING), pieces("<!-- note --><a class=\"b\">", "p.html")[0])
        assertEquals(listOf("# note" to CodeToken.COMMENT), pieces("# note", "Dockerfile")[0])
        // Markup has no reserved words, and "//" is not a comment in YAML.
        assertTrue(pieces("class if", "p.xml")[0].isEmpty())
        assertTrue(pieces("url: http://x", "a.yml")[0].isEmpty())
    }

    @Test
    fun whatCannotBeColouredIsLeftPlainWithALinePerLine() {
        assertEquals(listOf(emptyList(), emptyList()), CodeHighlight.lines("val x\nval y", "notes.txt"))
        assertEquals(listOf(emptyList()), CodeHighlight.lines("", "a.kt"))
        assertTrue(CodeHighlight.lines("val x = 1\n".repeat(40_000), "big.kt").all { it.isEmpty() })
        // Nothing closes: the rest of the line, or of the file, takes the colour and nothing is lost.
        assertEquals(listOf("\"open" to CodeToken.STRING), pieces("\"open\nnext", "a.kt")[0])
        assertEquals(listOf("/* open" to CodeToken.COMMENT), pieces("/* open", "a.kt")[0])
        assertTrue(pieces("x1 = y2", "a.kt")[0].isEmpty())
    }
}
