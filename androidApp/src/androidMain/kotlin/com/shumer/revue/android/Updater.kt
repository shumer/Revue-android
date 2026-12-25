package com.shumer.revue.android

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.shumer.revue.AvailableUpdate
import com.shumer.revue.SemanticVersion
import java.io.File
import kotlinx.coroutines.Dispatchers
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
