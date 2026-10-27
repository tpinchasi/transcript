package io.github.tpinchasi.perfectspouse.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.Help
import io.github.tpinchasi.perfectspouse.Models
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * "עזרה" (asked for, 19.10.2026): "איך…?" — a question in the user's words,
 * answered from the help's topics (Help.search; with the summary model in,
 * also an answer written from them, Help.answer); the tours; and every
 * topic, by section, each with "קח אותי לשם" where there's a place to go.
 */
@Composable
fun HelpScreen() {
    val context = LocalContext.current
    val nav = LocalNav.current
    val focus = LocalFocusManager.current
    var question by rememberSaveable { mutableStateOf("") }
    var asked by rememberSaveable { mutableStateOf("") }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val found = remember(asked) { Help.search(asked) }
    var answer by remember { mutableStateOf<String?>(null) }
    var thinking by remember { mutableStateOf(false) }
    val modelReady = remember { Models.summaryModelFile(context) != null }
    fun ask() {
        asked = question.trim()
        focus.clearFocus()
    }
    // Said instead of typed: the app's own speech model (Dictate.kt), then asked at once.
    val dictation = rememberDictation()
    LaunchedEffect(asked) {
        answer = null
        if (asked.isBlank() || found.isEmpty() || !modelReady) return@LaunchedEffect
        thinking = true
        answer = withContext(Dispatchers.IO) { runCatching { Help.answer(context, asked, found) }.getOrNull() }
        thinking = false
    }
    BackScreen("עזרה") { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 40.dp)) {
            item(key = "ask") {
                Column(Modifier.padding(top = 4.dp)) {
                    OutlinedTextField(
                        question, { question = it }, Modifier.fillMaxWidth(),
                        // The designer's words (UX review round 3, 27.10.2026: M1, M3, M4).
                        placeholder = { Text("למשל: איך יוצרים אירוע חדש?") },
                        singleLine = true,
                        trailingIcon = {
                            Row {
                                DictateButton(dictation) { said -> question = said; ask() }
                                IconButton(onClick = ::ask, enabled = question.isNotBlank()) { Icon(Icons.Default.Search, "לשאול") }
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { ask() }),
                    )
                    SmallNote(dictation.note.ifEmpty { "אפשר גם לשאול בקול: פשוט לוחצים על המיקרופון ומבקשים." })
                }
            }
            if (asked.isNotBlank()) {
                item(key = "answer") {
                    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (thinking) Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            SmallNote("מחפשים עבורך את המידע…")
                        }
                        answer?.let { a ->
                            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(14.dp)) {
                                    Text(a, style = MaterialTheme.typography.bodyLarge)
                                    SmallNote("תשובה אוטומטית, מתוך העזרה. מידע נוסף בתוצאות שמצאנו.")
                                }
                            }
                        }
                        if (found.isEmpty()) SmallNote("לא מצאנו נושא שמתאים. אפשר לנסות במילים אחרות, או לחפש בשאלות למטה.")
                        else SectionTitle("תוצאות מתאימות")
                    }
                }
                items(found, key = { "found:" + it.id }) { t -> TopicRow(t, expanded = true) {} }
            }
            // Every guide behind "?" (UX review round 2, 24.10.2026: B1, C1): the tours, first.
            item(key = "tours") {
                val (app, settings, person) = rememberTours()
                Column {
                    SectionTitle("סיורים באפליקציה")
                    TextButton(onClick = app) { Text("היכרות ראשונית עם האפליקציה") }
                    TextButton(onClick = settings) { Text("סיור בהגדרות") }
                    person?.let { TextButton(onClick = it) { Text("סיור בהגדרות של אנשי קשר") } }
                }
            }
            // A heading over the questions (round 3, M1).
            item(key = "more") { Text("שאלות נוספות", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 20.dp)) }
            for (section in Help.SECTIONS) {
                item(key = "section:$section") { SectionTitle(section) }
                items(Help.TOPICS.filter { it.section == section }, key = { "topic:" + it.id }) { t ->
                    TopicRow(t, expanded = open == t.id) { open = if (open == t.id) null else t.id }
                }
            }
        }
    }
}

/** A question; open, its answer and "קח אותי לשם". */
@Composable
private fun TopicRow(t: Help.Topic, expanded: Boolean, onToggle: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, tint = MaterialTheme.colorScheme.outline)
        }
        if (expanded) {
            Text(t.body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (t.go != null) TextButton(onClick = { nav.take(context, t) }, Modifier.padding(top = 2.dp)) { Text("קחו אותי לשם") }
            Spacer(Modifier.padding(bottom = 6.dp))
        }
        Hairline()
    }
}
