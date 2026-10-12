package io.github.tpinchasi.calltranscripts.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.tpinchasi.calltranscripts.Jobs
import io.github.tpinchasi.calltranscripts.Models
import io.github.tpinchasi.calltranscripts.NewRecordingJob
import io.github.tpinchasi.calltranscripts.Recording
import io.github.tpinchasi.calltranscripts.Recordings
import io.github.tpinchasi.calltranscripts.Settings
import io.github.tpinchasi.calltranscripts.Store
import io.github.tpinchasi.calltranscripts.TranscribeService
import io.github.tpinchasi.calltranscripts.formatTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val AUDIO_PERMISSION =
    if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

private fun granted(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

val dateFormat: DateTimeFormatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(onOpen: (Long) -> Unit, onSettings: () -> Unit, onWhatsApp: () -> Unit) {
    val context = LocalContext.current
    var resumeCount by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumeCount++
        onPauseOrDispose { }
    }
    val changes by Jobs.changes.collectAsState()
    val queue by Jobs.queue.collectAsState()
    val running by Jobs.running.collectAsState()
    val needsFileAccess by Jobs.liveNeedsFileAccess.collectAsState()

    var hasAudio by remember { mutableStateOf(granted(context, AUDIO_PERMISSION)) }
    var hasPhoneState by remember { mutableStateOf(granted(context, Manifest.permission.READ_PHONE_STATE)) }
    var hasNotifications by remember {
        mutableStateOf(Build.VERSION.SDK_INT < 33 || granted(context, Manifest.permission.POST_NOTIFICATIONS))
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasAudio = granted(context, AUDIO_PERMISSION)
        hasPhoneState = granted(context, Manifest.permission.READ_PHONE_STATE)
        hasNotifications = Build.VERSION.SDK_INT < 33 || granted(context, Manifest.permission.POST_NOTIFICATIONS)
    }
    var settings by remember { mutableStateOf(Settings.load(context)) }
    var unrestricted by remember { mutableStateOf(true) }
    var recordings by remember { mutableStateOf<List<Recording>>(emptyList()) }
    var transcribed by remember { mutableStateOf<Set<String>>(emptySet()) }
    var failed by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    LaunchedEffect(resumeCount, changes, hasAudio) {
        settings = Settings.load(context)
        unrestricted = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
        if (hasAudio) {
            withContext(Dispatchers.IO) {
                val list = Recordings.list(context)
                recordings = list
                transcribed = list.filter { Store.has(context, it) }.map { it.fileName }.toSet()
                failed = list.mapNotNull { r -> Store.loadError(context, r)?.let { r.fileName to it } }.toMap()
            }
        }
    }
    val modelReady = remember(settings, resumeCount) { Models.active(context, settings) != null }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Call transcripts") },
                actions = {
                    IconButton(onClick = onWhatsApp) { Icon(Icons.Default.Forum, "WhatsApp summaries") }
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Settings") }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Setup checklist: only what's still missing.
            if (!hasAudio) item {
                SetupItem("Allow access to your call recordings", "Allow") {
                    permissions.launch(
                        if (Build.VERSION.SDK_INT >= 33) arrayOf(AUDIO_PERMISSION, Manifest.permission.POST_NOTIFICATIONS)
                        else arrayOf(AUDIO_PERMISSION),
                    )
                }
            }
            if (hasAudio && !hasNotifications) item {
                SetupItem("Allow notifications, to see progress and finished transcripts", "Allow") {
                    permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                }
            }
            if (!modelReady) item {
                SetupItem("Choose a transcription model", "Choose", onSettings)
            }
            if (settings.anyAuto && settings.liveDuringCalls && !hasPhoneState) item {
                SetupItem("Allow phone-state access, to start transcribing as soon as a call starts", "Allow") {
                    permissions.launch(arrayOf(Manifest.permission.READ_PHONE_STATE))
                }
            }
            if (needsFileAccess && !Environment.isExternalStorageManager()) item {
                SetupItem(
                    "This phone hid the last call's recording until the call ended, so it couldn't be transcribed " +
                        "during the call. Allow \"All files access\" to fix that.",
                    "Allow",
                ) {
                    context.startActivity(
                        Intent(AndroidSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")),
                    )
                }
            }
            if (!unrestricted) item {
                SetupItem(
                    "Let transcription run in the background (battery: Unrestricted) — needed for automatic transcription",
                    "Allow",
                ) {
                    context.startActivity(
                        Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")),
                    )
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Transcribe new calls automatically", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Needs auto-record on in the Phone app (Settings → Record calls).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.autoTranscribe,
                        enabled = hasAudio && modelReady,
                        onCheckedChange = { on ->
                            settings = settings.copy(
                                autoTranscribe = on,
                                autoSinceSec = if (on) System.currentTimeMillis() / 1000 else settings.autoSinceSec,
                            )
                            Settings.save(context, settings)
                        },
                    )
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (settings.autoContacts.isNotEmpty()) {
                        Text(
                            "Your contacts — calls always transcribed, WhatsApp messages saved:",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            settings.autoContacts.keys.sorted().forEach { c ->
                                AssistChip(
                                    onClick = {
                                        settings = settings.withContact(c, false)
                                        Settings.save(context, settings)
                                    },
                                    label = { Text(c) },
                                    trailingIcon = { Icon(Icons.Default.Close, "Stop", Modifier.size(AssistChipDefaults.IconSize)) },
                                )
                            }
                        }
                    }
                    if (!settings.autoTranscribe) {
                        Text(
                            "Or tap ☆ next to a call to add that contact: their calls are transcribed and their WhatsApp messages saved from now on.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (settings.anyAuto) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Transcribe during calls", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Starts while you're still talking, so the transcript is ready about a minute after you hang up.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.liveDuringCalls,
                        onCheckedChange = { on ->
                            settings = settings.copy(liveDuringCalls = on)
                            Settings.save(context, settings)
                            if (on && !hasPhoneState) permissions.launch(arrayOf(Manifest.permission.READ_PHONE_STATE))
                        },
                    )
                }
            }
            running?.let { job ->
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(job.title, style = MaterialTheme.typography.titleSmall)
                            Text(
                                job.stage + if (queue.isNotEmpty()) "  ·  ${queue.size} more queued" else "",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (job.fraction > 0f) {
                                LinearProgressIndicator(progress = { job.fraction }, Modifier.fillMaxWidth())
                            } else {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                            TextButton(onClick = { TranscribeService.cancel(context) }) { Text("Cancel") }
                        }
                    }
                }
            }
            if (hasAudio && recordings.isEmpty()) item {
                Text(
                    "No call recordings found yet. Turn on auto-record in the Phone app " +
                        "(Settings → Record calls → Auto record calls); recordings appear here after each call.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 24.dp),
                )
            }
            items(recordings, key = { it.id }) { r ->
                RecordingRow(
                    r,
                    transcribed = r.fileName in transcribed,
                    error = failed[r.fileName],
                    queued = r.id in queue,
                    progress = running?.takeIf { it.recordingId == r.id }?.fraction,
                    canTranscribe = modelReady,
                    marked = r.contact?.let { it in settings.autoContacts } == true,
                    onOpen = { onOpen(r.id) },
                    onTranscribe = { TranscribeService.enqueue(context, listOf(r.id)) },
                    onMark = r.contact?.let { c ->
                        {
                            settings = settings.withContact(c, c !in settings.autoContacts)
                            Settings.save(context, settings)
                        }
                    },
                )
            }
        }
    }
}

@Composable
fun SetupItem(text: String, action: String, onClick: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.width(8.dp))
            Button(onClick = onClick) { Text(action) }
        }
    }
}

@Composable
private fun RecordingRow(
    r: Recording,
    transcribed: Boolean,
    error: String?,
    queued: Boolean,
    progress: Float?,
    canTranscribe: Boolean,
    marked: Boolean,
    onOpen: () -> Unit,
    onTranscribe: () -> Unit,
    onMark: (() -> Unit)?,
) {
    Card(
        Modifier.fillMaxWidth().then(if (transcribed) Modifier.clickable(onClick = onOpen) else Modifier),
    ) {
        Row(Modifier.padding(start = 4.dp, end = 16.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onMark != null) {
                IconButton(onClick = onMark) {
                    Icon(
                        if (marked) Icons.Default.Star else Icons.Default.StarBorder,
                        if (marked) "Remove from your contacts" else "Add to your contacts: transcribe their calls, save their WhatsApp messages",
                        tint = if (marked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(r.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    r.time.format(dateFormat) + "  ·  " + formatTime(r.durationMs / 1000.0),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (error != null && !transcribed) {
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 2)
                }
            }
            Spacer(Modifier.width(8.dp))
            when {
                progress != null -> CircularProgressIndicator(Modifier.size(28.dp))
                queued -> Text("Queued", style = MaterialTheme.typography.labelMedium)
                transcribed -> TextButton(onClick = onOpen) { Text("Open") }
                else -> OutlinedButton(onClick = onTranscribe, enabled = canTranscribe) {
                    Text(if (error != null) "Retry" else "Transcribe")
                }
            }
        }
    }
}
