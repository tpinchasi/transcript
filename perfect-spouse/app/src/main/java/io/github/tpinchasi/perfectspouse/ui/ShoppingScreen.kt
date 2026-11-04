package io.github.tpinchasi.perfectspouse.ui

import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Group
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
import androidx.compose.runtime.remember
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
 * The shopping list (Shopping), a fixed list on משימות (the designer's,
 * 17.10.2026): by the headlines it came with, to tick off in the store; who
 * asked, on the side. Added to by hand (a pasted list too), by voice, and
 * from the people marked for it; what's ticked goes after a day.
 */
@Composable
fun ShoppingScreen(onVoice: () -> Unit) {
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
    var sharing by remember { mutableStateOf(false) }

    BackScreen("רשימת קניות", actions = {
        IconButton(onClick = onVoice) { Icon(Icons.Default.Mic, "להוסיף בקול") }
        // One live list with a group (Sharing), rather than sent each time.
        IconButton(onClick = { sharing = true }) { Icon(Icons.Default.Group, "לשתף את הרשימה עם…") }
        IconButton(onClick = {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Shopping.text(items))
            runCatching { context.startActivity(Intent.createChooser(send, "לשלוח את הרשימה")) }
        }, enabled = items.any { it.bought == null }) { Icon(Icons.AutoMirrored.Filled.Send, "לשלוח את הרשימה") }
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Text(
                    "רשימה קבועה. מתמלאת מבקשות מאנשי הקשר הרלוונטיים שהגדרת",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 6.dp),
                )
            }
            if (items.isEmpty()) item {
                Text(
                    if (marked.isEmpty()) "הרשימה ריקה. בהגדרות של אדם (למשל בן או בת הזוג) אפשר להפעיל ״רשימת קניות״, ומה שיבקשו ממך לקנות יגיע לכאן."
                    else "הרשימה ריקה.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }
            for ((section, list) in Shopping.sections(items)) {
                if (section.isNotEmpty()) item(key = "s$section") { Caption(section, Modifier.padding(horizontal = 20.dp)) }
                items(list, key = { it.id }) { item ->
                    SwipeableItem(item, showFrom = section.isEmpty()) { changed() }
                }
            }
            item {
                OutlinedTextField(
                    typed,
                    { v ->
                        // Enter after a line typed adds it (the field takes several
                        // lines, for a pasted list: Enter is a new line there).
                        if (v == typed + "\n" && '\n' !in typed) add() else typed = v
                    },
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                    placeholder = { Text("להוסיף פריט") },
                    leadingIcon = { Icon(Icons.Default.Add, null) },
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { add() }),
                    trailingIcon = { if (typed.isNotBlank()) IconButton(onClick = ::add) { Icon(Icons.Default.Check, "להוסיף") } },
                )
            }
            if (bought > 0) item {
                OutlineButton("להסיר את מה שסומן ($bought)", {
                    val gone = Shopping.clearBought(context)
                    changed()
                    nav.tell(Dates.plural(gone.size, "הוסר פריט אחד", "הוסרו 2 פריטים", "הוסרו {n} פריטים")) {
                        Shopping.restore(context, gone)
                        changed()
                    }
                }, Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            }
            if (items.isNotEmpty()) item { SmallNoteRow("החלקה הצידה מוחקת פריט.") }
        }
    }
    if (sharing) ShareWithSheet(io.github.tpinchasi.perfectspouse.Sharing.SHOPPING, "רשימת קניות") { sharing = false }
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
        // Back in place first: removed while still swiped away, the row's
        // saved state stayed so, and "לבטל" brought it back to be removed
        // again at once (the user's, 4.11.2026).
        state.snapTo(SwipeToDismissBoxValue.Settled)
        val at = Shopping.remove(context, item.id)
        changed()
        nav.tell("הוסר: " + item.text.replace("*", "")) {
            Shopping.restore(context, listOf(item), at)
            changed()
        }
    }
    SwipeToDismissBox(
        state = state,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 20.dp),
                contentAlignment = revealed(state),
            ) { Icon(Icons.Default.Delete, "מחיקה", tint = MaterialTheme.colorScheme.onErrorContainer) }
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
    Column(Modifier.background(MaterialTheme.colorScheme.background).padding(horizontal = 20.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = if (done) "לבטל את הסימון" else "לסמן") { onBought(!done) }.padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TickBox(done)
            Spacer(Modifier.width(12.dp))
            Text(
                styled(item.text), Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, textDecoration = if (done) TextDecoration.LineThrough else null),
                color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            if (showFrom && item.from.isNotEmpty() && !done) Text(
                Dates.bidi(item.from), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        Hairline()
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
