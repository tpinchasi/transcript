package io.github.tpinchasi.perfectspouse.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.Models
import io.github.tpinchasi.perfectspouse.MyVoice
import io.github.tpinchasi.perfectspouse.People
import io.github.tpinchasi.perfectspouse.Search
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * Finding a task or an event (Search): typed, what has those words shows
 * at once; asked as a question, typed or said (the microphone: the app's
 * own speech model, Dictate.kt), the summary model reads whom, when and
 * what it's about, and what fits shows, with what was understood. Open
 * and done ones, ahead and past.
 */
@Composable
fun SearchScreen() {
    val context = LocalContext.current
    val nav = LocalNav.current
    val focus = LocalFocusManager.current
    val refresh = rememberRefresh()
    val items by loaded(refresh, emptyList<People.Item>()) { People.items(context) }
    val owner = remember(refresh) { MyVoice.load(context).name }
    var text by rememberSaveable { mutableStateOf("") }
    // What was asked (search pressed, or said), and what the model made of it.
    var asked by rememberSaveable { mutableStateOf("") }
    var said by rememberSaveable { mutableStateOf(false) }
    var query by remember { mutableStateOf<Search.Query?>(null) }
    var thinking by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<People.Item?>(null) }
    val modelReady = remember { Models.summaryModelFile(context) != null }
    val dictation = rememberDictation()
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { field.requestFocus() } }

    val typed = remember(text, items) { Search.byWords(items, text) }
    fun ask(fromSpeech: Boolean = false) {
        asked = text.trim()
        said = fromSpeech
        focus.clearFocus()
    }
    // A question goes to the model; a word or two the typing found needn't wait for it.
    LaunchedEffect(asked) {
        query = null
        if (asked.isBlank() || !modelReady) return@LaunchedEffect
        if (!said && Search.words(asked).size < 3 && Search.byWords(items, asked).isNotEmpty()) return@LaunchedEffect
        thinking = true
        query = withContext(Dispatchers.IO) { runCatching { Search.understand(context, asked, items) }.getOrNull() }
        thinking = false
    }
    val understood = query?.takeIf { text.trim() == asked && !it.isEmpty }
    val found = understood?.let { q -> Search.find(items, q).ifEmpty { Search.byWords(items, asked) } } ?: typed

    BackScreen("חיפוש") { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 40.dp)) {
            item(key = "ask") {
                Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp)) {
                    OutlinedTextField(
                        text, { text = it }, Modifier.fillMaxWidth().focusRequester(field),
                        label = { Text("מה לחפש?") },
                        placeholder = { Text("למשל: רופא שיניים") },
                        singleLine = true,
                        trailingIcon = {
                            Row {
                                DictateButton(dictation) { s -> text = s; ask(fromSpeech = true) }
                                IconButton(onClick = { ask() }, enabled = text.isNotBlank()) { Icon(Icons.Default.Search, "לחפש") }
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { ask() }),
                    )
                    // What can be asked, until there's something found; nothing while it listens (UX review round 2, 24.10.2026).
                    (if (dictation.stage == Dictation.Stage.LISTENING) "" else dictation.note)
                        .ifEmpty { if (text.isBlank() && dictation.stage == Dictation.Stage.IDLE) "אפשר גם להקליט את הנושא, או איש הקשר, ואנחנו נאתר משימות ואירועים קשורים" else "" }
                        .takeIf { it.isNotEmpty() }?.let { SmallNote(it) }
                }
            }
            item(key = "status") {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (thinking && text.trim() == asked) Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        SmallNote("מבינים מה לחפש…")
                    }
                    understood?.let { SmallNote("חיפשנו: " + describe(it)) }
                    if (text.isNotBlank() && found.isEmpty() && !thinking) SmallNote(
                        if (understood == null && modelReady && asked != text.trim()) "לא מצאנו משימה או אירוע עם המילים האלה. אפשר ללחוץ על החיפוש, ונבין את השאלה."
                        else "לא מצאנו משימה או אירוע שמתאימים. אפשר לנסות במילים אחרות.",
                    )
                }
            }
            items(found, key = { it.person + "\u0001" + it.task.id }) { item ->
                SwipeItem(item) { ReminderRow(item, owner, onDone = { on -> markDone(context, nav, item.person, item.task, on) }, onOpen = { sheet = item }) }
            }
        }
    }
    sheet?.let { s -> ReminderSheet(s, onDismiss = { sheet = null }) }
}

/** What was understood, in short: "״רופא שיניים״, ״תור״ · נועה · 25.10–31.10 · אירועים". */
private fun describe(q: Search.Query): String {
    fun day(d: LocalDate) = "${d.dayOfMonth}.${d.monthValue}"
    return listOfNotNull(
        q.words.takeIf { it.isNotEmpty() }?.take(4)?.joinToString(", ") { "״$it״" },
        q.people.takeIf { it.isNotEmpty() }?.joinToString(", "),
        q.from?.let { f -> val t = q.to ?: f; if (t == f) day(f) else day(f) + "–" + day(t) },
        q.event?.let { if (it) "אירועים" else "משימות" },
    ).joinToString(" · ").ifEmpty { "הכול" }
}
