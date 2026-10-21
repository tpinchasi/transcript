package io.github.tpinchasi.perfectspouse.ui

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.tpinchasi.perfectspouse.Mic
import io.github.tpinchasi.perfectspouse.Models
import io.github.tpinchasi.perfectspouse.PcmFile
import io.github.tpinchasi.perfectspouse.VoiceReminder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Saying it instead of typing it, with the app's own Hebrew speech model
 * (VoiceReminder.transcribe), for a keyboard without a microphone (asked
 * for, 19.10.2026: the help's "איך…?"). Tap to listen, tap again to stop;
 * what was said comes to [onText]. [Dictation.note] is what to show below
 * the field while it listens or writes.
 */
class Dictation {
    enum class Stage { IDLE, LISTENING, WRITING }
    var stage by mutableStateOf(Stage.IDLE)
        internal set
    var seconds by mutableFloatStateOf(0f)
        internal set
    /** The microphone on (a car's link takes a moment), and a Bluetooth one's name if it's that (Mic.record). */
    internal var micOn by mutableStateOf(false)
    internal var via by mutableStateOf<String?>(null)
    /** Why it didn't work, to show below the field; "" none. */
    var problem by mutableStateOf("")
        internal set
    internal var stop = false

    /** What to show below the field while it listens or writes, or the problem. */
    val note: String
        get() = when (stage) {
            Stage.LISTENING -> if (!micOn) "רגע, מתחברים למיקרופון…"
            else (via?.let { "מקשיבים דרך ״$it״… 0:" } ?: "מקשיבים… 0:") + seconds.toInt().toString().padStart(2, '0') + ". כשתסיימו לדבר, נעצור לבד."
            Stage.WRITING -> "מתמללים את מה שאמרת…"
            Stage.IDLE -> problem
        }

    companion object {
        /** How long one may speak. */
        const val MAX_SECONDS = 20
    }
}

@Composable
fun rememberDictation(): Dictation = remember { Dictation() }

/** The microphone button for a text field's trailing icon. */
@Composable
fun DictateButton(d: Dictation, onText: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var gone by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { gone = true; d.stop = true } }

    fun start() {
        if (Models.speech(context) == null) { d.problem = "אפשר יהיה לדבר כשההורדה תסתיים. בינתיים — להקליד."; return }
        d.problem = ""; d.stop = false; d.seconds = 0f; d.micOn = false; d.via = null; d.stage = Dictation.Stage.LISTENING
        scope.launch {
            val heard = withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(context.cacheDir, "dictation.pcm").apply { delete() }
                    try {
                        PcmFile(file).use { pcm ->
                            // Done talking: it stops by itself (or a second tap).
                            val end = io.github.tpinchasi.perfectspouse.EndOfSpeech()
                            Mic.record(context, pcm, Dictation.MAX_SECONDS, onProgress = { s, l ->
                                if (end.heard(l, ((s - d.seconds) * 1000).toLong())) d.stop = true
                                d.seconds = s
                            }, shouldStop = { d.stop }, source = MediaRecorder.AudioSource.VOICE_RECOGNITION,
                                // In the car, the car's microphone.
                                bluetooth = true, onDevice = { d.via = it; d.micOn = true })
                            if (gone || pcm.seconds < VoiceReminder.MIN_SECONDS) return@runCatching ""
                            d.stage = Dictation.Stage.WRITING
                            VoiceReminder.transcribe(context, pcm)
                        }
                    } finally {
                        file.delete()
                    }
                }
            }
            if (gone) return@launch
            d.stage = Dictation.Stage.IDLE
            heard.onSuccess { text ->
                if (text.none { it.isLetterOrDigit() }) d.problem = "לא שמענו. אפשר לנסות שוב, קרוב יותר לטלפון." else onText(text)
            }.onFailure { d.problem = "לא הצלחנו לרשום את מה שאמרת. אפשר לנסות שוב, או להקליד." }
        }
    }

    // Asked for the microphone here, the first time; refused for good: where to allow it.
    var askedAt by remember { mutableStateOf(0L) }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) start()
        else d.problem = if (refusedWithoutAsking(askedAt, listOf(ok))) "כדי לדבר צריך לאפשר את המיקרופון בהגדרות הטלפון (הרשאות ← מיקרופון)."
        else "כדי לדבר צריך גישה למיקרופון. ההקלטה נשארת בטלפון ונמחקת מיד."
    }

    when (d.stage) {
        Dictation.Stage.IDLE -> IconButton(onClick = {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start()
            else { askedAt = android.os.SystemClock.elapsedRealtime(); mic.launch(Manifest.permission.RECORD_AUDIO) }
        }) { Icon(Icons.Default.Mic, "לשאול בקול", tint = MaterialTheme.colorScheme.primary) }
        Dictation.Stage.LISTENING -> IconButton(onClick = { d.stop = true }) {
            Icon(Icons.Default.Stop, "סיימתי", tint = MaterialTheme.colorScheme.error)
        }
        Dictation.Stage.WRITING -> IconButton(onClick = {}, enabled = false) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
    }
}
