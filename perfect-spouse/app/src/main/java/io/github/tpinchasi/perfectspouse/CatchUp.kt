package io.github.tpinchasi.perfectspouse

import android.content.Context
import java.time.LocalDate
import java.time.ZoneId

/**
 * Bringing in what was said before someone was added: their recorded calls,
 * their SMS (SmsInbox), and the WhatsApp messages kept from before (Recent),
 * from as far back as the user chooses; then transcribed and summarized like
 * new ones, with reminders. Older WhatsApp messages come from an export
 * (ChatImport).
 */
object CatchUp {
    /** How far back, as the user picks it. */
    enum class Period(val label: String, private val days: Long) {
        TODAY("היום", 0), WEEK("שבוע", 7), MONTH("חודש", 30), QUARTER("3 חודשים", 91), YEAR("שנה", 365), ALL("הכול", -1);

        fun since(today: LocalDate = LocalDate.now()): Long =
            if (days < 0) 0 else today.minusDays(days).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    /** What there is to bring in for each person. */
    data class Person(
        val name: String,
        val group: Boolean,
        val service: Boolean,
        /** Recordings not transcribed yet. */
        val calls: List<Recording>,
        /** Messages not saved yet: WhatsApp's and SMS. */
        val messages: List<ChatMessage>,
        /** SMS can't be looked for: no number for them (the app doesn't read the contacts). */
        val noNumber: Boolean,
    )

    data class Found(val people: List<Person>, val since: Long) {
        val calls: Int get() = people.sumOf { it.calls.size }
        val callMs: Long get() = people.sumOf { p -> p.calls.sumOf { it.durationMs } }
        val whatsApp: Int get() = people.sumOf { p -> p.messages.count { !it.sms } }
        val sms: Int get() = people.sumOf { p -> p.messages.count { it.sms } }
        val nothing: Boolean get() = calls == 0 && whatsApp + sms == 0
    }

    private fun millis(r: Recording) = r.time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** What there is from `since` (epoch ms) for `names` (as followed). Slow: off the main thread. */
    fun find(context: Context, names: List<String>, since: Long): Found {
        val settings = Settings.load(context)
        val recordings = runCatching { Recordings.list(context) }.getOrDefault(emptyList())
        val kept = Recent.names(context)
        val canReadSms = SmsInbox.canRead(context)
        return Found(names.map { name ->
            val chat = Chats.load(context, name)
            val group = Chats.isGroup(context, name)
            val service = chat?.service == true || Chats.smsSeen(context).any { it.first == name && it.second }
            val calls = if (group || service) emptyList() else recordings.filter { r ->
                r.contact?.let(settings::contactFor) == name && millis(r) >= since &&
                    !Store.has(context, r) && Store.loadError(context, r) == null
            }
            // Kept from their notifications (under their name, or their number).
            val recent = kept.filter { (settings.contactFor(it) ?: it) == name }.flatMap { Recent.messages(context, it, since) }
            val numbers = listOfNotNull(settings.phones[name])
            val findSms = !group && SmsInbox.canFind(name, numbers, service)
            val sms = if (canReadSms && findSms) SmsInbox.messages(context, name, numbers, since) else emptyList()
            val messages = Chats.fresh(chat?.messages.orEmpty(), (recent + sms).sortedBy { it.time })
            Person(name, group, service, calls, messages, noNumber = !group && !findSms)
        }, since)
    }

    /** Saves what was found, and starts transcribing and summarizing it. */
    fun run(context: Context, found: Found) {
        val ids = found.people.flatMap { p -> p.calls.map { it.id } }
        if (ids.isNotEmpty()) TranscribeService.enqueue(context, ids, auto = true)
        for (p in found.people) {
            if (p.messages.isEmpty()) continue
            Chats.addHistory(context, p.name, p.group, p.messages, p.service)
            summarize(context, p.name, found.since)
        }
        Jobs.changes.value++
    }

    /** Summarizes `name`'s messages from `since` that no summary covers:
     *  the earlier ones up to their first summary, and any after their last. */
    fun summarize(context: Context, name: String, since: Long) {
        val chat = Chats.load(context, name) ?: return
        val first = chat.summaries.minOfOrNull { it.from }
        if (first == null) {
            TranscribeService.chat(context, name, since)
            return
        }
        if (chat.messages.any { it.time in since until first }) TranscribeService.chat(context, name, since, until = first - 1)
        if (chat.unsummarized.isNotEmpty()) TranscribeService.chat(context, name, auto = true)
    }

    /** "3 שיחות ו-40 הודעות": what's being brought in, for a message. */
    fun describe(found: Found): String {
        val parts = listOfNotNull(
            found.calls.takeIf { it > 0 }?.let { Dates.plural(it, "שיחה אחת", "2 שיחות", "{n} שיחות") },
            (found.whatsApp + found.sms).takeIf { it > 0 }?.let { Dates.plural(it, "הודעה אחת", "2 הודעות", "{n} הודעות") },
        )
        return parts.joinToString(" ו-")
    }
}
