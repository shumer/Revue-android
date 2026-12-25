package com.shumer.revue.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.shumer.revue.Account
import com.shumer.revue.AccountSnapshot
import com.shumer.revue.ApiAddress
import com.shumer.revue.ErrorText
import com.shumer.revue.GitHubClient
import com.shumer.revue.Loadable
import com.shumer.revue.SsoStatus
import com.shumer.revue.TokenKind
import com.shumer.revue.TokenReport
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** A token that was checked, with the address it was checked against. Only this pair can be saved. */
private class CheckedToken(val token: String, val baseUrl: String, val report: TokenReport)

/** Add an account: paste a token, see what it can do, save it. `onBack` is null when there is no account to go back to. */
@Composable
fun AddAccountScreen(app: AppState, onBack: (() -> Unit)?, onSaved: () -> Unit) {
    // Plain `remember`, never `rememberSaveable`: the token must not be written into saved instance state.
    var token by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf("") }
    var showAdvanced by remember { mutableStateOf(false) }
    var check by remember { mutableStateOf<Loadable<CheckedToken>>(Loadable.Idle) }
    var saveError by remember { mutableStateOf<String?>(null) }
    // The check dies with the screen: its answer has nowhere else to go.
    val scope = rememberCoroutineScope()
    val baseUrl = ApiAddress.parse(address)

    fun runCheck() {
        val url = baseUrl ?: return
        check = Loadable.Loading
        saveError = null
        scope.launch {
            check = try {
                Loadable.Loaded(CheckedToken(token, url, app.accounts.inspect(token, url)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Loadable.Failed(e)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Add account") },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            app.accounts.loadError?.let {
                ErrorNotice("The saved accounts could not be read, so the list starts empty. ${ErrorText.describe(it)}")
            }
            Text(
                "Paste a GitHub personal access token, classic or fine-grained. It is stored encrypted on this phone and sent only to GitHub.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = token,
                onValueChange = {
                    token = it
                    // What was learned belongs to the token that was checked, not to this one.
                    check = Loadable.Idle
                },
                label = { Text("Token") },
                singleLine = true,
                visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                trailingIcon = { TextButton(onClick = { showToken = !showToken }) { Text(if (showToken) "Hide" else "Show") } },
                modifier = Modifier.fillMaxWidth(),
            )
            if (showAdvanced) {
                OutlinedTextField(
                    value = address,
                    onValueChange = {
                        address = it
                        check = Loadable.Idle
                    },
                    label = { Text("API address") },
                    placeholder = { Text(GitHubClient.DEFAULT_BASE_URL) },
                    supportingText = {
                        Text(
                            if (baseUrl == null) "The address has to start with https://, because the token is sent to it."
                            else "Leave empty for github.com. GitHub Enterprise Server: https://host/api/v3",
                        )
                    },
                    isError = baseUrl == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                TextButton(onClick = { showAdvanced = true }) { Text("Advanced: another API address") }
            }

            val checked = (check as? Loadable.Loaded)?.value
            if (checked == null) {
                Button(
                    onClick = ::runCheck,
                    enabled = token.isNotBlank() && baseUrl != null && check !is Loadable.Loading,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) {
                    if (check is Loadable.Loading) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Checking")
                    } else {
                        Text("Check token")
                    }
                }
            }
            (check as? Loadable.Failed)?.let { ErrorNotice(ErrorText.describe(it.error)) }

            if (checked != null) {
                TokenReportCard(checked.report)
                saveError?.let { ErrorNotice(it) }
                Button(
                    onClick = {
                        try {
                            app.add(checked.token, checked.baseUrl, checked.report)
                            onSaved()
                        } catch (e: Exception) {
                            saveError = "The account could not be saved. ${ErrorText.describe(e)}"
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) { Text("Save account") }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** What the token can see, and what it cannot until something is done about it. */
@Composable
private fun TokenReportCard(report: TokenReport) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            report.user.name?.takeIf { it.isNotBlank() }?.let { "${report.user.login} ($it)" } ?: report.user.login,
            style = MaterialTheme.typography.titleMedium,
        )
        ReportLine("Token", tokenKindName(report.kind))
        ReportLine(
            "Scopes",
            when {
                // Fine-grained tokens report no scopes, which is not the same as having no access.
                report.scopes == null -> "Not reported for this kind of token. A missing permission shows up as an error on the screen that needs it."
                report.scopes.isNullOrEmpty() -> "None"
                else -> report.scopes.orEmpty().joinToString(", ")
            },
        )
        ReportLine(
            "Expires",
            report.expiresAt?.let {
                DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                    .format(java.time.Instant.ofEpochSecond(it.epochSeconds).atZone(ZoneId.systemDefault()))
            } ?: "No expiry reported",
        )
        if (report.missingScopes.isNotEmpty()) {
            Warning(
                report.missingScopes.joinToString(" ") { scope ->
                    when (scope) {
                        "repo" -> "The scope repo is missing, so private repositories are hidden."
                        "read:org" -> "The scope read:org is missing, so organizations are hidden."
                        else -> "The scope $scope is missing."
                    }
                },
            )
        }
        when (val sso = report.sso) {
            SsoStatus.Authorized -> Unit
            is SsoStatus.Partial -> Warning(
                "${sso.organizationCount} ${if (sso.organizationCount == 1) "organization is" else "organizations are"} hidden until this token " +
                    "is authorized for single sign-on. On GitHub: Settings, Developer settings, Personal access tokens, Configure SSO.",
            )
            is SsoStatus.Required -> {
                Warning("This token is not authorized for the organization's single sign-on, so its pull requests are hidden.")
                // The link comes from a response header, so only a web address is ever opened.
                sso.authorizationUrl?.takeIf { it.startsWith("https://") }?.let { url ->
                    val uriHandler = LocalUriHandler.current
                    OutlinedButton(onClick = { uriHandler.openUri(url) }) { Text("Authorize on GitHub") }
                }
            }
        }
    }
}

@Composable
private fun ReportLine(label: String, value: String) {
    Row {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(72.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun Warning(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onTertiaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(8.dp))
            .padding(12.dp),
    )
}

private fun tokenKindName(kind: TokenKind): String = when (kind) {
    TokenKind.CLASSIC -> "Classic"
    TokenKind.FINE_GRAINED -> "Fine-grained"
    TokenKind.OAUTH -> "OAuth"
    TokenKind.UNKNOWN -> "Unknown kind"
}

/** The account switcher: choose an account, remove one, add another. */
@Composable
fun AccountSheet(app: AppState, snapshot: AccountSnapshot, onDismiss: () -> Unit, onAddAccount: () -> Unit, onSettings: () -> Unit) {
    var removing by remember { mutableStateOf<Account?>(null) }
    var removeError by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            Text("Accounts", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            removeError?.let { ErrorNotice(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
            for (account in snapshot.accounts) {
                val selected = account.id == snapshot.selectedId
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            app.accounts.select(account.id)
                            onDismiss()
                        }
                        .heightIn(min = 64.dp)
                        .padding(start = 24.dp, end = 8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(account.login, style = MaterialTheme.typography.bodyLarge, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                        Text(
                            listOfNotNull(
                                tokenKindName(account.tokenKind) + " token",
                                account.apiBaseUrl.takeIf { it != GitHubClient.DEFAULT_BASE_URL }?.removePrefix("https://"),
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (selected) Icon(Icons.Default.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary)
                    IconButton(onClick = { removing = account }) {
                        Icon(Icons.Default.Delete, contentDescription = "Remove ${account.login}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        onDismiss()
                        onAddAccount()
                    }
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 24.dp),
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(16.dp))
                Text("Add account", style = MaterialTheme.typography.bodyLarge)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        onDismiss()
                        onSettings()
                    }
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 24.dp),
            ) {
                Icon(Icons.Default.Settings, contentDescription = null)
                Spacer(Modifier.width(16.dp))
                Text("Settings", style = MaterialTheme.typography.bodyLarge)
            }
        }
    }

    removing?.let { account ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${account.login}?") },
            text = { Text("The account and its token are deleted from this phone. The token itself stays valid on GitHub.") },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    try {
                        app.remove(account)
                        removeError = null
                    } catch (e: Exception) {
                        removeError = "The account could not be removed. ${ErrorText.describe(e)}"
                    }
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}
