package com.portolan.app.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import com.portolan.app.AppContainer
import com.portolan.app.PortolanApplication
import com.portolan.app.data.location.LocationRepository
import com.portolan.app.data.settings.CoordinateFormat
import com.portolan.app.data.settings.LandUnits
import com.portolan.app.data.settings.Settings
import com.portolan.app.ui.map.MARINE_SAFETY_TEXT
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The `settings` route: Land units and coordinate format, screen-on, quilting, crop, the GPS
 * interval, the Portolan folder (with "Change folder…") and an About line. Every change is saved at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val container = remember(context) { (context.applicationContext as PortolanApplication).container }
    val settings by container.settingsRepository.settings.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    fun update(transform: (Settings) -> Settings) {
        scope.launch { container.settingsRepository.update(transform) }
    }

    var folderBusy by remember { mutableStateOf(false) }
    var folderMessage by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        folderBusy = true
        folderMessage = null
        scope.launch {
            folderMessage = changeFolder(context, container, uri)
            folderBusy = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        val s = settings ?: return@Scaffold
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            SectionTitle("Land units")
            Choice("Imperial (mi, ft, mph)", s.landUnits == LandUnits.IMPERIAL) {
                update { it.copy(landUnits = LandUnits.IMPERIAL) }
            }
            Choice("Metric (km, m, km/h)", s.landUnits == LandUnits.METRIC) {
                update { it.copy(landUnits = LandUnits.METRIC) }
            }
            Hint("Marine always uses nautical miles and knots.")

            SectionTitle("Land coordinates")
            for (format in CoordinateFormat.entries) {
                Choice(format.label(), s.landCoordinateFormat == format) {
                    update { it.copy(landCoordinateFormat = format) }
                }
            }
            Hint("Marine always uses degrees and decimal minutes.")
            Toggle(
                "Course line in Land",
                "A line ahead of you to where you'll be in 5, 15 and 30 minutes",
                s.landCourseLine,
            ) { on -> update { it.copy(landCourseLine = on) } }
            Hint("Marine always shows the course line.")

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Toggle("Keep screen on", "While a map is open", s.keepScreenOn) { on ->
                update { it.copy(keepScreenOn = on) }
            }
            Toggle("Show adjacent maps", "Draw every map that covers the view", s.quilting) { on ->
                update { it.copy(quilting = on) }
            }
            Toggle("Crop to map edge", "Hide the collar outside the neatline", s.crop) { on ->
                update { it.copy(crop = on) }
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle("GPS interval")
            for (seconds in LocationRepository.INTERVAL_CHOICES_S) {
                Choice(gpsIntervalLabel(seconds), s.gpsIntervalS == seconds) {
                    update { it.copy(gpsIntervalS = seconds) }
                }
            }
            Hint("Longer intervals save battery. The course line is hidden at 15 s and 30 s.")

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle("Portolan folder")
            val folderName by produceState<String?>(initialValue = null, s.folderUri) {
                value = s.folderUri?.let { folderNameOf(context, Uri.parse(it)) }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    folderName ?: if (s.folderUri == null) "Not set" else "…",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                )
                TextButton(onClick = { picker.launch(s.folderUri?.let(Uri::parse)) }, enabled = !folderBusy) {
                    Text(if (folderBusy) "Scanning…" else "Change folder…")
                }
            }
            Hint(
                folderMessage
                    ?: "Maps and tracks in the new folder are added; nothing is moved from the old one.",
            )

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle("About")
            Text(
                "Portolan ${appVersion(context)}\n$MARINE_SAFETY_TEXT",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

/**
 * Makes the tree at [uri] the Portolan folder: persists read/write permission, stores it as
 * `folderUri`, creates the subfolders and scans `Maps/`. Files in the old folder stay where they
 * are. Returns the line to show the user.
 */
private suspend fun changeFolder(context: Context, container: AppContainer, uri: Uri): String =
    withContext(Dispatchers.IO) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val taken = runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
        if (taken.isFailure) return@withContext "Portolan can't use that folder. Please choose another one."
        container.settingsRepository.update { it.copy(folderUri = uri.toString()) }
        val folder = container.portolanFolder()
            ?: return@withContext "Portolan can't use that folder. Please choose another one."
        if (runCatching { folder.ensureLayout() }.isFailure) {
            return@withContext "Portolan can't write to that folder. Please choose another one."
        }
        // The settings mirror follows the current folder; start it if it was never started.
        container.settingsMirror.start(container.applicationScope)
        val summary = container.folderScanner.scan()
        buildString {
            append("Folder changed. ")
            append(if (summary.added == 1) "1 map added" else "${summary.added} maps added")
            if (summary.failed > 0) append(", ${summary.failed} could not be read")
            if (summary.notGeoreferenced.isNotEmpty()) {
                append(", ${summary.notGeoreferenced.size} without map coordinates")
            }
            append('.')
        }
    }

private suspend fun folderNameOf(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    runCatching { DocumentFile.fromTreeUri(context, uri)?.name }.getOrNull()
}

private fun appVersion(context: Context): String =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
        .getOrNull() ?: ""

private fun gpsIntervalLabel(seconds: Int): String = when (seconds) {
    1 -> "1 s — boating"
    15 -> "15 s — long hikes"
    30 -> "30 s — battery saver"
    else -> "$seconds s"
}

private fun CoordinateFormat.label(): String = when (this) {
    CoordinateFormat.UTM -> "UTM"
    CoordinateFormat.MGRS -> "MGRS"
    CoordinateFormat.LATLON_DECIMAL -> "Lat/lon, decimal degrees"
    CoordinateFormat.LATLON_DMS -> "Lat/lon, degrees minutes seconds"
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Choice(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Toggle(label: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Switch) { onChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
