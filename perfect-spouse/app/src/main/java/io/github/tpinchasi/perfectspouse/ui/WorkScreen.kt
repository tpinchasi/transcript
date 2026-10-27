package io.github.tpinchasi.perfectspouse.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Device
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.Backlog
import io.github.tpinchasi.perfectspouse.Models
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.tpinchasi.perfectspouse.Recording
import io.github.tpinchasi.perfectspouse.Recordings
import io.github.tpinchasi.perfectspouse.Settings
import io.github.tpinchasi.perfectspouse.TranscribeService
import java.time.ZoneId

/** One thing in the queue, as shown, and how to take it off. */
private class Waiting(val key: String, val title: String, val detail: String, val icon: ImageVector, val remove: () -> Unit)

/**
 * "מה קורה עכשיו": the job being done — what, for whom, how far along, for
 * how long, and why it may be slow — and the queue after it. The job can be
 * stopped, and each thing in the queue taken off; neither is picked up again
 * by itself (Jobs.skipped, Chat.skippedTo), but "לסכם" on its page does it.
 * Asked for: long work left people not knowing what the app was doing, with
 * no way to stop one thing (16.10.2026). From Today's work card and the
 * progress notification.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkScreen() {
    val context = LocalContext.current
    val nav = LocalNav.current
    val running by Jobs.running.collectAsState()
    val current by Jobs.current.collectAsState()
    val since by Jobs.currentSince.collectAsState()
    val queue by Jobs.queue.collectAsState()
    val chats by Jobs.chats.collectAsState()
    val background by Jobs.background.collectAsState()
    val summaryOnly by Jobs.summaryOnly.collectAsState()
    val whole by Jobs.whole.collectAsState()
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var gentle by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    Ticker(1000) {
        now = SystemClock.elapsedRealtime()
        gentle = Device.gentleThread != null
        saving = Device.powerSaving()
    }
    val recordings by loaded(queue.toList() to current, emptyMap<Long, Recording>()) { Recordings.list(context).associateBy { it.id } }
    // Before the summary model is in: what waits for it (Backlog).
    val refresh = rememberRefresh()
    val forModel by loaded(refresh, Pair(emptyList<Jobs.ChatJob>(), emptyList<Recording>())) {
        Backlog.waitingChats(context) to Backlog.waitingCalls(context)
    }
    var status by remember { mutableStateOf<Models.Status?>(null) }
    Ticker(2000) { status = withContext(Dispatchers.IO) { Models.status(context) } }
    val settings = remember { Settings.load(context) }
    fun who(r: Recording) = settings.personFor(r.contact ?: r.title)

    val waiting = buildList {
        for (id in queue) {
            if (id == Jobs.LIVE_CALL) continue  // a call going on now: not to stop from here
            val r = recordings[id]
            add(
                Waiting(
                    "r$id",
                    r?.let { "השיחה עם " + Dates.bidi(who(it)) } ?: "שיחה",
                    listOfNotNull(
                        r?.let { Dates.dayAndTime(it.time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()) },
                        r?.let { Dates.length(it.durationMs / 1000.0) },
                        when (id) {
                            in summaryOnly -> "רק הסיכום"
                            in whole -> "כל השיחה"
                            else -> "תמלול וסיכום"
                        },
                        if (id in background) "מלפני שהוספת, אחרי השאר" else null,
                    ).joinToString(" · "),
                    Icons.Default.Call,
                ) {
                    TranscribeService.remove(context, listOf(id))
                    nav.tell("לא נסכם את זה")
                },
            )
        }
        for (c in chats) {
            add(
                Waiting("c" + c.key, Jobs.chatTitle(c), Jobs.chatDetail(c), Icons.AutoMirrored.Filled.Chat) {
                    TranscribeService.remove(context, emptyList(), listOf(c.key))
                    nav.tell("לא נסכם את זה")
                },
            )
        }
    }

    val forDownload = buildList {
        for (c in forModel.first) add(
            Waiting("w" + c.key, Jobs.chatTitle(c), Jobs.chatDetail(c), Icons.AutoMirrored.Filled.Chat) {
                Backlog.forget(context, c.key)
                nav.tell("לא נסכם את זה")
            },
        )
        for (r in forModel.second) add(
            Waiting(
                "wr${r.id}", "השיחה עם " + Dates.bidi(who(r)),
                listOf(Dates.dayAndTime(r.time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()), "תומללה, תסוכם אחרי ההורדה").joinToString(" · "),
                Icons.Default.Call,
            ) {
                Jobs.skip(context, listOf(r.id))
                Jobs.changes.value++
                nav.tell("לא נסכם את זה")
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("מה קורה עכשיו") },
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה") } },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val job = running
            if (job == null && waiting.isEmpty() && forDownload.isEmpty()) {
                item {
                    EmptyState(
                        Icons.Default.HourglassEmpty, "אין עבודה כרגע",
                        "שיחות והודעות חדשות מסוכמות כשהן מגיעות. כשיש מה לעשות, רואים כאן מה נעשה ומה מחכה.",
                    )
                }
                return@LazyColumn
            }
            job?.let { j ->
                item {
                    CurrentCard(
                        j,
                        elapsedMs = if (current != null) now - since else null,
                        why = Jobs.whySlow(j.work, gentle, saving),
                        canStop = current != null && current != Jobs.LIVE_CALL && j.work != Jobs.Work.PAUSE && j.work != Jobs.Work.COOLING,
                    ) {
                        TranscribeService.stop(context)
                        nav.tell("נעצר. אפשר לסכם אחר כך מהדף שלו.")
                    }
                }
            }
            if (waiting.isNotEmpty()) {
                item { SectionTitle("בתור (${waiting.size})") }
                items(waiting, key = { it.key }) { w -> WaitingRow(w) }
            }
            if (forDownload.isNotEmpty()) {
                item { SectionTitle("מחכים להורדה (${forDownload.size})") }
                item {
                    SmallNote(
                        "יתחילו לבד כשההורדה תסתיים" +
                            (status?.takeIf { !it.ready && !it.waitingForWifi && !it.waitingForNetwork }?.let { " (כרגע ${(it.fraction * 100).toInt()}%)" } ?: "") + ".",
                    )
                }
                items(forDownload, key = { it.key }) { w -> WaitingRow(w) }
            }
            item {
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SmallNote("מה שעוצרים או מוציאים מהתור לא חוזר לבד. אפשר לסכם אותו אחר כך, מהדף של השיחה או של האדם.")
                    if (waiting.size + (if (current != null) 1 else 0) > 1) {
                        TextButton(onClick = {
                            TranscribeService.cancel(context)
                            nav.tell("הכול נעצר")
                        }) { Text("לעצור הכול") }
                    }
                }
            }
        }
    }
}

@Composable
private fun CurrentCard(job: Jobs.Running, elapsedMs: Long?, why: String?, canStop: Boolean, onStop: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(Jobs.title(job), style = MaterialTheme.typography.titleMedium)
            if (job.stage.isNotBlank() && job.stage != job.work.text) Text(job.stage, style = MaterialTheme.typography.bodyMedium)
            if (job.fraction > 0f) LinearProgressIndicator(progress = { job.fraction }, Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
            elapsedMs?.let { ms ->
                val left = Jobs.remainingMs(ms, job.fraction)
                SmallNote(
                    (if (ms < 60_000) "התחיל לפני רגע" else "כבר " + Dates.length(ms / 1000.0)) +
                        (left?.let { if (it < 60_000) " · עוד פחות מדקה" else " · עוד כ-" + Dates.length(it / 1000.0) } ?: ""),
                )
            }
            why?.let { SmallNote(it) }
            if (canStop) OutlinedButton(onClick = onStop) { Text("לעצור") }
        }
    }
}

@Composable
private fun WaitingRow(w: Waiting) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(w.icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(w.title, style = MaterialTheme.typography.bodyLarge)
            if (w.detail.isNotEmpty()) SmallNote(w.detail)
        }
        IconButton(onClick = w.remove) { Icon(Icons.Default.Close, "להוציא מהתור: " + w.title) }
    }
}
