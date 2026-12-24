package com.shumer.revue

/**
 * Text from GitHub made ready for the Markdown renderer, which shows HTML as it is written.
 * GitHub lets HTML into Markdown, and bots lean on it: folded sections, badges as pictures, small print.
 */
object MarkdownContent {
    sealed interface Block {
        data class Text(val text: String) : Block

        /** A `<details>` section: its summary, what it holds, and whether it starts unfolded. */
        data class Details(val summary: String, val body: String, val isOpen: Boolean) : Block
    }

    // "[\s\S]" stands for any character, line breaks included: common Kotlin has no such option for ".".
    private val comment = Regex("""<!--[\s\S]*?-->""")
    private val details = Regex("""<details(\s[^>]*)?>([\s\S]*?)</details>""")
    private val summary = Regex("""<summary[^>]*>([\s\S]*?)</summary>""")
    private val anyTag = Regex("""<[^>]+>""")
    private val picture = Regex("""<picture[^>]*>([\s\S]*?)</picture>""")
    private val image = Regex("""<img\s[^>]*>""")
    private val alt = Regex("""alt="([^"]*)"""")
    private val source = Regex("""src="([^"]*)"""")
    private val link = Regex("""<a\s[^>]*href="([^"]*)"[^>]*>([\s\S]*?)</a>""")
    private val code = Regex("""```[\s\S]*?```|`[^`\n]+`""")
    private val kept = Regex("\u0001(\\d+)\u0001")

    /** The text as blocks in order: plain Markdown and the sections that fold. */
    fun blocks(text: String): List<Block> {
        // Code is shown as written, HTML included, so it is taken out before the text is changed.
        val keptCode = mutableListOf<String>()
        val source = code.replace(text) { match ->
            keptCode += match.value
            "\u0001${keptCode.size - 1}\u0001"
        }.replace(comment, "")
        fun restore(piece: String) = kept.replace(piece) { keptCode.getOrNull(it.groupValues[1].toInt()).orEmpty() }.trim()

        val blocks = mutableListOf<Block>()
        fun addText(piece: String) {
            val cleaned = restore(inline(piece))
            if (cleaned.isNotEmpty()) blocks += Block.Text(cleaned)
        }
        var position = 0
        for (match in details.findAll(source)) {
            addText(source.substring(position, match.range.first))
            var body = match.groupValues[2]
            var title = "Details"
            summary.find(body)?.let { found ->
                title = restore(found.groupValues[1].replace(anyTag, ""))
                body = body.removeRange(found.range)
            }
            blocks += Block.Details(title, restore(inline(body)), isOpen = match.groupValues[1].contains("open"))
            position = match.range.last + 1
        }
        addText(source.substring(position))
        return blocks
    }

    /** The HTML that has a plain Markdown form turned into it. Tags without one stay as written. */
    internal fun inline(text: String): String = text
        // A badge drawn as a picture is read by its caption; the picture itself is a set of addresses.
        .replace(picture) { match -> alt.find(match.groupValues[1])?.let { "`${it.groupValues[1]}`" }.orEmpty() }
        .replace(image) { match ->
            val caption = alt.find(match.value)?.groupValues?.get(1).orEmpty()
            source.find(match.value)?.let { "![$caption](${it.groupValues[1]})" } ?: caption
        }
        .replace(link) { "[${it.groupValues[2]}](${it.groupValues[1]})" }
        .replace(Regex("""</?(strong|b)>"""), "**")
        .replace(Regex("""</?(em|i)>"""), "*")
        .replace(Regex("""</?code>"""), "`")
        .replace(Regex("""<br\s*/?>"""), "\n")
        .replace(Regex("""</?p>"""), "\n\n")
        .replace(Regex("""</?(sub|sup|summary|details)[^>]*>"""), "")
}
