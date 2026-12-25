package com.shumer.revue.android

import android.Manifest
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import com.shumer.revue.AvailableUpdate
import com.shumer.revue.Platform
import com.shumer.revue.ReviewRequestMessage
import com.shumer.revue.ReviewRequestNotifier
import com.shumer.revue.TextFile
import com.shumer.revue.UpdateInstaller
import com.shumer.revue.ui.AppState
import com.shumer.revue.ui.FileSink
import com.shumer.revue.ui.PickedFile
import com.shumer.revue.ui.PlatformUi
import java.io.File
import java.io.IOException
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Android as the app sees it: the Keystore, the app's private files, notifications and the package installer. */
class AndroidPlatform(context: Context) : Platform {
    private val context = context.applicationContext

    // Our own package is always found; the name is null only for a build without one.
    override val version: String = this.context.packageManager.getPackageInfo(this.context.packageName, 0).versionName ?: "unknown"

    override val vault = KeystoreTokenVault(this.context)

    override val installer = object : UpdateInstaller {
        /** The build `scripts/release.sh` attaches: `Revue-<version>.apk`. */
        override fun isBuild(assetName: String) = assetName.startsWith("Revue-") && assetName.endsWith(".apk")

        override suspend fun install(update: AvailableUpdate, bytes: ByteArray) = Updater.install(this@AndroidPlatform.context, update, bytes)
    }

    override val notifier = object : ReviewRequestNotifier {
        override val isAllowed: Boolean get() = Notifications.isAllowed(this@AndroidPlatform.context)

        override fun post(messages: List<ReviewRequestMessage>) = Notifications.post(this@AndroidPlatform.context, messages)

        override fun schedule(enabled: Boolean) = Notifications.schedule(this@AndroidPlatform.context, enabled)
    }

    override fun file(name: String): TextFile = PrivateFile(File(context.filesDir, name))

    override fun formatDate(instant: Instant): String =
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(java.time.Instant.ofEpochSecond(instant.epochSeconds).atZone(ZoneId.systemDefault()))
}

/** The one `AppState` of the process: the screen and the background look share the accounts and what was seen. */
object RevueProcess {
    @Volatile
    private var shared: AppState? = null

    fun app(context: Context): AppState = shared ?: synchronized(this) {
        shared ?: AppState(AndroidPlatform(context)).also { shared = it }
    }
}

/**
 * The system dialogs of Android behind `PlatformUi`. It has to be made in `onCreate`: an activity takes
 * registrations for results only before it starts.
 */
class AndroidPlatformUi(private val activity: ComponentActivity) : PlatformUi {
    private var picking: CompletableDeferred<Uri?>? = null
    private val pick = activity.registerForActivityResult(ActivityResultContracts.GetContent()) { picking?.complete(it) }
    private var placing: CompletableDeferred<Uri?>? = null
    private val place = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { placing?.complete(it) }
    private var asking: CompletableDeferred<Boolean>? = null
    private val ask = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { asking?.complete(it) }

    @Composable
    override fun BackHandler(enabled: Boolean, onBack: () -> Unit) = androidx.activity.compose.BackHandler(enabled, onBack)

    override suspend fun pickFile(): PickedFile? {
        val answer = CompletableDeferred<Uri?>().also { picking = it }
        pick.launch("*/*")
        val uri = answer.await() ?: return null
        val resolver = activity.contentResolver
        val (name, size) = pickedFile(uri)
        return PickedFile(name, size, resolver.getType(uri) ?: "application/octet-stream") {
            withContext(Dispatchers.IO) { resolver.openInputStream(uri)?.use { it.readBytes() } }
        }
    }

    override suspend fun saveFile(name: String): FileSink? {
        val answer = CompletableDeferred<Uri?>().also { placing = it }
        place.launch(name)
        val uri = answer.await() ?: return null
        return FileSink { bytes ->
            withContext(Dispatchers.IO) {
                activity.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw IOException("the place cannot be written to")
            }
        }
    }

    override suspend fun askForNotifications(): Boolean {
        // Before Android 13 there is nothing to ask: notifications are allowed unless switched off in the system settings.
        if (Notifications.needsPermission && !Notifications.isAllowed(activity)) {
            val answer = CompletableDeferred<Boolean>().also { asking = it }
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            answer.await()
        }
        return Notifications.isAllowed(activity)
    }

    /** The name and the size of a file the person picked, as far as its provider tells. */
    private fun pickedFile(uri: Uri): Pair<String, Long?> {
        activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let(cursor::getString)
                val size = cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !cursor.isNull(it) }?.let(cursor::getLong)
                return (name ?: "file") to size
            }
        }
        return (uri.lastPathSegment ?: "file") to null
    }
}
