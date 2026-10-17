package io.github.tpinchasi.perfectspouse.ui

import android.content.Intent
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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.CallName
import io.github.tpinchasi.perfectspouse.ChatImport
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.PhoneCalls
import io.github.tpinchasi.perfectspouse.Settings
import io.github.tpinchasi.perfectspouse.SharedCalls
import io.github.tpinchasi.perfectspouse.TranscribeService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** A share, read: the recording, and the call it seems to be. */
private class Shared(val received: SharedCalls.Received, val call: PhoneCalls.Call?, val time: LocalDateTime, val who: String?)

/**
 * A call recording shared into the app — from Google's Phone app, mostly,
 * which keeps its recordings to itself (SharedCalls). Who it's with and
 * when: from the call as long as it that ended lately (PhoneCalls), else
 * from the file's name; who can be changed. Then it's summarized as any
 * other call.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SharedCallSheet(intent: Intent, onDone: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var reading by remember { mutableStateOf(true) }
    var person by rememberSaveable { mutableStateOf<String?>(null) }
    val shared by produceState<Shared?>(null, intent) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val uri = ChatImport.streams(intent).firstOrNull() ?: return@runCatching null
                val r = SharedCalls.receive(context, uri, ChatImport.displayName(context, uri)) ?: return@runCatching null
                val settings = Settings.load(context)
                val call = PhoneCalls.likely(PhoneCalls.calls(context), r.durationMs).firstOrNull()
                val named = CallName.parse(r.name)
                val time = call?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it.start), ZoneId.systemDefault()) }
                    ?: named?.time ?: LocalDateTime.now().minusSeconds(r.durationMs / 1000)
                val who = call?.who ?: (named?.who ?: named?.number)?.let { settings.contactFor(it) ?: it }
                Shared(r, call, time, who)
            }.getOrNull()
        }
        if (person == null) person = value?.who
        reading = false
    }
    val followed = remember { Settings.load(context).autoContacts.keys.sorted() }
    fun close() {
        shared?.received?.let(SharedCalls::discard)
        onDone()
    }
    ModalBottomSheet(onDismissRequest = ::close) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val s = shared
            when {
                reading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("קוראים את ההקלטה…", style = MaterialTheme.typography.bodyLarge)
                }
                s == null -> {
                    Text("לא הצלחנו לקרוא את ההקלטה", style = MaterialTheme.typography.titleLarge)
                    SmallNote("אפשר לשלוח לכאן הקלטה של שיחה, כקובץ שמע.")
                    TextButton(onClick = ::close) { Text("סגירה") }
                }
                else -> {
                    val who = person.orEmpty()
                    val ms = s.time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    Text("לסכם את השיחה", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "שיחה של " + Dates.length(s.received.durationMs / 1000.0) + (if (s.call != null || s.who != null) ", " + Dates.dayAndTime(ms) else ""),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    OutlinedTextField(who, { person = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("עם מי השיחה") })
                    val others = followed.filter { it != who }.take(8)
                    if (others.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        others.forEach { n -> FilterChip(selected = false, onClick = { person = n }, label = { Text(n) }) }
                    }
                    Button(
                        enabled = who.isNotBlank(),
                        onClick = {
                            val name = who.trim()
                            scope.launch {
                                val r = withContext(Dispatchers.IO) { SharedCalls.keep(context, s.received, name, s.time) }
                                TranscribeService.enqueue(context, listOf(r.id))
                                nav.tell("מסכמים את השיחה. נודיע כשהסיכום מוכן.")
                                nav.home(Tab.PEOPLE)
                                nav.person(Settings.load(context).personFor(name))
                                onDone()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("לסכם") }
                    TextButton(onClick = ::close, Modifier.align(Alignment.CenterHorizontally)) { Text("ביטול") }
                }
            }
        }
    }
}
