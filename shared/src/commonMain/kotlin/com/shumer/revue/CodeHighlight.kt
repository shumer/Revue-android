package com.shumer.revue

/** What a piece of code is, for colouring it. */
enum class CodeToken { COMMENT, STRING, NUMBER, KEYWORD }

/** A coloured piece of one line: from `start` up to `end`, counted in the line. */
data class CodeSpan(val start: Int, val end: Int, val token: CodeToken)

/**
 * Colours for code without a grammar per language: comments, strings, numbers and the words most
 * languages reserve. It is deliberately small. It can miss a construct, and it never changes the text.
 */
object CodeHighlight {
    /** Files above this many characters are shown without colours. */
    const val SIZE_LIMIT = 300_000

    private class Family(val lineComment: String?, val blockStart: String?, val blockEnd: String?, val keywords: Boolean = true)

    private val cLike = Family("//", "/*", "*/")
    private val hash = Family("#", null, null)
    private val dashes = Family("--", "/*", "*/")
    private val markup = Family(null, "<!--", "-->", keywords = false)
    private val plain = Family(null, null, null, keywords = false)

    private val families = mapOf(
        cLike to "kt kts java swift js jsx mjs ts tsx c h cpp cc hpp cs go rs php scala dart gradle m mm css scss groovy",
        hash to "py rb sh bash zsh yml yaml toml pl r properties conf dockerfile makefile gitignore tf",
        dashes to "sql lua hs",
        markup to "html htm xml svg vue plist",
        plain to "json",
    ).flatMap { (family, extensions) -> extensions.split(" ").map { it to family } }.toMap()

    private val keywords = (
        "abstract as async await break case catch class const continue def default defer do else enum export extends " +
            "extension false final finally for from fun func function guard if implements import in init interface internal is let " +
            "new nil null None object open override package private protected public return self static struct super switch " +
            "this throw throws true True False try type typealias val var void when where while with yield"
        ).split(" ").toSet()

    private fun family(path: String): Family? {
        val name = path.substringAfterLast('/').lowercase()
        return families[name.substringAfterLast('.', name)]
    }

    /** The coloured pieces of every line of the text, in order. A file of an unknown kind has none. */
    fun lines(text: String, path: String): List<List<CodeSpan>> {
        val starts = mutableListOf(0)
        text.forEachIndexed { index, char -> if (char == '\n') starts += index + 1 }
        val result = List(starts.size) { mutableListOf<CodeSpan>() }
        val family = family(path)
        if (family == null || text.length > SIZE_LIMIT) return result

        /** Adds a piece that may run over several lines, cut at each line end. */
        fun add(from: Int, to: Int, token: CodeToken) {
            var line = starts.binarySearch(from).let { if (it >= 0) it else -it - 2 }
            var start = from
            while (start < to && line < starts.size) {
                val lineEnd = if (line + 1 < starts.size) starts[line + 1] - 1 else text.length
                val end = minOf(to, lineEnd)
                if (end > start) result[line] += CodeSpan(start - starts[line], end - starts[line], token)
                start = lineEnd + 1
                line += 1
            }
        }

        fun isWord(char: Char) = char.isLetterOrDigit() || char == '_'
        var index = 0
        while (index < text.length) {
            val char = text[index]
            val end = when {
                family.blockStart != null && text.startsWith(family.blockStart, index) ->
                    text.indexOf(family.blockEnd!!, index + family.blockStart.length).let { if (it < 0) text.length else it + family.blockEnd.length }
                        .also { add(index, it, CodeToken.COMMENT) }
                family.lineComment != null && text.startsWith(family.lineComment, index) ->
                    text.indexOf('\n', index).let { if (it < 0) text.length else it }.also { add(index, it, CodeToken.COMMENT) }
                char == '"' || char == '\'' || char == '`' -> {
                    var close = index + 1
                    // A quote ends at its pair or at the end of the line; only a backtick runs on.
                    while (close < text.length && text[close] != char && (char == '`' || text[close] != '\n')) close += if (text[close] == '\\') 2 else 1
                    minOf(close + 1, text.length).also { add(index, it, CodeToken.STRING) }
                }
                char.isDigit() && (index == 0 || !isWord(text[index - 1])) -> {
                    var close = index
                    while (close < text.length && (isWord(text[close]) || text[close] == '.')) close += 1
                    close.also { add(index, it, CodeToken.NUMBER) }
                }
                char.isLetter() || char == '_' -> {
                    var close = index
                    while (close < text.length && isWord(text[close])) close += 1
                    if (family.keywords && text.substring(index, close) in keywords) add(index, close, CodeToken.KEYWORD)
                    close
                }
                else -> index + 1
            }
            index = end
        }
        return result
    }
}
