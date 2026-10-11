package io.github.tpinchasi.calltranscripts.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.tpinchasi.calltranscripts.PcmFile
import io.github.tpinchasi.calltranscripts.Recordings
import io.github.tpinchasi.calltranscripts.Store
import io.github.tpinchasi.calltranscripts.TranscribeService
import io.github.tpinchasi.calltranscripts.Voice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.sqrt

private const val RECORD_SECONDS = 30
private const val MIN_SECONDS = 10

private const val READ_HE = "שלום, זו הקלטה של הקול שלי, כדי שהאפליקציה תזהה אותי בשיחות. " +
    "בבוקר שתיתי קפה, קראתי את החדשות, ואחר כך יצאתי לעבודה. " +
    "בדרך התקשרתי לחבר כדי לקבוע פגישה לשבוע הבא, ביום שלישי בשעה ארבע. " +
    "אחד, שתיים, שלוש, ארבע, חמש, שש, שבע, שמונה, תשע, עשר. " +
    "אחר הצהריים עברתי בסופר, קניתי לחם, חלב וירקות, וחזרתי הביתה."

private const val READ_EN = "Hello, this is a recording of my voice, so the app can recognize me in calls. " +
    "This morning I had coffee, read the news, and then went to work. " +
    "On the way I called a friend to set up a meeting next Tuesday at four. " +
    "One, two, three, four, five, six, seven, eight, nine, ten. " +
    "In the afternoon I stopped at the store for bread, milk and vegetables, and went home."

/** Settings section: the owner's name and voice (Voice.kt). */
@Composable
fun VoiceSection(language: String?) {
    val context = LocalContext.current
    var profile by remember { mutableStateOf(Voice.load(context)) }
    var name by remember { mutableStateOf(profile.name) }
    var recording by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) recording = true else message = "The app needs the microphone to record your voice."
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            name,
            {
                name = it
                Voice.setName(context, it)
                profile = Voice.load(context)
            },
            label = { Text("Your name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            when {
                !profile.hasVoice -> "Record your voice, and calls are labelled with your name and the contact's " +
                    "instead of \"Speaker 1/2\". Your voice stays on the phone."
                profile.name.isBlank() -> "Your voice is saved. Enter your name to have calls labelled with it."
                else -> "Your voice is saved (${profile.samples.size} sample${if (profile.samples.size == 1) "" else "s"}). " +
                    "New calls are labelled \"${profile.name}\" and the contact's name. If a call gets it wrong, " +
                    "tap your speaker's name in it and choose \"This is me\" — that also teaches the app your voice in calls."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    recording = true
                } else {
                    permission.launch(Manifest.permission.RECORD_AUDIO)
                }
            }) { Text(if (profile.hasVoice) "Record again" else "Record my voice") }
            if (profile.hasVoice) {
                TextButton(onClick = {
                    Voice.forgetVoice(context)
                    profile = Voice.load(context)
                    message = "Your voice was deleted."
                }) { Text("Forget my voice") }
            }
        }
        if (profile.hasVoice && profile.name.isNotBlank()) {
            OutlinedButton(onClick = {
                val ids = Recordings.list(context).filter { Store.has(context, it) }.map { it.id }
                if (ids.isNotEmpty()) TranscribeService.nameSpeakers(context, ids)
                message = if (ids.isEmpty()) "No transcribed calls yet." else "Naming speakers in ${ids.size} calls…"
            }) { Text("Name speakers in earlier calls") }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }

    if (recording) {
        RecordDialog(
            text = if (language == "en") READ_EN else READ_HE,
            rtl = language != "en",
            onDone = { result ->
                recording = false
                profile = Voice.load(context)
                message = result
            },
        )
    }
}

/** Records the owner reading a short text, and saves the voiceprint. */
@Composable
private fun RecordDialog(text: String, rtl: Boolean, onDone: (String?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf("ready") }  // ready, recording, saving
    var elapsed by remember { mutableFloatStateOf(0f) }
    var level by remember { mutableFloatStateOf(0f) }
    var stop by remember { mutableStateOf(false) }

    fun start() {
        state = "recording"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(context.cacheDir, "my-voice.pcm").apply { delete() }
                    try {
                        PcmFile(file).use { pcm ->
                            record(context, pcm, onProgress = { s, l -> elapsed = s; level = l }, shouldStop = { stop })
                            if (pcm.seconds < MIN_SECONDS) return@runCatching "Recording too short — try again."
                            state = "saving"
                            val v = Voice.voiceprint(context, pcm) ?: return@runCatching "Couldn't hear enough speech — try again."
                            Voice.addSample(context, v)
                            "Your voice was saved."
                        }
                    } finally {
                        file.delete()
                    }
                }.getOrElse { "Recording failed: ${it.message}" }
            }
            onDone(result)
        }
    }

    AlertDialog(
        onDismissRequest = {},
        title = { Text("Record your voice") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Hold the phone as in a call and read this out at a normal pace " +
                        "($RECORD_SECONDS seconds; or just talk about anything):",
                    style = MaterialTheme.typography.bodyMedium,
                )
                CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth())
                }
                when (state) {
                    "recording" -> {
                        LinearProgressIndicator(progress = { elapsed / RECORD_SECONDS }, Modifier.fillMaxWidth())
                        LinearProgressIndicator(progress = { level }, Modifier.fillMaxWidth(),
                            color = MaterialTheme.colorScheme.tertiary)
                        Text("Recording… ${elapsed.toInt()}s", style = MaterialTheme.typography.bodySmall)
                    }
                    "saving" -> Text("Saving…", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            when (state) {
                "ready" -> TextButton(onClick = ::start) { Text("Start") }
                "recording" -> TextButton(enabled = elapsed >= MIN_SECONDS, onClick = { stop = true }) { Text("Done") }
            }
        },
        dismissButton = {
            if (state == "ready") TextButton(onClick = { onDone(null) }) { Text("Cancel") }
        },
    )
}

/** Records the microphone into `pcm` (16kHz) for up to RECORD_SECONDS, with
 *  the processing the phone applies to calls, so it sounds like a call. */
@SuppressLint("MissingPermission")  // checked before the dialog opens
private fun record(context: Context, pcm: PcmFile, onProgress: (Float, Float) -> Unit, shouldStop: () -> Boolean) {
    val rate = PcmFile.RATE
    val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    val rec = AudioRecord(
        MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate,
        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate),
    )
    check(rec.state == AudioRecord.STATE_INITIALIZED) { "microphone not available" }
    val buf = ShortArray(rate / 10)
    try {
        rec.startRecording()
        while (pcm.size < RECORD_SECONDS * rate && !shouldStop()) {
            val n = rec.read(buf, 0, buf.size)
            if (n <= 0) continue
            val samples = FloatArray(n) { buf[it] / 32768f }
            pcm.append(samples)
            val rms = sqrt(samples.sumOf { it.toDouble() * it } / n).toFloat()
            onProgress(pcm.seconds.toFloat(), (rms * 6).coerceAtMost(1f))
        }
    } finally {
        rec.stop()
        rec.release()
    }
}
