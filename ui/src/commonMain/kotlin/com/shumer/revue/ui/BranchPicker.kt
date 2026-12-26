package com.shumer.revue.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.shumer.revue.BranchSearch
import com.shumer.revue.ErrorText
import com.shumer.revue.GitHubClient
import com.shumer.revue.Loadable

/**
 * The one way to choose a branch: a button naming the chosen one, and a sheet that searches the branches on
 * GitHub. A menu of the first hundred does not reach the rest of a large repository.
 */
@Composable
fun BranchPicker(
    client: GitHubClient,
    repository: String,
    label: String,
    selection: String?,
    modifier: Modifier = Modifier,
    /** Stands before the chosen branch on the button, where the name alone would not say what it is for. */
    prefix: String = "",
    onPick: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) { PickerButton(label, selection?.let { prefix + it }) { open = true } }
    if (open) {
        Sheet(onDismiss = { open = false }) {
            BranchList(client, repository, selection) {
                open = false
                onPick(it)
            }
        }
    }
}

@Composable
private fun BranchList(client: GitHubClient, repository: String, selection: String?, onPick: (String) -> Unit) {
    val search = remember(client, repository) { BranchSearch(client) }
    val names by search.names.collectAsState()
    var text by remember { mutableStateOf("") }
    // Every key press restarts this, and that is the wait before GitHub is asked. See `BranchSearch.update`.
    LaunchedEffect(search, text) { search.update(repository, text) }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Search branches") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
        when (val found = names) {
            Loadable.Idle, Loadable.Loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            is Loadable.Failed -> ErrorNotice("The branches could not be loaded. ${ErrorText.describe(found.error)}", Modifier.padding(top = 8.dp))
            is Loadable.Loaded -> if (found.value.isEmpty()) {
                Text("No branches match", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 16.dp))
            } else {
                LazyColumn(Modifier.heightIn(max = 360.dp).padding(top = 8.dp)) {
                    items(found.value, key = { it }) { name ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { onPick(name) }.heightIn(min = 48.dp).padding(vertical = 8.dp),
                        ) {
                            // A long name wraps: the end of a branch name is what tells two of them apart.
                            Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            if (name == selection) Icon(Icons.Default.Check, contentDescription = "Chosen", modifier = Modifier.padding(start = 8.dp).size(20.dp))
                        }
                    }
                }
            }
        }
    }
}
