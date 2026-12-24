package com.shumer.revue

import com.shumer.revue.MarkdownContent.Block
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MarkdownContentTest {
    @Test
    fun plainMarkdownIsOneBlockAsWritten() {
        assertEquals(listOf<Block>(Block.Text("## Title\n\nText with `code` and a < b.")), MarkdownContent.blocks("## Title\n\nText with `code` and a < b."))
        assertTrue(MarkdownContent.blocks("").isEmpty())
        assertTrue(MarkdownContent.blocks("  \n <!-- only a note --> \n").isEmpty())
    }

    @Test
    fun aBotReviewLosesItsMarkupAndKeepsItsWords() {
        val review = """
            <!-- ccr-overview-v2 -->
            ### Changes recommended
            The alias check can fail.

            <details open>
            <summary><strong>2 open issues</strong></summary>

            - <picture><source media="(prefers-color-scheme: dark)" srcset="https://x/high-dark.svg"><img src="https://x/high.png" alt="High severity" width="62"></picture> [Check revisions](https://github.com/o/r/pull/1#discussion_r1) · New
            </details>

            <details>
            <summary>1 resolved</summary>
            Done.
            </details>

            <sub>Review effort: Lite</sub>
        """.trimIndent()
        assertEquals(
            listOf(
                Block.Text("### Changes recommended\nThe alias check can fail."),
                Block.Details("2 open issues", "- `High severity` [Check revisions](https://github.com/o/r/pull/1#discussion_r1) · New", isOpen = true),
                Block.Details("1 resolved", "Done.", isOpen = false),
                Block.Text("Review effort: Lite"),
            ),
            MarkdownContent.blocks(review),
        )
    }

    @Test
    fun inlineHtmlBecomesMarkdown() {
        assertEquals("**Bold** and *soft*\nnext `x`", MarkdownContent.inline("<b>Bold</b> and <em>soft</em><br/>next <code>x</code>"))
        assertEquals("See [the page](https://e.com/a).", MarkdownContent.inline("""See <a href="https://e.com/a" target="_blank">the page</a>."""))
        assertEquals("![Shot](https://e.com/i.png)", MarkdownContent.inline("""<img width="10" src="https://e.com/i.png" alt="Shot">"""))
        assertEquals("Only words", MarkdownContent.inline("""<img alt="Only words">"""))
        assertEquals("rest", MarkdownContent.inline("<picture><source srcset=\"a\"></picture>rest"))
        // A tag with no Markdown form is left for the reader to see.
        assertEquals("<table><tr><td>1</td></tr></table>", MarkdownContent.inline("<table><tr><td>1</td></tr></table>"))
    }

    @Test
    fun codeIsNotTouched() {
        val text = "Use `<details>` like this:\n\n```html\n<details><summary>S</summary><b>x</b></details>\n<!-- kept -->\n```\n\n<b>after</b>"
        assertEquals(
            listOf<Block>(Block.Text("Use `<details>` like this:\n\n```html\n<details><summary>S</summary><b>x</b></details>\n<!-- kept -->\n```\n\n**after**")),
            MarkdownContent.blocks(text),
        )
    }

    @Test
    fun aSectionWithoutSummaryOrEndStillShowsItsText() {
        assertEquals(listOf<Block>(Block.Details("Details", "Inside", isOpen = false)), MarkdownContent.blocks("<details>Inside</details>"))
        // An unclosed section is not a section; its words stay and its tags go.
        assertEquals(listOf<Block>(Block.Text("SText")), MarkdownContent.blocks("<details><summary>S</summary>Text"))
    }
}
