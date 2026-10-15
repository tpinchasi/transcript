package io.github.tpinchasi.perfectspouse.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.Shopping
import io.github.tpinchasi.perfectspouse.ShoppingItem

/**
 * "קניות": the shopping list (Shopping), by the headlines it came with, to
 * tick off in the store. Added to by hand (a pasted list too), by voice
 * (the button), and from the people marked for it.
 */
@Composable
fun ShoppingScreen(padding: PaddingValues) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    val items by loaded(refresh, emptyList<ShoppingItem>()) { Shopping.load(context) }
    val marked by loaded(refresh, emptyList<String>()) { Shopping.marked(context) }
    var typed by rememberSaveable { mutableStateOf("") }
    fun changed() { Jobs.changes.value++ }
    fun add() {
        val entries = Shopping.typed(typed)
        if (entries.isEmpty()) return
        Shopping.add(context, entries, "")
        typed = ""
        changed()
    }
    val bought = items.count { it.bought != null }

    LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 96.dp)) {  // room for the voice button
        item {
            OutlinedTextField(
                typed,
                { v ->
                    // Enter after a line typed adds it (the field takes several
                    // lines, for a pasted list: Enter is a new line there).
                    if (v == typed + "\n" && '\n' !in typed) add() else typed = v
                },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                placeholder = { Text("להוסיף לרשימה") },
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { add() }),
                trailingIcon = { if (typed.isNotBlank()) IconButton(onClick = ::add) { Icon(Icons.Default.Add, "להוסיף") } },
            )
        }
        if (items.isEmpty()) {
            item {
                EmptyState(
                    Icons.Default.ShoppingCart, "הרשימה ריקה",
                    (
                        if (marked.isEmpty()) "בדף של אדם (למשל בן או בת הזוג) אפשר להפעיל ״רשימת קניות״: מה שיבקשו ממך לקנות יגיע לכאן — רשימה שלמה בהודעה, או ״תקנה חלב בדרך״."
                        else "מה ש" + marked.joinToString(" ו") { Dates.bidi(it) } + " יבקשו ממך לקנות יגיע לכאן — רשימה שלמה בהודעה, או ״תקנה חלב בדרך״."
                        ) + " אפשר גם להוסיף כאן, בכתב או בקול.",
                    if (marked.isEmpty()) "לבחור מישהו" to { nav.home(Tab.PEOPLE) } else null,
                )
            }
            return@LazyColumn
        }
        item {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Shopping.text(items))
                    runCatching { context.startActivity(Intent.createChooser(send, "לשלוח את הרשימה")) }
                }, enabled = items.any { it.bought == null }) {
                    Icon(Icons.AutoMirrored.Filled.Send, null, Modifier.padding(end = 6.dp))
                    Text("לשלוח")
                }
                if (bought > 0) TextButton(onClick = {
                    val gone = Shopping.clearBought(context)
                    changed()
                    nav.tell(Dates.plural(gone.size, "הוסר פריט אחד", "הוסרו 2 פריטים", "הוסרו {n} פריטים")) {
                        Shopping.restore(context, gone)
                        changed()
                    }
                }) { Text("להסיר את מה שנקנה ($bought)") }
            }
        }
        for ((section, list) in Shopping.sections(items)) {
            if (section.isNotEmpty()) item(key = "s$section") { SectionTitle(section, Modifier.padding(horizontal = 16.dp)) }
            items(list, key = { it.id }) { item ->
                SwipeableItem(item, showFrom = section.isEmpty()) { changed() }
            }
        }
        item {
            SmallNoteRow("מה שסומן נעלם מהרשימה אחרי יום. החלקה הצידה מוחקת.")
        }
    }
}

@Composable
private fun SmallNoteRow(text: String) {
    Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) { SmallNote(text) }
}

/** Swiped either way: removed, with "לבטל". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeableItem(item: ShoppingItem, showFrom: Boolean, changed: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val state = rememberSwipeToDismissBoxState()
    LaunchedEffect(state.currentValue) {
        if (state.currentValue == SwipeToDismissBoxValue.Settled) return@LaunchedEffect
        Shopping.remove(context, item.id)
        changed()
        nav.tell("הוסר: " + item.text.replace("*", "")) {
            Shopping.restore(context, listOf(item))
            changed()
        }
        state.reset()
    }
    SwipeToDismissBox(
        state = state,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 20.dp),
                contentAlignment = if (state.dismissDirection == SwipeToDismissBoxValue.StartToEnd) Alignment.CenterStart else Alignment.CenterEnd,
            ) { Icon(Icons.Default.Delete, "למחוק", tint = MaterialTheme.colorScheme.onErrorContainer) }
        },
    ) {
        ItemRow(item, showFrom) { on ->
            Shopping.setBought(context, item.id, on)
            changed()
        }
    }
}

@Composable
private fun ItemRow(item: ShoppingItem, showFrom: Boolean, onBought: (Boolean) -> Unit) {
    val done = item.bought != null
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).clickable { onBought(!done) }.padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = done, onCheckedChange = onBought)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                styled(item.text),
                style = MaterialTheme.typography.bodyLarge.copy(textDecoration = if (done) TextDecoration.LineThrough else null),
                color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            if (showFrom && item.from.isNotEmpty() && !done) SmallNote(Dates.bidi(item.from) + " · " + Dates.ago(item.time))
        }
    }
}

/** WhatsApp's *bold* inside an item ("יוגורט *עשיר* חלבון 8"), shown bold. */
private fun styled(text: String): AnnotatedString = buildAnnotatedString {
    val parts = text.split('*')
    // Only paired stars: an odd one out is shown as it is.
    val paired = parts.size % 2 == 1
    parts.forEachIndexed { i, p ->
        when {
            !paired && i > 0 -> append("*$p")
            i % 2 == 1 -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(p) }
            else -> append(p)
        }
    }
}
