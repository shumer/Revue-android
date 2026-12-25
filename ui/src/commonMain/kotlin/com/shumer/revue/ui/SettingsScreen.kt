package com.shumer.revue.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.shumer.revue.Appearance
import com.shumer.revue.AppSettings
import com.shumer.revue.CodeFont
import com.shumer.revue.ErrorText
import kotlinx.coroutines.launch

/** The theme, the size of code, and the notification about review requests. */
@Composable
fun SettingsScreen(app: AppState, onBack: () -> Unit) {
    val settings by app.settings.settings.collectAsState()
    val updates by app.updates.state.collectAsState()
    val ui = LocalPlatformUi.current
    val notifier = app.platform.notifier
    var allowed by remember { mutableStateOf(notifier.isAllowed) }
    // The person may have switched notifications on or off in the system settings meanwhile.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = notifier.isAllowed }
    ScreenBackHandler(onBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            app.settings.error?.let { ErrorNotice("The settings could not be read or saved, so a choice made here may not last. ${ErrorText.describe(it)}") }

            Text("Theme", style = MaterialTheme.typography.titleSmall)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Appearance.entries.forEachIndexed { index, each ->
                    SegmentedButton(
                        selected = settings.appearance == each,
                        onClick = { app.settings.update { it.copy(appearance = each) } },
                        shape = SegmentedButtonDefaults.itemShape(index, Appearance.entries.size),
                    ) { Text(each.title) }
                }
            }

            Text("Code font", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                CodeFont.entries.forEachIndexed { index, each ->
                    SegmentedButton(
                        selected = settings.codeFont == each,
                        onClick = { app.settings.update { it.copy(codeFont = each) } },
                        shape = SegmentedButtonDefaults.itemShape(index, CodeFont.entries.size),
                        // Three names do not fit next to a check mark.
                        icon = {},
                    ) { Text(each.title, maxLines = 1) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Slider(
                    value = settings.codeFontSize.toFloat(),
                    onValueChange = { size -> app.settings.update { it.copy(codeFontSize = size.toInt()) } },
                    valueRange = AppSettings.CODE_FONT_SIZES.first.toFloat()..AppSettings.CODE_FONT_SIZES.last.toFloat(),
                    steps = AppSettings.CODE_FONT_SIZES.last - AppSettings.CODE_FONT_SIZES.first - 1,
                    modifier = Modifier.weight(1f),
                )
                Text("${settings.codeFontSize}", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
            }
            Text("Files, diffs, blame and code in comments are shown in this font, at this size.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            CodeText(AnnotatedString("val page = api.releases(page + 1)"), indentation = 0)

            Text("Log font size", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Slider(
                    value = settings.effectiveLogFontSize.toFloat(),
                    onValueChange = { size -> app.settings.update { it.copy(logFontSize = size.toInt()) } },
                    valueRange = AppSettings.LOG_FONT_SIZES.first.toFloat()..AppSettings.LOG_FONT_SIZES.last.toFloat(),
                    steps = AppSettings.LOG_FONT_SIZES.last - AppSettings.LOG_FONT_SIZES.first - 1,
                    modifier = Modifier.weight(1f),
                )
                Text("${settings.effectiveLogFontSize}", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
            }
            Text("The log of a job, in the same font. A smaller size fits more of a line.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            CodeText(AnnotatedString("> Task :shared:jvmTest 137 tests completed, 1 failed"), indentation = 0, style = logStyle())

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Show both line numbers in a diff", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "The line of the old file next to the line of the new one. It takes the width of about six characters of code.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = settings.showsBothLineNumbers, onCheckedChange = { on -> app.settings.update { it.copy(showsBothLineNumbers = on) } })
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Review requests", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "A notification when a pull request starts waiting for your review. Every account is looked at about every 15 minutes in the background, and every 5 while the app is open.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.notifiesReviewRequests,
                    onCheckedChange = { on ->
                        app.settings.update { it.copy(notifiesReviewRequests = on) }
                        notifier.schedule(on)
                        if (on && !allowed) app.scope.launch { allowed = ui.askForNotifications() }
                    },
                )
            }
            if (settings.notifiesReviewRequests && !allowed) {
                ErrorNotice("Notifications from Revue are switched off in the system settings of this phone, so none will show.")
            }
            app.reviewRequests.error?.let { ErrorNotice("The last look at the review queues failed. ${ErrorText.describe(it)}") }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Check for updates automatically", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Revue looks at its releases on GitHub shortly after it starts and every six hours. Nothing is downloaded until you tap Install.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = settings.checksForUpdates, onCheckedChange = { on -> app.settings.update { it.copy(checksForUpdates = on) } })
            }
            UpdateNotice(app)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { app.scope.launch { app.updates.check() } }, enabled = !updates.isBusy) { Text("Check now") }
                Text(
                    when {
                        updates.isChecking -> "Checking..."
                        updates.isChecked && updates.available == null && updates.error == null -> "Revue ${app.platform.version} is the latest version."
                        else -> "Revue ${app.platform.version}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // With an update on offer the notice above already says what went wrong.
            updates.error?.takeIf { updates.available == null }?.let { ErrorNotice("The check for updates failed. ${ErrorText.describe(it)}") }
        }
    }
}
