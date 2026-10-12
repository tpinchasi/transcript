package io.github.tpinchasi.calltranscripts.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.calltranscripts.Device
import io.github.tpinchasi.calltranscripts.ModelInfo
import io.github.tpinchasi.calltranscripts.Models
import io.github.tpinchasi.calltranscripts.Settings
import io.github.tpinchasi.calltranscripts.WhisperLib
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var settings by remember { mutableStateOf(Settings.load(context)) }
    fun update(s: Settings) { settings = s; Settings.save(context, s) }

    var tick by remember { mutableIntStateOf(0) }
    var downloads by remember { mutableStateOf<Map<String, Float>>(emptyMap()) }
    var installed by remember { mutableStateOf<List<File>>(emptyList()) }
    val bundled = remember { Models.bundled(context) }
    val active = remember(settings, installed) { Models.active(context, settings) }
    LaunchedEffect(Unit) {
        while (true) {
            downloads = Models.pollDownloads(context)
            installed = Models.installed(context)
            delay(if (downloads.isEmpty()) 3000 else 1000)
            tick++
        }
    }
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf<String?>(null) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        importing = "Copying model… (about a minute)"
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { Models.import(context, uri) } }
            installed = Models.installed(context)
            result.onSuccess { update(settings.copy(model = it)) }
            importing = result.fold({ "Imported $it" }, { "Import failed: ${it.message}" })
            delay(4000)
            importing = null
        }
    }
    val extra = installed.filter { f -> Models.catalog.none { it.file == f.name } }
        .map { ModelInfo(it.name, it.name.removePrefix("ggml-").removeSuffix(".bin"), (it.length() / 1048576).toInt(), null, "Copied to the phone") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { Section("Transcription model") }
            items(Models.catalog + extra, key = { it.file }) { m ->
                val file = installed.firstOrNull { it.name == m.file }
                val builtIn = m.file in bundled
                ModelRow(
                    if (builtIn) m.copy(note = m.note + " Built into the app.") else m,
                    installed = file != null || builtIn,
                    deletable = file != null,
                    selected = active?.name == m.file,
                    progress = downloads[m.file],
                    onSelect = { update(settings.copy(model = m.file)) },
                    onDownload = { Models.download(context, m); tick++ },
                    onDelete = {
                        file?.delete()
                        installed = Models.installed(context)
                        if (settings.model == m.file) update(settings.copy(model = null))
                    },
                )
            }
            item {
                Column {
                    OutlinedButton(enabled = importing == null, onClick = { importLauncher.launch(arrayOf("*/*")) }) {
                        Text("Import a model file…")
                    }
                    Text(
                        importing ?: "For any other ggml model file copied to the phone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item { Section("Summaries") }
            item {
                val m = Models.summaryModel
                val file = remember(tick, installed) { Models.summaryModelFile(context) }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ModelRow(
                        m,
                        installed = file != null,
                        deletable = file != null,
                        selected = file != null && settings.summaries,
                        progress = downloads[m.file],
                        onSelect = { update(settings.copy(summaries = !settings.summaries)) },
                        onDownload = { Models.download(context, m); tick++ },
                        onDelete = { file?.delete(); tick++ },
                    )
                    Text(
                        if (file == null) "Summaries run on the phone with a small model (one-time 4.9GB download). " +
                            "Nothing is sent anywhere."
                        else if (settings.summaries) "Each call is summarized after it's transcribed. Tap the model to turn this off."
                        else "Automatic summaries are off (tap the model to turn on). You can still summarize a call from its page.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                // Gemma's vision part: reads pictures and documents in chats.
                val m = Models.visionModel
                val file = remember(tick, installed) { Models.visionModelFile(context) }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ModelRow(
                        m,
                        installed = file != null,
                        deletable = file != null,
                        selected = file != null,
                        progress = downloads[m.file],
                        onSelect = {},
                        onDownload = { Models.download(context, m); tick++ },
                        onDelete = { file?.delete(); tick++ },
                    )
                    Text(
                        "Reads the text in pictures and PDFs (an invitation's date and place) in WhatsApp chats, " +
                            "on the phone, with the summary model. One-time 950MB download.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Keep the model loaded after a summary", style = MaterialTheme.typography.titleSmall)
                    Choices(
                        listOf(0 to "No", 5 to "5 min", 15 to "15 min", 60 to "1 hour"),
                        settings.keepModelMinutes,
                    ) { update(settings.copy(keepModelMinutes = it)) }
                    Text(
                        "Loading it takes 5–10 seconds and about 3GB of memory. Kept loaded, the next summary " +
                            "starts right away; it's freed early if the phone runs low on memory or a call starts.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item { Section("Your voice") }
            item { VoiceSection(settings.language) }
            item { Section("Language") }
            item {
                Choices(
                    listOf("he" to "Hebrew", "en" to "English", null to "Auto-detect"),
                    settings.language,
                ) { update(settings.copy(language = it)) }
            }
            item { Section("Speakers") }
            item {
                Choices(
                    listOf(2 to "2 (phone call)", 3 to "3", 4 to "4", -1 to "Auto-detect", 0 to "Off"),
                    settings.speakers,
                ) { update(settings.copy(speakers = it)) }
            }
            item { Section("Decoding") }
            item {
                Choices(listOf(1 to "Fast (greedy)", 5 to "Thorough (beam 5, slower)"), settings.beamSize) {
                    update(settings.copy(beamSize = it))
                }
            }
            item { Section("CPU threads") }
            item {
                val auto = remember { Device.mainCores() }
                Choices(
                    listOf(0 to "Auto ($auto)") + listOf(2, 4, 6, 8).map { it to "$it" },
                    settings.threads,
                ) { update(settings.copy(threads = it)) }
            }
            item {
                Text(
                    "whisper.cpp: " + remember { WhisperLib.nativeSystemInfo() },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            FilterChip(selected = value == selected, onClick = { onSelect(value) }, label = { Text(label) })
        }
    }
}

@Composable
private fun ModelRow(
    m: ModelInfo,
    installed: Boolean,
    deletable: Boolean,
    selected: Boolean,
    progress: Float?,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(Modifier.fillMaxWidth().then(if (installed) Modifier.clickable(onClick = onSelect) else Modifier)) {
        Row(Modifier.padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = onSelect, enabled = installed)
            Column(Modifier.weight(1f)) {
                Text(m.label, style = MaterialTheme.typography.titleSmall)
                Text("${m.sizeMb} MB · ${m.note}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (progress != null) {
                    LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth().padding(top = 6.dp))
                }
            }
            when {
                deletable -> TextButton(onClick = onDelete) { Text("Delete") }
                progress != null -> Text("${(progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                m.url != null -> OutlinedButton(onClick = onDownload) { Text("Download") }
            }
        }
    }
}
