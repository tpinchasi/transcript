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
     *  ("בשיחה", "ב-SMS", "בוואטסאפ"; Chats.via). */
    data class Item(val person: String, val task: ChatTask, val via: String = "")

    /** Something that happened with a person, newest first in a feed. */
    sealed class Entry {
        abstract val person: String
        abstract val time: Long
        /** Unique in a list (for Compose keys). */
        val key: String get() = when (this) {
            is Call -> "c${recording.fileName}"
            is Messages -> "w$person\u0001${summary.from}\u0001${summary.to}"
        }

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
        ) : Entry() {
            override val time: Long get() = recording.time.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        }

        /** A summary of messages: WhatsApp, or (`sms`) SMS only. */
        data class Messages(override val person: String, val summary: ChatSummary, val newTasks: Int, val sms: Boolean = false) : Entry() {
            override val time: Long get() = summary.to
        }
    }

    /** Everyone's reminders and events. */
    fun items(context: Context): List<Item> =
        Chats.all(context).flatMap { c -> c.tasks.map { Item(c.name, it, Chats.via(c, it)) } }

    /** Services (a clinic, a bank) that sent appointments or deadlines by SMS. */
    fun services(context: Context): List<Chat> = Chats.all(context).filter { it.service }

    /** Every call the app knows of: the recordings on the phone, and the
     *  transcripts of ones that are gone. */
    fun allCalls(context: Context): List<Recording> {
        val recordings = runCatching { Recordings.list(context) }.getOrDefault(emptyList())
        val have = recordings.map { it.fileName }.toHashSet()
        val gone = Store.names(context).filter { it !in have }.mapNotNull { name ->
            Store.load(context, name)?.let { recordingFromName(name, (it.duration * 1000).toLong(), Store.savedAt(context, name)) }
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
            val newTasks = list.count { !it.done && !it.event && it.source == Chats.callSource(r) && Reminders.isMine(it, owner) }
            Entry.Call(who, r, t, error, t != null && t.summary == null && Store.summaryFailed(context, r.fileName), newTasks)
        }.sortedByDescending { it.time }
    }

    /** `person`'s WhatsApp summaries (everyone's if null), from `since`. */
    fun messages(context: Context, person: String?, since: Long = 0): List<Entry.Messages> {
        val owner = MyVoice.load(context).name
        val chats = if (person != null) listOfNotNull(Chats.load(context, person)) else Chats.all(context)
        return chats.flatMap { c ->
            c.summaries.filter { it.to >= since }.map { s ->
                val newTasks = c.tasks.count {
                    !it.done && !it.event && it.source.isEmpty() && it.from >= s.from && it.to <= s.to && Reminders.isMine(it, owner)
                }
                Entry.Messages(c.name, s, newTasks, sms = c.service || c.messages.filter { it.time in s.from..s.to }.let { m -> m.isNotEmpty() && m.all { it.sms } })
            }
        }
    }

    /** Calls and WhatsApp summaries together, newest first. */
    fun feed(context: Context, person: String?, since: Long = 0): List<Entry> {
        val s = Settings.load(context)
        return (calls(context, s, person, since) + messages(context, person, since)).sortedByDescending { it.time }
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
        Chats.all(context).filter { !it.service && it.name !in settings.autoContacts && (it.tasks.isNotEmpty() || it.summaries.isNotEmpty()) }.map { it.name }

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
        unfollow(context, person)
    }

    /** Everything, for everyone ("למחוק את כל המידע"); the models stay. */
    fun deleteAll(context: Context) {
        WhatsAppLink.forget(context)
        Chats.all(context).forEach { Chats.delete(context, it.name); ChatSummaryJob.cancel(context, it.name) }
        File(context.filesDir, "transcripts").deleteRecursively()
        File(context.filesDir, "voice.json").delete()
        dropKeptMessages(context)
        listOf("settings", "profiles", "whatsapp_seen", "whatsapp_groups", "sms_seen", "health", "backlog", "onboarding").forEach {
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
