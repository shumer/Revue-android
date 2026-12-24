package com.shumer.revue.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shumer.revue.Account
import com.shumer.revue.ErrorText
import com.shumer.revue.Loadable
import com.shumer.revue.PullRequest
import com.shumer.revue.PullRequestRef
import com.shumer.revue.RelativeTime
import com.shumer.revue.pullRequest
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException

/**
 * A pull request in short: what it is and how it stands, with the way to GitHub for everything else.
 * The conversation, the checks and the review come with the full screen.
 */
@Composable
fun PullRequestScreen(app: AppState, account: Account, ref: PullRequestRef, onBack: () -> Unit) {
    var state by remember { mutableStateOf<Loadable<PullRequest>>(Loadable.Loading) }
    var attempt by remember { mutableIntStateOf(0) }
    val uriHandler = LocalUriHandler.current

    // The load belongs to this screen: when the screen goes, nobody is left to show the answer to.
    LaunchedEffect(ref, attempt) {
        state = Loadable.Loading
        state = try {
            Loadable.Loaded(app.accounts.client(account).pullRequest(ref))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Loadable.Failed(e)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("${ref.repository} #${ref.number}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
        bottomBar = {
            // The address comes from GitHub's answer, so only a web address is ever opened.
            val url = (state as? Loadable.Loaded)?.value?.htmlUrl?.takeIf { it.startsWith("https://") }
            if (url != null) {
                Button(
                    onClick = { uriHandler.openUri(url) },
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp).heightIn(min = 52.dp),
                ) { Text("Open on GitHub") }
            }
        },
    ) { padding ->
        when (val current = state) {
            Loadable.Idle, Loadable.Loading ->
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            is Loadable.Failed -> MessageState(
                title = "Could not load the pull request",
                text = ErrorText.describe(current.error),
                action = "Try again",
                onAction = { attempt += 1 },
                modifier = Modifier.fillMaxSize().padding(padding),
            )
            is Loadable.Loaded -> PullRequestSummaryView(current.value, Modifier.fillMaxSize().padding(padding))
        }
    }
}

@Composable
private fun PullRequestSummaryView(pullRequest: PullRequest, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SelectionContainer { Text(pullRequest.title, style = MaterialTheme.typography.headlineSmall) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusLabel(pullRequest.status)
            Text(
                listOfNotNull(
                    pullRequest.user?.login,
                    "updated ${RelativeTime.describe(pullRequest.updatedAt, Clock.System.now())}",
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // The label names the fork when the branch lives in one.
            BranchName(pullRequest.head.label ?: pullRequest.head.ref)
            Text("into", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterVertically))
            BranchName(pullRequest.base.ref)
        }
        changeSummary(pullRequest)?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        val body = pullRequest.body?.trim().orEmpty()
        if (body.isEmpty()) {
            Text("No description.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            // Plain text for now: the description is shown as written, Markdown marks included.
            SelectionContainer { Text(body, style = MaterialTheme.typography.bodyLarge) }
        }
    }
}

@Composable
private fun BranchName(name: String) {
    Text(
        name,
        style = MaterialTheme.typography.bodyMedium,
        fontFamily = FontFamily.Monospace,
        color = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier
            .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** "3 commits, 4 files, +10 -2", with the parts GitHub did not send left out. */
private fun changeSummary(pullRequest: PullRequest): String? {
    fun counted(count: Int?, one: String, many: String) = count?.let { "$it ${if (it == 1) one else many}" }
    val lines = if (pullRequest.additions != null && pullRequest.deletions != null) "+${pullRequest.additions} -${pullRequest.deletions}" else null
    return listOfNotNull(counted(pullRequest.commits, "commit", "commits"), counted(pullRequest.changedFiles, "file", "files"), lines)
        .joinToString(", ")
        .ifEmpty { null }
}
