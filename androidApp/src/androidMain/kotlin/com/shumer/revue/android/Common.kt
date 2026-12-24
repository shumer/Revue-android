package com.shumer.revue.android

import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import com.shumer.revue.ErrorText
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import com.shumer.revue.IssueLabel
import com.shumer.revue.Owner
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.shumer.revue.PullRequestStatus

/** A screen with nothing to list: why, and what to do about it when there is something to do. */
@Composable
fun MessageState(title: String, text: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (action != null) {
            Spacer(Modifier.height(20.dp))
            Button(onClick = onAction) { Text(action) }
        }
    }
}

/** A failure shown next to content that stays on screen. */
/**
 * The end of a paged list while GitHub has more: it asks for the next page when it scrolls into view,
 * and says why when that page failed.
 */
@Composable
fun NextPage(error: Throwable?, itemCount: Int, onLoadMore: () -> Unit) {
    if (error == null) {
        LaunchedEffect(itemCount) { onLoadMore() }
        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
    } else {
        MessageState("Could not load more", ErrorText.describe(error), Modifier.fillMaxWidth(), action = "Try again", onAction = onLoadMore)
    }
}

@Composable
fun ErrorNotice(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onErrorContainer,
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

/** The state of a pull request as a word in its colour. */
@Composable
fun StatusLabel(status: PullRequestStatus, modifier: Modifier = Modifier) {
    val colors = LocalStateColors.current
    val (word, color) = when (status) {
        PullRequestStatus.OPEN -> "Open" to colors.open
        PullRequestStatus.DRAFT -> "Draft" to colors.draft
        PullRequestStatus.MERGED -> "Merged" to colors.merged
        PullRequestStatus.CLOSED -> "Closed" to colors.closed
    }
    Text(
        word,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = color,
        modifier = modifier
            .background(color.copy(alpha = 0.14f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 3.dp),
    )
}

/** The two glyphs the core icon set lacks, so the whole extended set is not shipped for them. */
object Glyphs {
    private fun glyph(name: String, path: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            .addPath(pathData = addPathNodes(path), fill = SolidColor(Color.Black))
            .build()

    val Comment: ImageVector = glyph(
        "Comment",
        "M20,2H4c-1.1,0 -2,0.9 -2,2v18l4,-4h14c1.1,0 2,-0.9 2,-2V4c0,-1.1 -0.9,-2 -2,-2zM20,16H5.17L4,17.17V4h16v12z",
    )

    val Clock: ImageVector = glyph(
        "Clock",
        "M11.99,2C6.47,2 2,6.48 2,12s4.47,10 9.99,10C17.52,22 22,17.52 22,12S17.52,2 11.99,2zM12,20c-4.42,0 -8,-3.58 -8,-8s3.58,-8 8,-8 8,3.58 8,8 -3.58,8 -8,8zM12.5,7H11v6l5.25,3.15 0.75,-1.23 -4.5,-2.67z",
    )
}

/** A person's picture, with the first letter of the login until it loads or when there is none. */
@Composable
fun Avatar(owner: Owner?, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            owner?.login?.take(1)?.uppercase() ?: "?",
            style = if (size < 28.dp) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // The address comes from GitHub's answer, so only a web address is ever fetched. No token goes with it.
        owner?.avatarUrl?.takeIf { it.startsWith("https://") }?.let {
            AsyncImage(model = it, contentDescription = null, modifier = Modifier.matchParentSize())
        }
    }
}

/** A label in its own colour, as on GitHub. A colour that is not six hex digits gets the neutral look. */
@Composable
fun LabelChip(label: IssueLabel) {
    val color = label.color.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { Color(0xFF000000 or it) }
        ?: MaterialTheme.colorScheme.outline
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .background(color.copy(alpha = 0.16f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(label.name, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

/** Opens an address that came from GitHub. Only a web address is ever opened. */
fun UriHandler.openWeb(url: String?) {
    if (url != null && url.startsWith("https://")) openUri(url)
}
