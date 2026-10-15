package io.github.tpinchasi.perfectspouse.ui

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Health
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.Shopping
import io.github.tpinchasi.perfectspouse.Mic
import io.github.tpinchasi.perfectspouse.PcmFile
import io.github.tpinchasi.perfectspouse.VoiceReminder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class Stage { RECORDING, WRITING, READING, CONFIRM, CONFIRM_LIST, FAILED, NO_MIC }

/** What was said for the shopping list: the things, and the words heard. */
private class ForList(val things: List<String>, val heard: String)

/**
 * "תזכורת קולית": records what the user says, writes it down and reads it
 * (VoiceReminder), then shows the reminder to confirm or fix — what, when,
 * and whose page it goes on — before it's saved. From Today and Reminders,
 * and from the home screen's widget (VoiceReminderWidget), recording at once.
 * `list`: from the shopping list ("להוסיף בקול"): what's said is things to
 * buy; elsewhere too, if it says so ("תוסיף לרשימה חלב").
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VoiceReminderSheet(list: Boolean = false, onDone: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf(Stage.RECORDING) }
    var elapsed by remember { mutableFloatStateOf(0f) }
    var level by remember { mutableFloatStateOf(0f) }
    var stop by remember { mutableStateOf(false) }
    var gone by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf("") }
    // The draft, as fixed by the user.
    var draft by remember { mutableStateOf<VoiceReminder.Draft?>(null) }
    var what by remember { mutableStateOf("") }
    var due by remember { mutableStateOf<Long?>(null) }
    var timed by remember { mutableStateOf(false) }
    var person by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    // For the shopping list: one thing per line, as fixed by the user.
    var things by remember { mutableStateOf("") }
    var heardForList by remember { mutableStateOf("") }
    val people = remember { VoiceReminder.people(context).map { it.first } }
    DisposableEffect(Unit) { onDispose { gone = true; stop = true } }

    fun start() {
        stage = Stage.RECORDING
        stop = false
        elapsed = 0f
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(context.cacheDir, "voice-reminder.pcm").apply { delete() }
                    try {
                        PcmFile(file).use { pcm ->
                            Mic.record(
                                pcm, VoiceReminder.MAX_SECONDS, onProgress = { s, l -> elapsed = s; level = l }, shouldStop = { stop },
                                source = MediaRecorder.AudioSource.VOICE_RECOGNITION,
                            )
                            if (gone) return@runCatching null
                            if (pcm.seconds < VoiceReminder.MIN_SECONDS) error("short")
                            stage = Stage.WRITING
                            val heard = VoiceReminder.transcribe(context, pcm)
                            if (heard.isBlank()) error("silent")
                            if (gone) return@runCatching null
                            stage = Stage.READING
                            if (list || VoiceReminder.forList(heard)) ForList(VoiceReminder.shoppingItems(context, heard), heard)
                            else VoiceReminder.understand(context, heard)
                        }
                    } finally {
                        file.delete()
                    }
                }
            }
            if (gone) return@launch
            result.onSuccess { r ->
                if (r is ForList) {
                    things = r.things.joinToString("\n")
                    heardForList = r.heard
                    stage = Stage.CONFIRM_LIST
                    return@onSuccess
                }
                val d = r as? VoiceReminder.Draft ?: return@onSuccess
                draft = d
                what = d.what
                due = d.due
                timed = d.timed
                person = d.person
                stage = Stage.CONFIRM
            }.onFailure {
                problem = when (it.message) {
                    "short", "silent" -> "לא שמענו מה אמרת. אפשר לנסות שוב, קרוב יותר לטלפון."
                    else -> "לא הצלחנו לרשום את התזכורת. אפשר לנסות שוב."
                }
                stage = Stage.FAILED
            }
        }
    }

    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) start() else stage = Stage.NO_MIC }
    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start()
        else mic.launch(Manifest.permission.RECORD_AUDIO)
    }

    ModalBottomSheet(onDismissRequest = onDone, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when (stage) {
                Stage.RECORDING -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Mic, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(10.dp))
                        Text(if (list) "מה להוסיף לרשימה?" else "מה להזכיר לך?", style = MaterialTheme.typography.titleLarge)
                    }
                    Text(
                        if (list) "לדבר כרגיל, למשל: ״חלב, לחם ושתי חבילות ביצים״." else "לדבר כרגיל, למשל: ״תזכיר לי מחר בשמונה להתקשר לאמא״.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LinearProgressIndicator(progress = { level }, Modifier.fillMaxWidth())
                    Text(
                        "0:%02d מתוך 0:%02d".format(elapsed.toInt(), VoiceReminder.MAX_SECONDS),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = { stop = true }, Modifier.fillMaxWidth()) { Text("סיימתי") }
                    TextButton(onClick = onDone, Modifier.align(Alignment.CenterHorizontally)) { Text("ביטול") }
                }
                Stage.WRITING, Stage.READING -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        when {
                            stage == Stage.WRITING -> "כותבים את מה שאמרת…"
                            list -> "מפרידים לפריטים…"
                            else -> "מבינים מה להזכיר ומתי…"
                        },
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                Stage.CONFIRM -> {
                    Text("התזכורת", style = MaterialTheme.typography.titleLarge)
                    OutlinedTextField(what, { what = it }, Modifier.fillMaxWidth(), label = { Text("על מה להזכיר?") })
                    TextButton(onClick = { picking = true }) {
                        Text(
                            due?.let { "מתי: " + if (timed) Dates.dayAndTime(it) else Dates.day(it) + " · לבחור שעה" } ?: "להוסיף מועד",
                        )
                    }
                    if (people.isNotEmpty()) {
                        Text("איפה לשמור", style = MaterialTheme.typography.titleSmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = person == null, onClick = { person = null }, label = { Text("אצלי") })
                            people.forEach { p ->
                                FilterChip(selected = person == p, onClick = { person = p }, label = { Text(Dates.bidi(p)) })
                            }
                        }
                    }
                    draft?.heard?.let { SmallNote("שמענו: ״$it״") }
                    Button(enabled = what.isNotBlank(), onClick = {
                        val d = draft!!.copy(what = what.trim(), due = due, timed = timed, person = person)
                        VoiceReminder.save(context, d)
                        nav.tell("התזכורת נשמרה" + (VoiceReminder.whenText(d)?.let { " · $it" } ?: ""))
                        onDone()
                    }, modifier = Modifier.fillMaxWidth()) { Text("לשמור") }
                    OutlinedButton(onClick = { start() }, Modifier.fillMaxWidth()) { Text("להקליט שוב") }
                    TextButton(onClick = onDone, Modifier.align(Alignment.CenterHorizontally)) { Text("ביטול") }
                }
                Stage.CONFIRM_LIST -> {
                    Text("להוסיף לרשימת הקניות", style = MaterialTheme.typography.titleLarge)
                    OutlinedTextField(things, { things = it }, Modifier.fillMaxWidth(), minLines = 3, label = { Text("פריט בכל שורה") })
                    SmallNote("שמענו: ״$heardForList״")
                    Button(enabled = things.isNotBlank(), onClick = {
                        val entries = things.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { Shopping.Entry(it) }
                        Shopping.add(context, entries, "")
                        Jobs.changes.value++
                        nav.tell(Dates.plural(entries.size, "נוסף לרשימה פריט אחד", "נוספו לרשימה 2 פריטים", "נוספו לרשימה {n} פריטים"))
                        // Said from elsewhere ("תוסיף לרשימה…"): show the list.
                        if (!list) nav.home(Tab.SHOPPING)
                        onDone()
                    }, modifier = Modifier.fillMaxWidth()) { Text("להוסיף לרשימה") }
                    OutlinedButton(onClick = { start() }, Modifier.fillMaxWidth()) { Text("להקליט שוב") }
                    TextButton(onClick = onDone, Modifier.align(Alignment.CenterHorizontally)) { Text("ביטול") }
                }
                Stage.FAILED -> {
                    Text(problem, style = MaterialTheme.typography.bodyLarge)
                    Button(onClick = { start() }, Modifier.fillMaxWidth()) { Text("לנסות שוב") }
                    TextButton(onClick = onDone, Modifier.align(Alignment.CenterHorizontally)) { Text("סגירה") }
                }
                Stage.NO_MIC -> {
                    Text(
                        "כדי לרשום תזכורת בקול צריך גישה למיקרופון. ההקלטה נשארת בטלפון ונמחקת כשהתזכורת נרשמת.",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Button(onClick = {
                        runCatching { context.startActivity(Health.appDetailsIntent(context)) }
                    }, Modifier.fillMaxWidth()) { Text("לפתוח את ההגדרות") }
                    TextButton(onClick = onDone, Modifier.align(Alignment.CenterHorizontally)) { Text("סגירה") }
                }
            }
        }
    }
    if (picking) DueTimePicker(due, onDismiss = { picking = false }) { at -> due = at; timed = true; picking = false }
}
