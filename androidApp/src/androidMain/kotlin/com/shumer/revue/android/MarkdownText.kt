package com.shumer.revue.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.coil3.Coil3ImageTransformerImpl
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.shumer.revue.MarkdownContent

/** Text from GitHub, rendered: Markdown as Markdown, and the sections bots fold as sections that fold. */
@Composable
fun MarkdownText(text: String, modifier: Modifier = Modifier) {
    val blocks = remember(text) { MarkdownContent.blocks(text) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (block in blocks) {
            when (block) {
                is MarkdownContent.Block.Text -> RenderedMarkdown(block.text)
                is MarkdownContent.Block.Details -> FoldingSection(block)
            }
        }
    }
}

@Composable
private fun RenderedMarkdown(text: String) {
    val type = MaterialTheme.typography
    val code = type.bodyMedium.copy(fontFamily = LocalCodeFont.current, fontFeatureSettings = NO_LIGATURES)
    Markdown(
        content = text,
        colors = markdownColor(),
        // The renderer's own headings are display sizes, far too large inside a comment.
        typography = markdownTypography(
            h1 = type.titleLarge, h2 = type.titleMedium, h3 = type.titleMedium, h4 = type.titleSmall, h5 = type.titleSmall, h6 = type.titleSmall,
            // Code in a comment is in the font chosen for code.
            code = code, inlineCode = code,
        ),
        // Pictures are loaded by Coil, without the token: one in a private repository stays a link.
        imageTransformer = Coil3ImageTransformerImpl,
        // The renderer fills the whole height by default, which a list item must not do.
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun FoldingSection(block: MarkdownContent.Block.Details) {
    var open by remember(block) { mutableStateOf(block.isOpen) }
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 8.dp),
        ) {
            Icon(if (open) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
            Text(block.summary, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
        }
        if (open && block.body.isNotEmpty()) RenderedMarkdown(block.body)
    }
}
