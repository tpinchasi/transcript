package io.github.tpinchasi.perfectspouse

import android.content.Context
import java.io.File

/**
 * The app is about people, not files: a person's calls and WhatsApp
 * summaries in one timeline, and everyone's reminders in one list. Built
 * from the stores on demand (call from a background thread).
 *
 * A call is in the timeline once it has a transcript (Store), whether or not
 * its recording is still in the Phone app; or while it's waiting to be
 * transcribed, or failed.
 */
object People {
    /** A reminder or event, whose list it's in, and where it came from
     *  ("בשיחה", "ב-SMS", "בוואטסאפ"; Chats.via); an event's `parts`: what's
     *  for it (Chats.eventFor), shown in its row. */
    data class Item(val person: String, val task: ChatTask, val via: String = "", val parts: List<ChatTask> = emptyList())


    /** Something that happened with a person, newest first in a feed. */
    sealed class Entry {
        abstract val person: String
        abstract val time: Long
        /** Unique in a list (for Compose keys). */
        val key: String get() = when (this) {
            is Call -> "c${recording.fileName}"
            is Messages -> "w$person\u0001${summary.from}\u0001${summary.to}"
        }

        /** Reminders and events of the user's it brought (still open). */
        abstract val forMe: Int

        /** Its summary says nothing ("אין") and brought the user no reminder:
         *  not notified (TranscribeService.notifySummary), nor in "מה חדש". */
        val saysNothing: Boolean get() = when (this) {
            is Call -> newTasks == 0 && transcript?.summary?.let { Summaries.saysNothing(it.text) } == true
            is Messages -> newTasks == 0 && Summaries.saysNothing(summary.text)
        }

        /**
         * A call: transcribed (`transcript`), or not yet (`error` if that
         * failed). `recording.id` < 0: the recording itself is gone.
         */
        data class Call(
            override val person: String,
            val recording: Recording,
            val transcript: Transcript?,
            val error: String?,
            val summaryFailed: Boolean,
            val newTasks: Int,
            override val forMe: Int = newTasks,
        ) : Entry() {
            override val time: Long get() = recording.time.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        }

        /** A summary of messages: WhatsApp, or (`sms`) SMS only. */
        data class Messages(
            override val person: String,
            val summary: ChatSummary,
            val newTasks: Int,
            val sms: Boolean = false,
            /** All emails (Mail.kt). */
            val email: Boolean = false,
            override val forMe: Int = newTasks,
        ) : Entry() {
            override val time: Long get() = summary.to
        }
    }

    /** Everyone's reminders and events. */
    fun items(context: Context): List<Item> =
        // What's for an event is in the event's row.
        Chats.all(context).flatMap { c ->
            c.tasks.filter { Chats.eventOf(it, c.tasks) == null }.map { Item(c.name, it, Chats.via(c, it), Chats.parts(it, c.tasks)) }
        }

    /** Services (a clinic, a bank) that sent appointments or deadlines by SMS. */
    fun services(context: Context): List<Chat> = Chats.all(context).filter { it.service }

    /** Every call the app knows of: the recordings on the phone, and the
     *  transcripts of ones that are gone. */
    fun allCalls(context: Context): List<Recording> {
        val recordings = runCatching { Recordings.list(context) }.getOrDefault(emptyList())
        val have = recordings.map { it.fileName }.toHashSet()
        val gone = Store.names(context).filter { it !in have }.mapNotNull { name ->
            Store.load(context, name)?.let { recordingFromName(name, (it.duration * 1000).toLong(), Store.savedAt(context, name), PhoneCalls.matched(context, name)) }
        }
        return recordings + gone
    }

    /** `person`'s calls (everyone's if null), newest first, from `since` (epoch ms). */
    fun calls(context: Context, settings: Settings, person: String?, since: Long = 0, recordings: List<Recording>? = null): List<Entry.Call> {
        val owner = MyVoice.load(context).name
        val tasks = HashMap<String, List<ChatTask>>()
        return (recordings ?: allCalls(context)).mapNotNull { r ->
            val who = r.contact?.let(settings::contactFor) ?: return@mapNotNull null
            if (person != null && who != person) return@mapNotNull null
            if (r.addedSec * 1000 < since) return@mapNotNull null
            val t = Store.load(context, r)
            val error = if (t == null) Store.loadError(context, r) else null
            // Calls from before they were followed, never transcribed: not theirs to show.
            if (t == null && error == null && r.addedSec < (settings.autoContacts[who] ?: 0)) return@mapNotNull null
            val list = tasks.getOrPut(who) { Chats.load(context, who)?.tasks.orEmpty() }
            val mine = list.filter { !it.done && it.source == Chats.callSource(r) && Reminders.isMine(it, owner) }
            Entry.Call(who, r, t, error, t != null && t.summary == null && Store.summaryFailed(context, r.fileName), mine.count { !it.event }, mine.size)
        }.sortedByDescending { it.time }
    }

    /** `person`'s WhatsApp summaries (everyone's if null), from `since`. */
    fun messages(context: Context, person: String?, since: Long = 0): List<Entry.Messages> {
        val owner = MyVoice.load(context).name
        val chats = if (person != null) listOfNotNull(Chats.load(context, person)) else Chats.all(context)
        return chats.flatMap { c ->
            // Of the same messages once (Entry.key: a list's rows must differ).
            c.summaries.filter { it.to >= since }.distinctBy { it.from to it.to }.map { s ->
                val mine = c.tasks.filter {
                    !it.done && it.source.isEmpty() && it.from >= s.from && it.to <= s.to && Reminders.isMine(it, owner)
                }
                val those = c.messages.filter { it.time in s.from..s.to }
                val email = those.isNotEmpty() && those.all { it.email }
                Entry.Messages(
                    c.name, s, mine.count { !it.event },
                    sms = !email && (c.service || those.isNotEmpty() && those.all { it.sms }),
                    email = email,
                    forMe = mine.size,
                )
            }
        }
    }

    /** "מה חדש": the summaries worth showing — not ones that say nothing, nor,
     *  from people shown "רק מה שנוגע אליי", ones that brought the user nothing. */
    fun news(context: Context, since: Long): List<Entry> {
        val shows = HashMap<String, ContactProfile.Show>()
        return feed(context, null, since).filter { e ->
            !e.saysNothing && shown(e, shows.getOrPut(e.person) { Profiles.load(context, e.person).show })
        }
    }

    /** Whether a summary is shown in "מה חדש" (and notified), for someone shown `show`. */
    fun shown(e: Entry, show: ContactProfile.Show): Boolean = when (show) {
        ContactProfile.Show.MINE -> e.forMe > 0
        // Only what was asked about (Watch).
        ContactProfile.Show.ALERT -> Watch.found(
            when (e) {
                is Entry.Messages -> e.summary.text
                is Entry.Call -> e.transcript?.summary?.text.orEmpty()
            },
        ).isNotEmpty()
        else -> true
    }

    /** Calls and WhatsApp summaries together, newest first. */
    fun feed(context: Context, person: String?, since: Long = 0): List<Entry> {
        val s = Settings.load(context)
        return (calls(context, s, person, since) + messages(context, person, since)).sortedByDescending { it.time }.distinctBy { it.key }
    }

    /** When something last happened with each person: a message, a call, a reminder. */
    fun lastActivity(context: Context, settings: Settings): Map<String, Long> {
        val out = HashMap<String, Long>()
        fun saw(name: String, t: Long) { if (t > (out[name] ?: 0)) out[name] = t }
        for (c in Chats.all(context)) {
            c.messages.lastOrNull()?.let { saw(c.name, it.time) }
            c.tasks.maxOfOrNull { it.from }?.let { saw(c.name, it) }
        }
        for (r in allCalls(context)) {
            val who = r.contact?.let(settings::contactFor) ?: continue
            saw(who, r.time.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())
        }
        return out
    }

    /** People with something saved who aren't followed any more. */
    fun unfollowed(context: Context, settings: Settings): List<String> =
        Chats.all(context).filter { !it.service && it.name != Reminders.SELF && !Sharing.isChat(it.name) && it.name !in settings.autoContacts && (it.tasks.isNotEmpty() || it.summaries.isNotEmpty()) }.map { it.name }

    /** Recent callers not followed yet, most calls first (suggestions). */
    fun frequentCallers(context: Context, settings: Settings, days: Int = 14): List<Pair<String, Int>> {
        val since = System.currentTimeMillis() / 1000 - days * 24 * 3600L
        return runCatching { Recordings.list(context) }.getOrDefault(emptyList())
            .filter { it.addedSec >= since }
            .mapNotNull { it.contact }
            .filter { settings.contactFor(it) == null }
            .groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key to it.value }
    }

    /** Stops following `person` (what's saved stays). */
    fun unfollow(context: Context, person: String) {
        Settings.update(context) { it.withContact(person, false).copy(quietChats = it.quietChats - person) }
        ChatSummaryJob.cancel(context, person)
    }

    /** A person's page keeps this much: their messages, summaries and call
     *  transcripts go after it; open reminders, events and details stay. */
    const val HISTORY_DAYS = 7L
    private const val HISTORY_MS = HISTORY_DAYS * 24 * 3600_000L
    private const val PRUNE_EVERY_MS = 6 * 3600_000L

    /** Since when a person's page shows what happened (a week back). */
    fun historyFrom(): Long = System.currentTimeMillis() - HISTORY_MS

    /** Keeps a week of each person's history (Chats.pruned, and calls'
     *  transcripts once summarized); at most every 6 hours, and not for a chat
     *  being summarized right now. */
    fun pruneHistory(context: Context, force: Boolean = false) {
        val p = context.getSharedPreferences("history", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - p.getLong("pruned", 0) < PRUNE_EVERY_MS) return
        p.edit().putLong("pruned", now).apply()
        val cutoff = now - HISTORY_MS
        val busy = Jobs.chats.value.mapNotNull { it.chat }.toSet() + listOfNotNull(Jobs.running.value?.chat)
        Chats.all(context).filter { it.name !in busy }.forEach { Chats.pruneBefore(context, it.name, cutoff) }
        for (name in Store.names(context)) {
            // Its time from its file name, or (a name that doesn't say) when it was saved.
            val r = recordingFromName(name, 0, Store.savedAt(context, name))
            val at = r.time.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            val done = Store.load(context, name)?.summary != null || Store.summaryFailed(context, name)
            if (at < cutoff && done) Store.forget(context, name)
        }
    }

    /** Everything the app holds about `person`: messages, summaries,
     *  reminders, call transcripts, and what the user wrote about them. The
     *  recordings themselves are the Phone app's and stay. */
    fun delete(context: Context, person: String) {
        val s = Settings.load(context)
        Store.names(context)
            .filter { name -> recordingFromName(name, 0, 0).contact?.let { s.contactFor(it) ?: it } == person }
            .forEach { Store.delete(context, it) }
        Chats.delete(context, person)
        Profiles.delete(context, person)
        TopicAlerts.forget(context, person)
        unfollow(context, person)
    }

    /** A service ("להפסיק לקרוא ולמחוק"): its SMS and emails aren't read any
     *  more (Settings.ignoredSenders, undone in Settings), and what was kept
     *  from it is deleted, with what's queued for it. One button, asked for
     *  (16.10.2026), in place of two. */
    fun stopReading(context: Context, sender: String) {
        Settings.update(context) { it.copy(ignoredSenders = it.ignoredSenders + sender) }
        synchronized(Jobs) { Jobs.chats.value = Jobs.chats.value.filter { it.chat != sender } }
        delete(context, sender)
    }

    /** Everything, for everyone ("למחוק את כל המידע"); the models stay. */
    fun deleteAll(context: Context) {
        WhatsAppLink.forget(context)
        SharingJob.cancel(context)
        Chats.all(context).forEach { Chats.delete(context, it.name); ChatSummaryJob.cancel(context, it.name) }
        File(context.filesDir, "transcripts").deleteRecursively()
        File(context.filesDir, "voice.json").delete()
        dropKeptMessages(context)
        listOf("settings", "profiles", "whatsapp_seen", "whatsapp_groups", "sms_seen", "email_seen", "health", "backlog", "onboarding", "calendar", "google", "cutCalls", "hints", "sharing", "topic_alerts").forEach {
            context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().apply()
        }
    }

    /** Messages of chats not followed used to be kept a month, to bring in
     *  when the chat was added: no more (WhatsApp's past is asked of WhatsApp,
     *  SMS of the phone's SMS: CatchUp). What earlier versions kept goes. */
    fun dropKeptMessages(context: Context) {
        val dir = File(context.filesDir, "recent")
        if (dir.exists()) dir.deleteRecursively()
        context.getSharedPreferences("recent", Context.MODE_PRIVATE).edit().clear().apply()
    }

    /** What the app takes on the phone: (everything, the user's own data), in bytes. */
    fun storage(context: Context): Pair<Long, Long> {
        fun size(f: File): Long = if (f.isDirectory) f.listFiles()?.sumOf(::size) ?: 0 else f.length()
        val all = size(context.filesDir) + size(Models.dir(context)) + File(context.applicationInfo.sourceDir).length() + size(context.cacheDir)
        val data = size(File(context.filesDir, "transcripts")) + size(File(context.filesDir, "chats")) +
            File(context.filesDir, "voice.json").length()
        return all to data
    }
}
