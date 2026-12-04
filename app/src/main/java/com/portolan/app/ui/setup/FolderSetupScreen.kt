package com.portolan.app.ui.setup

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** The Documents folder on primary storage, as an initial location for the folder picker. */
private val DOCUMENTS_URI: Uri = DocumentsContract.buildDocumentUri(
    "com.android.externalstorage.documents",
    "primary:Documents",
)

/**
 * Asks the user to pick or create the Portolan folder. [onChooseFolder] sets it up and returns
 * false when the folder cannot be used; [onDone] runs after a successful choice.
 */
@Composable
fun FolderSetupScreen(onChooseFolder: suspend (Uri) -> Boolean, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        error = null
        scope.launch {
            val ok = onChooseFolder(uri)
            busy = false
            if (ok) onDone() else error = "Portolan can't use that folder. Please choose another one."
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Choose your Portolan folder", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Portolan keeps your maps and tracks in a folder you choose, so they survive " +
                "reinstalling the app or moving to a new phone. Pick or create a folder such as " +
                "Documents/Portolan.",
            style = MaterialTheme.typography.bodyLarge,
        )
        if (busy) {
            CircularProgressIndicator()
        } else {
            Button(onClick = { picker.launch(DOCUMENTS_URI) }) { Text("Choose folder") }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
