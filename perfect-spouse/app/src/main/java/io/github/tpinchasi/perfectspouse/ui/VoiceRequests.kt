package io.github.tpinchasi.perfectspouse.ui

import android.Manifest
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.EndOfSpeech
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.Listen
import io.github.tpinchasi.perfectspouse.ListenService
import io.github.tpinchasi.perfectspouse.Mic
import io.github.tpinchasi.perfectspouse.Models
import io.github.tpinchasi.perfectspouse.PcmFile
import io.github.tpinchasi.perfectspouse.Settings
import io.github.tpinchasi.perfectspouse.VoiceReminder
import io.github.tpinchasi.perfectspouse.Voices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Settings' "בקשות בקול" (ListenService, VoiceRequests): on or off, when,
 * and whose voices may ask — each recorded once (VoiceEnrollDialog).
 */
@Composable
fun VoiceRequestsSection(settings: Settings, onChange: (Settings) -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    val state by ListenService.state.collectAsState()
    val name = remember(refresh) { Listen.name(context) }
    val voices = remember(refresh) { Voices.all(context) }
    val ready = remember(refresh, state) { Listen.ready(context) }
    var picking by remember { mutableStateOf(false) }
    var enrolling by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<String?>(null) }
    var hours by remember { mutableStateOf(false) }

    fun turnOn() {
        onChange(Settings.update(context) { it.copy(listen = true) })
        Models.ensureDownloads(context)
        ListenService.start(context)
        Jobs.changes.value++
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) turnOn() else nav.tell("כדי להקשיב לבקשות צריך גישה למיקרופון")
    }

    ListItem(
        headlineContent = { Text("להקשיב לבקשות בקול") },
        supportingContent = {
            Text(
                "כשמישהו שבחרת אומר ״" + name.ifEmpty { "השם שלך" } + ", …״ ומבקש ממך משהו, זה נוסף למשימות שלך. " +
                    "המיקרופון פתוח כל הזמן (כ-15% סוללה ביום), ושום דבר ממה שנשמע לא נשמר — רק הבקשות.",
            )
        },
        trailingContent = {
            Switch(settings.listen, onCheckedChange = { on ->
                if (!on) {
                    onChange(Settings.update(context) { it.copy(listen = false) })
                    ListenService.stop(context)
                    Jobs.changes.value++
                } else if (name.isEmpty()) nav.tell("קודם כותבים את השם שלך למעלה, ב״שמי״")
                else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) turnOn()
                else mic.launch(Manifest.permission.RECORD_AUDIO)
            })
        },
    )
    if (!settings.listen) return
    if (state.isNotEmpty()) Text(state, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    ListItem(
        headlineContent = { Text("מתי להקשיב") },
        trailingContent = {
            TextButton(onClick = { hours = true }) {
                Text(if (settings.listenFrom < 0 || settings.listenFrom == settings.listenTo) "תמיד" else Dates.bidi(ListenService.hhmm(settings.listenFrom) + "–" + ListenService.hhmm(settings.listenTo)))
            }
        },
    )
    if (hours) ChoiceDialog("מתי להקשיב?", listOf(0 to "תמיד", 1 to "רק בשעות שאבחר"), if (settings.listenFrom < 0) 0 else 1, { hours = false }) { c ->
        hours = false
        if (c == 0) onChange(Settings.update(context) { it.copy(listenFrom = -1, listenTo = -1) })
        else TimePickerDialog(context, { _, h1, m1 ->
            TimePickerDialog(context, { _, h2, m2 ->
                onChange(Settings.update(context) { it.copy(listenFrom = h1 * 60 + m1, listenTo = h2 * 60 + m2) })
            }, 23, 0, true).apply { setTitle("עד מתי?") }.show()
        }, 17, 0, true).apply { setTitle("מאיזו שעה?") }.show()
    }

    Text("מי יכול לבקש", style = MaterialTheme.typography.titleSmall)
    if (voices.isEmpty()) Text("עוד אף אחד. מוסיפים מישהו, והוא אומר ״היי $name״ כמה פעמים כדי שנכיר את הקול.", style = MaterialTheme.typography.bodyMedium)
    voices.forEach { v ->
        ListItem(
            headlineContent = { Text(v.person) },
            supportingContent = { Text("הקול שמור") },
            trailingContent = {
                Row {
                    TextButton(onClick = { enrolling = v.person }) { Text("להקליט שוב") }
                    TextButton(onClick = { removing = v.person }) { Text("להסיר") }
                }
            },
        )
    }
    OutlinedButton(onClick = { picking = true }, enabled = ready) { Text("להוסיף מישהו") }
    if (!ready) Text("אפשר להוסיף כשמודל ההאזנה יורד (73MB)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    if (picking) {
        val people = remember { VoiceReminder.people(context).map { it.first }.filter { p -> voices.none { it.person == p } } }
        if (people.isEmpty()) {
            picking = false
            nav.tell("קודם מוסיפים אותו לאנשים שלך")
        } else ChoiceDialog("מי יכול לבקש?", people.mapIndexed { i, p -> i to p }, -1, { picking = false }) { i ->
            picking = false
            enrolling = people[i]
        }
    }
    enrolling?.let { p -> VoiceEnrollDialog(p, name) { enrolling = null; Jobs.changes.value++ } }
    removing?.let { p ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("להסיר את " + Dates.bidi(p) + "?") },
            text = { Text("הקול שלו יימחק מהטלפון, ובקשות בקול ממנו לא ייקלטו.") },
            confirmButton = {
                TextButton(onClick = {
                    Voices.forget(context, p)
                    removing = null
                    Jobs.changes.value++
                }) { Text("להסיר") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("ביטול") } },
        )
    }
}

/** Times to say the name, at enrollment, and the most of them that may go unheard before advice is given. */
private const val TRIES = 5
private const val GOOD = 4
private const val TRY_SECONDS = 8
private const val SENTENCE_SECONDS = 15

/**
 * `person` says "היי <name>" [TRIES] times, then a sentence, into the phone,
 * from as far as they usually speak: each try is checked as the service
 * would hear it ("נשמע" or not), and the voice is kept from all of them
 * (Voices). Fewer than [GOOD] heard: advice to say it otherwise.
 */
@Composable
fun VoiceEnrollDialog(person: String, name: String, onDone: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val results = remember { mutableStateListOf<Pair<Boolean, String>>() }
    val clips = remember { mutableListOf<ShortArray>() }
    var busy by remember { mutableStateOf<String?>(null) }  // "recording", "checking", "saving"
    var level by remember { mutableFloatStateOf(0f) }
    var stop by remember { mutableStateOf(false) }
    val step = clips.size.coerceAtLeast(results.size)
    val sentence = results.size == TRIES

    fun record() {
        busy = "recording"
        stop = false
        scope.launch {
            val clip = withContext(Dispatchers.IO) {
                val f = File(context.cacheDir, "enroll.pcm").apply { delete() }
                try {
                    PcmFile(f).use { pcm ->
                        val end = EndOfSpeech()
                        var last = 0f
                        Mic.record(
                            context, pcm, if (sentence) SENTENCE_SECONDS else TRY_SECONDS,
                            onProgress = { s, l -> level = l; if (end.heard(l, ((s - last) * 1000).toLong())) stop = true; last = s },
                            shouldStop = { stop },
                            source = MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        )
                        val audio = pcm.read(0, pcm.size)
                        ShortArray(audio.size) { (audio[it] * 32767f).toInt().toShort() }
                    }
                } finally {
                    f.delete()
                }
            }
            clips += clip
            if (!sentence) {
                busy = "checking"
                results += withContext(Dispatchers.Default) { runCatching { Listen.check(context, clip, name) }.getOrElse { false to "" } }
                busy = null
                return@launch
            }
            busy = "saving"
            val ok = withContext(Dispatchers.Default) {
                val all = ShortArray(clips.sumOf { it.size }).also { a -> var at = 0; clips.forEach { c -> c.copyInto(a, at); at += c.size } }
                Voices.voiceprint(context, all)?.also { Voices.save(context, person, listOf(it)) } != null
            }
            busy = null
            nav.tell(if (ok) "הקול של " + Dates.bidi(person) + " נשמר. מעכשיו אפשר לבקש ממך בקול." else "לא שמענו מספיק דיבור. אפשר לנסות שוב, קרוב יותר.")
            onDone()
        }
    }

    AlertDialog(
        onDismissRequest = {},
        title = { Text("הקול של " + Dates.bidi(person)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!sentence) Text(
                    Dates.bidi(person) + " אומר/ת ״היי $name״ — $TRIES פעמים, פעם אחת בכל לחיצה, מהמרחק שבו בדרך כלל מדברים אליך בבית.",
                    style = MaterialTheme.typography.bodyMedium,
                ) else Text("ועכשיו משפט אחד, כמו בקשה רגילה — למשל ״$name, אני צריכה שתוריד את הזבל״.", style = MaterialTheme.typography.bodyMedium)
                results.forEachIndexed { i, (heard, text) ->
                    Text("${i + 1}. " + if (heard) "✓ נשמע" else "✗ לא נשמע" + if (text.isNotBlank()) " (״$text״)" else "", style = MaterialTheme.typography.bodySmall)
                }
                if (sentence && results.count { it.first } < GOOD) Text(
                    "רק ${results.count { it.first }} מתוך $TRIES נשמעו. כדאי לעצור רגע אחרי ״היי״, או להגיד ״שלום $name״ או ״$name״ בלבד.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                )
                when (busy) {
                    "recording" -> {
                        LinearProgressIndicator(progress = { level }, Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.tertiary)
                        Text("מקשיבים…", style = MaterialTheme.typography.bodySmall)
                    }
                    "checking" -> Text("בודקים…", style = MaterialTheme.typography.bodySmall)
                    "saving" -> Text("שומרים…", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            when (busy) {
                null -> TextButton(onClick = ::record) { Text(if (sentence) "להקליט משפט" else "להקליט (${step + 1} מתוך $TRIES)") }
                "recording" -> TextButton(onClick = { stop = true }) { Text("סיימתי") }
            }
        },
        dismissButton = { if (busy == null) TextButton(onClick = onDone) { Text("ביטול") } },
    )
}
