package com.shumer.revue.android

import android.content.Context
import android.content.Intent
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
import androidx.core.content.FileProvider
import com.shumer.revue.AvailableUpdate
import com.shumer.revue.ErrorText
import com.shumer.revue.SemanticVersion
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Puts a downloaded build in front of the person through the installer of the system. */
object Updater {
    /**
     * Android itself refuses a build signed with another key than the copy that is installed, so the
     * signature is not checked here. What is checked is that the file is this app at the promised version.
     */
    suspend fun install(context: Context, update: AvailableUpdate, bytes: ByteArray) {
        val file = withContext(Dispatchers.IO) {
            val folder = File(context.cacheDir, "updates")
            // Builds of earlier updates are of no use any more.
            folder.deleteRecursively()
            folder.mkdirs()
            File(folder, "Revue-${update.version}.apk").also { it.writeBytes(bytes) }
        }
        val found = context.packageManager.getPackageArchiveInfo(file.path, 0)
        if (found?.packageName != context.packageName || found.versionName?.let(SemanticVersion::parse) != update.version) {
            file.delete()
            throw IllegalStateException("The download is not Revue ${update.version}, so it was not installed.")
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                // The installer is another app: it may read this one file, and it opens outside an activity of ours.
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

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
