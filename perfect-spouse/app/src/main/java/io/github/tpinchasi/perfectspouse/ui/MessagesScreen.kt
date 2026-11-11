package io.github.tpinchasi.perfectspouse.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.Chat
import io.github.tpinchasi.perfectspouse.ChatMessage
import io.github.tpinchasi.perfectspouse.Chats
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Health
import io.github.tpinchasi.perfectspouse.GoogleSheets
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.Links
import io.github.tpinchasi.perfectspouse.MediaNote
import io.github.tpinchasi.perfectspouse.MyVoice
import io.github.tpinchasi.perfectspouse.People
import io.github.tpinchasi.perfectspouse.Settings
import java.io.File

/**
 * A WhatsApp summary of `name`'s messages — the one ending at `to` — with
 * its reminders, and the messages themselves folded below. `to` 0: all the
 * messages saved.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessagesScreen(name: String, to: Long) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    val chat by loaded(refresh to name, null as Chat?) { Chats.load(context, name) }
    val owner = remember(refresh) { MyVoice.load(context).name }
    val summary = chat?.summaries?.let { list -> if (to == 0L) null else list.firstOrNull { it.to == to } ?: list.lastOrNull { it.to <= to } }
    var showMessages by rememberSaveable { mutableStateOf(to == 0L) }
    var sheet by remember { mutableStateOf<People.Item?>(null) }
    /** A linked sheet of turns, to sign up in (SignUpSheet). */
    var signUp by remember { mutableStateOf<ChatMessage?>(null) }

    // Voice messages: the one playing, if any.
    var playing by remember { mutableStateOf<String?>(null) }
    val player = remember { mutableStateOf<MediaPlayer?>(null) }
    DisposableEffect(Unit) { onDispose { player.value?.release() } }
    fun play(file: String) {
        player.value?.release()
        player.value = null
        if (playing == file) {
            playing = null
            return
        }
        val mp = runCatching { MediaPlayer().apply { setDataSource(File(Chats.voiceDir(context), file).path); prepare(); start() } }.getOrNull()
        mp?.setOnCompletionListener { playing = null }
        player.value = mp
        playing = mp?.let { file }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    val c = chat
                    val email = c != null && c.messages.isNotEmpty() && c.messages.all { it.email }
                    val sms = c != null && !email && (c.service && c.messages.none { it.email } || c.messages.isNotEmpty() && c.messages.all { it.sms })
                    val mixed = c != null && !sms && !email && c.messages.any { it.sms || it.email }
                    Text((if (email) "מייל · " else if (sms) "SMS · " else if (mixed) "הודעות · " else "וואטסאפ · ") + Dates.bidi(name), maxLines = 1)
                },
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה") } },
            )
        },
    ) { padding ->
        val c = chat ?: return@Scaffold
        val messages = if (summary != null) c.messages.filter { it.time in summary.from..summary.to } else c.messages
        val tasks = if (summary != null) c.tasks.filter { it.source.isEmpty() && it.from >= summary.from && it.to <= summary.to } else emptyList()
        val notes = if (summary != null) c.notes.filter { it.source.isEmpty() && it.time == summary.to } else emptyList()
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (summary != null) {
                item { SmallNote(Dates.dayAndTime(summary.from) + " · " + Dates.plural(summary.messages, "הודעה אחת", "2 הודעות", "{n} הודעות")) }
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Column(Modifier.padding(16.dp)) { SummaryText(summary.text) }
                    }
                }
                val todo = tasks.filter { !it.event && Chats.eventOf(it, c.tasks) == null }
                if (todo.isNotEmpty()) {
                    item { SectionTitle("משימות") }
                    items(todo, key = { "t${it.id}" }) { t ->
                        SwipeItem(People.Item(name, t, Chats.via(chat, t))) { ReminderRow(People.Item(name, t, Chats.via(chat, t)), owner, { on -> markDone(context, nav, name, t, on) }, { sheet = People.Item(name, t, Chats.via(chat, t)) }, showPerson = false) }
                    }
                }
                val events = tasks.filter { it.event }
                if (events.isNotEmpty()) {
                    item { SectionTitle("אירועים") }
                    items(events, key = { "e${it.id}" }) { t ->
                        val item = People.Item(name, t, Chats.via(chat, t), Chats.parts(t, c.tasks))
                        ReminderRow(item, owner, {}, { sheet = item }, showPerson = false)
                    }
                }
                if (notes.isNotEmpty()) {
                    item { SectionTitle("כדאי לזכור") }
                    items(notes, key = { "n${it.id}" }) { n -> NoteRow(name, n) }
                }
                item { SmallNote("הסיכום נכתב אוטומטית. פרטים חשובים כדאי לבדוק בהודעות עצמן.") }
                item {
                    TextButton(onClick = { showMessages = !showMessages }) {
                        Text(if (showMessages) "להסתיר את ההודעות" else "להציג את ההודעות (${messages.size})")
                    }
                }
            } else {
                item { SectionTitle("ההודעות השמורות") }
                item {
                    SmallNote(
                        when {
                            c.service && name !in Settings.load(context).autoContacts -> "נשמרות רק הודעות עם תור, מועד או תשלום — לא קודי אימות ולא פרסומות."
                            c.service -> "נשמרות כל הודעות ה-SMS שלהם."
                            io.github.tpinchasi.perfectspouse.WhatsAppLink.active(context) && !c.service ->
                                "וואטסאפ מחובר: נשמרות כל ההודעות, גם מה שענית."
                            c.messages.any { it.history } -> "כולל הודעות שהובאו מלפני כן, מה-SMS בטלפון או מייצוא של וואטסאפ. " +
                                "מעבר להן נשמרות רק הודעות שמופיעה עליהן התראה."
                            // The designer's words (UX review round 3, 27.10.2026: H3).
                            else -> "כאן יופיעו רק ההודעות שאספנו מתוך ההתראות שקיבלת, אין לנו גישה מלאה לוואטסאפ"
                        },
                    )
                }
            }
            if (showMessages) {
                items(messages.asReversed(), key = { m -> "m" + m.time + m.sender + m.text.hashCode() }) { m ->
                    MessageView(m, refresh, playing = playing != null && playing == m.voice?.file, onPlay = ::play, onSignUp = { signUp = m })
                    HorizontalDivider(Modifier.padding(top = 8.dp))
                }
            }
        }
    }
    sheet?.let { ReminderSheet(it) { sheet = null } }
    signUp?.let { SignUpSheet(name, it) { signUp = null } }
}

@Composable
private fun MessageView(m: ChatMessage, refresh: Int, playing: Boolean, onPlay: (String) -> Unit, onSignUp: () -> Unit) {
    val nav = LocalNav.current
    val context = LocalContext.current
    val canRead = remember(refresh) { Health.ok(context, Health.Item.FILES) }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(m.sender ?: "אני", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.width(8.dp))
            Text(Dates.dayAndTime(m.time), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // As WhatsApp shows it: someone else's words, passed on (read so: Chats.forwardedMark).
            if (m.forwarded) {
                Spacer(Modifier.width(8.dp))
                Text("הועברה", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
            }
        }
        val needFiles: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SmallNote("כדי לשמוע ולקרוא קבצים צריך לאפשר גישה לקבצים.")
                TextButton(onClick = { nav.fix(SetupStep.FILES) }) { Text("לאפשר") }
            }
        }
        m.media?.let { d ->
            // A link's message: its words, then what's in the document.
            if (d.isLink) Text(m.text, style = MaterialTheme.typography.bodyLarge)
            MediaView(d)
            // A linked sheet one can write in: signing up (a turn, something to bring).
            if (d.isLink && d.text != null && GoogleSheets.id(d.source.orEmpty()) != null) {
                d.mine?.let { SmallNote("כבר רשומים: $it") }
                TextButton(onClick = onSignUp) { Text(if ((d.free ?: 0) > 0) "להירשם (${d.free} מקומות פנויים)" else "להירשם") }
            }
            when {
                d.text != null -> {}
                d.error != null -> Pending(d.error, error = true)
                d.isLink && d.file == null -> SmallNote("ייפתח עם הסיכום הבא.")
                d.file == null && !canRead -> needFiles()
                d.file == null -> SmallNote("מחכים שוואטסאפ יוריד את הקובץ.")
                else -> SmallNote("ייקרא עם הסיכום הבא.")
            }
            return@Column
        }
        val v = m.voice
        if (v == null) {
            Text(m.text, style = MaterialTheme.typography.bodyLarge)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Mic, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(4.dp))
            Text("הודעה קולית" + (v.seconds?.let { " · " + io.github.tpinchasi.perfectspouse.formatTime(it.toDouble()) } ?: ""),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            v.file?.let { f ->
                IconButton(onClick = { onPlay(f) }) {
                    Icon(if (playing) Icons.Default.Stop else Icons.Default.PlayArrow, if (playing) "לעצור" else "לנגן")
                }
            }
        }
        when {
            v.transcript != null -> Text(v.transcript, style = MaterialTheme.typography.bodyLarge)
            v.error != null -> Pending(v.error, error = true)
            v.file == null && !canRead -> needFiles()
            v.file == null -> SmallNote("מחכים שוואטסאפ יוריד את הקובץ.")
            else -> SmallNote("נקשיב לה עם הסיכום הבא.")
        }
    }
}

/** A picture (small), a short video (its middle frame) or a document, and
 *  what was read in it (and heard, in a video). */
@Composable
private fun MediaView(d: MediaNote) {
    val context = LocalContext.current
    val file = d.file?.let { File(Chats.mediaDir(context), it) }
    if (d.isImage) {
        val preview = remember(file) { file?.let(::previewOf) }
        preview?.let {
            Image(
                it.asImageBitmap(), "תמונה",
                Modifier.padding(vertical = 4.dp).size(width = 200.dp, height = 200.dp * it.height / it.width.coerceAtLeast(1)).clip(RoundedCornerShape(8.dp)),
            )
        } ?: Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Image, null, Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("תמונה", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        d.name?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }  // the caption
    } else if (d.isVideo) {
        val frame = remember(file) { file?.let(::videoPreviewOf) }
        frame?.let {
            Image(
                it.asImageBitmap(), "סרטון",
                Modifier.padding(vertical = 4.dp).size(width = 200.dp, height = 200.dp * it.height / it.width.coerceAtLeast(1)).clip(RoundedCornerShape(8.dp)),
            )
        } ?: Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Videocam, null, Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("סרטון", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        d.name?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }  // the caption
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (d.isLink) Icons.Default.Link else Icons.Default.Description, null, Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            val what = if (d.isLink) Links.type(d.source.orEmpty())?.label ?: "מסמך" else "מסמך"
            Text(
                what + (d.name?.let { ": $it" } ?: if (d.isLink) " של Google" else ""),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    d.speech?.takeIf { it.isNotBlank() }?.let {
        Text("מה נשמע בו:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
        Text(it, style = MaterialTheme.typography.bodyMedium)
    }
    d.text?.let {
        Text(
            when {
                d.isImage -> "מה כתוב בה:"
                d.isVideo -> "מה רואים בו:"
                else -> "מה כתוב בו:"
            },
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp),
        )
        // A document may be long (a whole sheet): its beginning, and the rest on asking.
        var whole by rememberSaveable(it) { mutableStateOf(false) }
        val lines = it.lines()
        val long = lines.size > SHOWN_LINES || it.length > SHOWN_CHARS
        Text(
            if (whole || !long) it else lines.take(SHOWN_LINES).joinToString("\n").take(SHOWN_CHARS) + "…",
            style = MaterialTheme.typography.bodyMedium,
        )
        if (long) TextButton(onClick = { whole = !whole }) { Text(if (whole) "להציג פחות" else "להציג הכול") }
    }
}

/** Of a document's text, this much is shown before "להציג הכול". */
private const val SHOWN_LINES = 12
private const val SHOWN_CHARS = 800

/** A video's middle frame, scaled down to about 400px, for the preview. */
private fun videoPreviewOf(f: File): Bitmap? = runCatching {
    android.media.MediaMetadataRetriever().use { r ->
        r.setDataSource(f.path)
        val middleUs = (r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) * 500
        r.getScaledFrameAtTime(middleUs, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 400, 400)
    }
}.getOrNull()

/** A picture scaled down to about 400px, for the preview. */
private fun previewOf(f: File): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.path, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 400) sample *= 2
    BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
}.getOrNull()
