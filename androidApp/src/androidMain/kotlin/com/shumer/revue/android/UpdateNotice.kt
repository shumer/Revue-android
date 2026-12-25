package com.shumer.revue.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.shumer.revue.ErrorText
import kotlinx.coroutines.launch

/** "Version X is available", with what is new and the button that installs it. Nothing when there is no update. */
@Composable
fun UpdateNotice(app: AppState, modifier: Modifier = Modifier) {
    val state by app.updates.state.collectAsState()
    val update = state.available ?: return
    val uriHandler = LocalUriHandler.current
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Version ${update.version} is available", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { uriHandler.openUri(update.pageUrl) }) { Text("What's new") }
                if (state.isInstalling) {
                    CircularProgressIndicator(Modifier.padding(horizontal = 20.dp).size(24.dp), strokeWidth = 2.dp)
                } else {
                    Button(onClick = { app.scope.launch { app.updates.install() } }) { Text("Install") }
                }
            }
            state.error?.let { Text(ErrorText.describe(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }
}
