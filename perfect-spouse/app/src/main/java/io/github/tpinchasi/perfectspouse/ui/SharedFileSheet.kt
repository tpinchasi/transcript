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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.Chats
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Links
import io.github.tpinchasi.perfectspouse.Models
import io.github.tpinchasi.perfectspouse.Settings
import io.github.tpinchasi.perfectspouse.SharedFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A picture, a document, a link or text shared into the app (SharedFiles):
 * whose it is — a person or a group, followed or new — then it's read and
 * summarized with their messages.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SharedFileSheet(intent: Intent, onDone: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val items by produceState<List<SharedFiles.Item>?>(null, intent) {
        value = withContext(Dispatchers.IO) { runCatching { SharedFiles.items(context, intent) }.getOrDefault(emptyList()) }
    }
    var person by rememberSaveable { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val followed = remember { Settings.load(context).autoContacts.keys.sorted() }
    ModalBottomSheet(onDismissRequest = onDone, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val all = items
            val readable = all.orEmpty().filter { it.kind != null }
            when {
                all == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("פותחים…", style = MaterialTheme.typography.bodyLarge)
                }
                readable.isEmpty() -> {
                    Text("את זה אי אפשר לקרוא", style = MaterialTheme.typography.titleLarge)
                    SmallNote(Chats.UNSUPPORTED + ", קישורים וטקסט.")
                    TextButton(onClick = onDone) { Text("סגירה") }
                }
                else -> {
                    Text("לקרוא ולסכם", style = MaterialTheme.typography.titleLarge)
                    all.forEach { item -> SharedItemRow(item) }
                    val who = person.trim()
                    OutlinedTextField(
                        person, { person = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("של מי זה? אדם או קבוצה") },
                    )
                    val others = followed.filter { it != who }.take(10)
                    if (others.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        others.forEach { n -> FilterChip(selected = false, onClick = { person = n }, label = { Text(n) }) }
                    }
                    SmallNote("נקרא את זה ונסכם יחד עם ההודעות שלהם. מה שצריך לעשות ומועדים שכתובים בו — יהפכו לתזכורות, לפי ההגדרות שלהם.")
                    Button(
                        enabled = who.isNotEmpty() && !saving,
                        onClick = {
                            saving = true
                            scope.launch {
                                val kept = withContext(Dispatchers.IO) { runCatching { SharedFiles.save(context, who, readable) }.getOrDefault(0) }
                                nav.tell(
                                    when {
                                        kept == 0 -> "לא הצלחנו לשמור את זה"
                                        // The designer's words (UX review round 3, 27.10.2026: SB27).
                                        Models.summaryModelFile(context) == null -> "ממתינים לסיום תהליך ההורדה"
                                        else -> "הסיכום יופיע בדף של ${Dates.bidi(who)}…"
                                    },
                                )
                                if (kept > 0) {
                                    nav.home(Tab.PEOPLE)
                                    nav.person(Settings.load(context).personFor(who))
                                }
                                onDone()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("לקרוא ולסכם") }
                    TextButton(onClick = onDone, Modifier.align(Alignment.CenterHorizontally)) { Text("ביטול") }
                }
            }
        }
    }
}

/** One thing shared: what it is, or why it won't be read. */
@Composable
private fun SharedItemRow(item: SharedFiles.Item) {
    val link = item.text?.let(Links::find)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            when {
                item.kind == "image" -> Icons.Default.Image
                link != null -> Icons.Default.Link
                item.kind == "text" -> Icons.Default.Notes
                else -> Icons.Default.Description
            },
            null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                when {
                    link != null -> "קישור ל" + (Links.type(link)?.label ?: "מסמך") + " של Google"
                    item.kind == "text" -> item.name
                    else -> item.name
                },
                style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (item.kind == null) SmallNote("לא ייקרא: " + Chats.UNSUPPORTED)
            else if (link != null && !Settings.load(LocalContext.current).openLinks) SmallNote("פתיחת קישורים כבויה בהגדרות: ייקרא רק הטקסט.")
        }
    }
}
