package io.github.tpinchasi.perfectspouse

import android.content.Context
import java.time.LocalDate
import java.time.ZoneId

/**
 * Bringing in what was said before someone was added: their recorded calls,
 * their SMS (SmsInbox), and — with WhatsApp read directly — their WhatsApp
 * messages, asked of WhatsApp then (WhatsAppLink.fetchHistory), from as far
 * back as the user chooses; then transcribed and summarized like new ones,
 * with reminders. Nothing of people not followed is kept to do this. From
 * notifications, WhatsApp's past comes only from an export (ChatImport).
 */
object CatchUp {
    /** How far back, as the user picks it: a month at most. Further back
     *  was days of work for the phone (25 calls kept it hot for two hours,
     *  14.10.2026), for what's mostly over. */
    enum class Period(val label: String, private val days: Long) {
        TODAY("היום", 0), WEEK("השבוע האחרון", 7), MONTH("החודש האחרון", 30);

        fun since(today: LocalDate = LocalDate.now()): Long =
            today.minusDays(days).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    /** What there is to bring in for each person. */
    data class Person(
        val name: String,
        val group: Boolean,
        val service: Boolean,
        /** Recordings not transcribed yet. */
        val calls: List<Recording>,
        /** SMS not saved yet. */
        val messages: List<ChatMessage>,
        /** SMS can't be looked for: no number for them (the app doesn't read the contacts). */
        val noNumber: Boolean,
        /** Their WhatsApp messages can be asked of WhatsApp (read directly, and their chat is known). */
        val whatsApp: Boolean = false,
        /** Read directly, but their chat isn't known yet (WhatsApp sends its
         *  chats a few minutes after linking): asked for once it is (WhatsAppLink.fetchLater). */
        val whatsAppLater: Boolean = false,
    )

    data class Found(val people: List<Person>, val since: Long) {
        val calls: Int get() = people.sumOf { it.calls.size }
        val callMs: Long get() = people.sumOf { p -> p.calls.sumOf { it.durationMs } }
        /** Chats whose WhatsApp messages will be asked for (how many isn't known before). */
        val whatsApp: Int get() = people.count { it.whatsApp }
        val whatsAppLater: Int get() = people.count { it.whatsAppLater }
        val sms: Int get() = people.sumOf { p -> p.messages.size }
        val nothing: Boolean get() = calls == 0 && whatsApp + whatsAppLater + sms == 0
    }

    private fun millis(r: Recording) = r.time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** What there is from `since` (epoch ms) for `names` (as followed). Slow: off the main thread. */
    fun find(context: Context, names: List<String>, since: Long): Found {
        val settings = Settings.load(context)
        val recordings = runCatching { Recordings.list(context) }.getOrDefault(emptyList())
        val canReadSms = SmsInbox.canRead(context)
        return Found(names.map { name ->
            val chat = Chats.load(context, name)
            val group = Chats.isGroup(context, name)
            val service = chat?.service == true || Chats.smsSeen(context).any { it.first == name && it.second }
            val calls = if (group || service) emptyList() else recordings.filter { r ->
                r.contact?.let(settings::contactFor) == name && millis(r) >= since &&
                    !Store.has(context, r) && !Store.forgotten(context, r) && Store.loadError(context, r) == null
            }
            val numbers = listOfNotNull(settings.phones[name])
            val findSms = !group && SmsInbox.canFind(name, numbers, service)
            val sms = if (canReadSms && findSms) SmsInbox.messages(context, name, numbers, since).filterNot { service && Sms.isAd(it.text) } else emptyList()
            val messages = Chats.fresh(chat?.messages.orEmpty(), sms)
            val whatsApp = !service && WhatsAppLink.canFetch(context, name)
            Person(
                name, group, service, calls, messages, noNumber = !group && !findSms,
                whatsApp = whatsApp, whatsAppLater = !service && !whatsApp && WhatsAppLink.active(context),
            )
        }, since)
    }

    /** Saves what was found, asks WhatsApp for theirs, and starts
     *  transcribing and summarizing it, in the background: after new calls
     *  and messages, gently (Device.gentle). With WhatsApp's coming, the
     *  summary waits for it (WhatsAppLink, when it's in), to be one summary. */
    fun run(context: Context, found: Found) {
        val ids = found.people.flatMap { p -> p.calls.map { it.id } }
        if (ids.isNotEmpty()) TranscribeService.enqueue(context, ids, auto = true, background = true)
        for (p in found.people) {
            if (p.messages.isNotEmpty()) Chats.addHistory(context, p.name, p.group, p.messages, p.service)
            if (p.whatsApp && WhatsAppLink.fetchHistory(context, p.name, found.since)) continue
            // Their chat not known yet (just linked): asked for when it is, and summarized then.
            if (p.whatsAppLater) WhatsAppLink.fetchLater(context, p.name, found.since)
            if (p.messages.isNotEmpty()) summarize(context, p.name, found.since, background = true)
        }
        Jobs.changes.value++
    }

    /** "לסכם מחדש": `name`'s messages from `since` summarized again — asked
     *  of WhatsApp again first, when it's read directly (a video saved before
     *  videos were watched comes back with what it takes to fetch it).
     *  Returns whether WhatsApp was asked. */
    fun redo(context: Context, name: String, since: Long): Boolean {
        if (WhatsAppLink.canFetch(context, name) && WhatsAppLink.fetchHistory(context, name, since, redo = true)) return true
        Chats.redo(context, name, since, System.currentTimeMillis(), null)
        summarize(context, name, since, background = false)
        Jobs.changes.value++
        return false
    }

    /** Summarizes `name`'s messages from `since` that no summary covers:
     *  the earlier ones up to their first summary, and any after their last.
     *  `background`: brought in from before, done after the rest, gently;
     *  not "לסכם מחדש", which the user waits for. */
    fun summarize(context: Context, name: String, since: Long, background: Boolean) {
        val chat = Chats.load(context, name) ?: return
        val first = chat.summaries.minOfOrNull { it.from }
        if (first == null) {
            TranscribeService.chat(context, name, since, background = background)
            return
        }
        if (chat.messages.any { it.time in since until first }) TranscribeService.chat(context, name, since, until = first - 1, background = background)
        if (chat.unsummarized.isNotEmpty()) TranscribeService.chat(context, name, auto = true, background = background)
    }

    /** "3 שיחות ו-40 הודעות": what's being brought in, for a message. */
    fun describe(found: Found): String {
        val parts = listOfNotNull(
            found.calls.takeIf { it > 0 }?.let { Dates.plural(it, "שיחה אחת", "2 שיחות", "{n} שיחות") },
            found.sms.takeIf { it > 0 }?.let { Dates.plural(it, "הודעת SMS אחת", "2 הודעות SMS", "{n} הודעות SMS") },
            "הודעות וואטסאפ".takeIf { found.whatsApp > 0 },
        )
        // "ו-3 הודעות", but "והודעות".
        return parts.reduceOrNull { all, part -> all + " ו" + (if (part.first().isDigit()) "-" else "") + part }.orEmpty()
    }
}
