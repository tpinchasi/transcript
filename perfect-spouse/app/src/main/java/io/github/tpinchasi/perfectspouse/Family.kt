package io.github.tpinchasi.perfectspouse

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Someone in the user's family, kids first (who may have no phone): what
 *  a group says to or about them comes to the user (Family). */
data class FamilyMember(
    val name: String,
    /** Who they are: "הבת שלי, כיתה ג׳2". */
    val about: String = "",
    /** What else they're called in messages: "נועל׳ה". */
    val nicknames: List<String> = emptyList(),
    /** Their contact on the phone, if they have one ("עופרי פינחסי"): the name
     *  their calls and messages come under, and they write under in groups. */
    val contact: String = "",
) {
    val names: List<String> get() = (listOf(name) + nicknames + listOf(contactName(contact)))
        .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
}

/** A contact's name as words ("עופרי 🦄" → "עופרי"): to find in messages. */
private fun contactName(contact: String): String =
    contact.replace(Regex("""[^\p{L}\p{N}\s'׳"״-]"""), " ").replace(Regex("""\s+"""), " ").trim()

/**
 * The user's family, and the groups about them: "הורי כיתה ג׳2" is נועה's
 * class (ContactProfile.family, on the group). In such a group, what names
 * the family member is the user's to see to; a request to the whole class
 * ("כולם להביא חולצה לבנה") stays everyone's, as before (decided 15.10.2026).
 *
 * The group's summary is told who they are, but isn't asked whose things
 * are: told to write the child's name as whose a request is, the model
 * didn't, and "הורים של נועל׳ה, דני ותמר — חסר אישור" came out "דני ותמר:
 * להחזיר אישור" (2 of 3; llama.cpp, 15.10.2026). So the messages that
 * mention them are asked about on their own (prompt): what's asked of me or
 * of them. That found all three of a test's, 3 of 3, and nothing in a
 * compliment ("כל הכבוד לנועה"). What the summary itself made of those
 * messages is replaced by that (withAnswer).
 */
object Family {
    private fun prefs(context: Context) = context.getSharedPreferences("family", Context.MODE_PRIVATE)

    fun all(context: Context): List<FamilyMember> =
        prefs(context).all.mapNotNull { (name, v) ->
            runCatching {
                val o = JSONObject(v as String)
                val nick = o.optJSONArray("nicknames") ?: JSONArray()
                FamilyMember(name, o.optString("about"), (0 until nick.length()).map { nick.getString(it) }, o.optString("contact"))
            }.getOrNull()
        }.sortedBy { it.name }

    fun get(context: Context, name: String): FamilyMember? = all(context).firstOrNull { it.name == name }

    /** Saves `m`; renamed from `oldName`: the groups linked to them follow. */
    fun save(context: Context, m: FamilyMember, oldName: String? = null) {
        val e = prefs(context).edit()
        if (oldName != null && oldName != m.name) e.remove(oldName)
        e.putString(
            m.name,
            JSONObject().put("about", m.about.trim()).put("nicknames", JSONArray(m.nicknames.map { it.trim() }.filter { it.isNotEmpty() }))
                .put("contact", m.contact.trim()).toString(),
        )
        e.apply()
        if (oldName != null && oldName != m.name) {
            for (g in groupsOf(context, oldName)) {
                val p = Profiles.load(context, g)
                Profiles.save(context, g, p.copy(family = p.family.map { if (it == oldName) m.name else it }))
            }
        }
    }

    fun delete(context: Context, name: String) {
        prefs(context).edit().remove(name).apply()
        for (g in groupsOf(context, name)) link(context, g, name, false)
    }

    /** The groups (followed) linked to `name`. */
    fun groupsOf(context: Context, name: String): List<String> =
        Settings.load(context).autoContacts.keys.filter { name in Profiles.load(context, it).family }.sorted()

    /** The family members `group` is about. */
    fun of(context: Context, group: String): List<FamilyMember> {
        val linked = Profiles.load(context, group).family
        if (linked.isEmpty()) return emptyList()
        return all(context).filter { it.name in linked }
    }

    fun link(context: Context, group: String, name: String, on: Boolean) {
        val p = Profiles.load(context, group)
        Profiles.save(context, group, p.copy(family = if (on) (p.family + name).distinct() else p.family - name))
    }

    /** For the summary's header: "נועה (הבת שלי, כיתה ג׳2; נקראת גם נועל׳ה)". */
    fun describe(members: List<FamilyMember>): String = members.joinToString("; ") { m ->
        val more = listOfNotNull(m.about.trim().ifEmpty { null }, m.nicknames.takeIf { it.isNotEmpty() }?.let { "נקרא/ת גם " + it.joinToString(", ") })
        if (more.isEmpty()) m.name else m.name + " (" + more.joinToString("; ") + ")"
    }

    /** The family member whose contact `person` is (as followed), if any. */
    fun withContact(context: Context, person: String): FamilyMember? = all(context).firstOrNull { it.contact.isNotBlank() && it.contact == person }

    /** Of `messages`, the ones from others that mention `members` (their text,
     *  a voice message, a picture's), or that they wrote (under their contact's name). */
    fun aboutThem(messages: List<ChatMessage>, members: List<FamilyMember>): List<ChatMessage> =
        messages.filter { m ->
            val sender = m.sender ?: return@filter false
            members.any { mem ->
                (mem.contact.isNotBlank() && (sender == mem.contact || sender == contactName(mem.contact))) ||
                    listOfNotNull(m.text, m.voice?.transcript, m.media?.text, m.media?.speech).any { mentions(it, mem) }
            }
        }

    /** At most this many of them are asked about (the newest): the question has a small context. */
    const val MAX_ASKED = 15

    /** The question about the messages that mention them: `lines` as Chats.summaryInput writes them (dates added). */
    fun prompt(members: List<FamilyMember>, group: String, today: String, lines: List<String>): Pair<String, String> {
        val system = "אתה עוזר להורה לא לפספס מה שנוגע למשפחה שלו בקבוצות וואטסאפ. כתוב בעברית בלבד."
        val who = members.joinToString("; ") { m ->
            val more = listOfNotNull(
                m.nicknames.takeIf { it.isNotEmpty() }?.let { "נקרא/ת גם " + it.joinToString(", ") },
                m.contact.takeIf { it.isNotBlank() }?.let { "כותב/ת בשם \"" + contactName(it) + "\"" },
            )
            m.name + (if (m.about.isBlank()) " מהמשפחה שלי" else " — " + m.about.trim()) +
                (if (more.isEmpty()) "" else " (" + more.joinToString("; ") + ")")
        }
        val wrote = members.any { it.contact.isNotBlank() }
        val user = """היום $today. $who.
אלה ההודעות בקבוצה "$group" שמזכירות ${if (members.size == 1) "אותו או אותה" else "אותם"}${if (wrote) ", וגם ההודעות ש${if (members.size == 1) "לו או שלה" else "להם"}" else ""}:
${lines.joinToString("\n")}

מה מבקשים ממני או מ${members.joinToString(" או מ") { it.name }} לעשות, להביא או לענות? רק בקשות ודברים שצריך לעשות — לא תודות, ברכות או מחמאות. שורה לכל דבר, בצורה: "- מה לעשות | מועד". המועד בצורה YYYY-MM-DD HH:MM, או YYYY-MM-DD בלי שעה, ורק אם נאמר; ליד מילים כמו "מחר" או "יום ראשון" כתוב בסוגריים מרובעים התאריך שלהן — העתק אותו משם. אם אין מועד, השמט את "| מועד". כתוב כל דבר כך שיובן גם לבד. אם אין מה לעשות — 0."""
        return system to user
    }

    private val DUE = Regex("""(\d{4}-\d{2}-\d{2})(?:[ T,]+(\d{1,2}:\d{2}))?""")

    /**
     * The answer, as the user's tasks, with the family member's name in each
     * ("נועה: להחזיר אישור לטיול השנתי"). A date only if it's one of the
     * messages' (`said`: their lines): asked for none, the model wrote
     * today's ("לאסוף את הקלמר | 2026-10-15") or "ללא מועד".
     */
    fun parseAnswer(reply: String, members: List<FamilyMember>, said: String, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): List<ParsedTask> {
        val dates = DUE.findAll(said).map { it.groupValues[1] }.toSet()
        return reply.lines().mapNotNull { raw ->
            val line = raw.replace("**", "").trim().removePrefix("-").removePrefix("•").trim()
            val what = line.substringBefore('|').trim().trimEnd('.', ' ')
            if (what.isEmpty() || Chats.isNothing(what) || what.startsWith("אין ") || what.startsWith("לא צריך")) return@mapNotNull null
            val m = DUE.find(line.substringAfter('|', ""))?.takeIf { it.groupValues[1] in dates }
            val date = m?.let { runCatching { java.time.LocalDate.parse(it.groupValues[1]) }.getOrNull() }
            val time = m?.groupValues?.get(2)?.takeIf { it.isNotEmpty() }?.let { runCatching { java.time.LocalTime.parse(it.padStart(5, '0')) }.getOrNull() }
            val due = date?.atTime(time ?: java.time.LocalTime.of(Chats.DEFAULT_HOUR, 0))?.atZone(zone)?.toInstant()?.toEpochMilli()
            // Whose: the one it names, else the one the messages are about.
            val them = members.filter { mentions(what, it) }
            val named = if (them.isNotEmpty()) what else members.filter { mem -> mentions(said, mem) }.ifEmpty { members }.joinToString(" ו") { it.name } + ": " + what
            ParsedTask("אני", named, due, timed = due != null && time != null)
        }.distinctBy { it.what }
    }

    /** The summary's tasks, with the answer about the family members in
     *  place of its own for the same messages: the ones naming them. */
    fun withAnswer(tasks: List<ParsedTask>, answer: List<ParsedTask>, members: List<FamilyMember>): List<ParsedTask> =
        tasks.filter { t -> t.event || members.none { m -> mentions(t.who, m) || mentions(t.what, m) } } + answer

    /** Asks the summary model about `about` (aboutThem) in `group`: the user's tasks for them. */
    fun ask(context: Context, members: List<FamilyMember>, group: Chat, about: List<ChatMessage>): List<ParsedTask> {
        if (members.isEmpty() || about.isEmpty()) return emptyList()
        val file = Models.summaryModelFile(context) ?: return emptyList()
        val asked = about.takeLast(MAX_ASKED)
        val (_, lines) = Chats.summaryInput(group, asked, true, names = members.flatMap { it.names })
        val today = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd", java.util.Locale.forLanguageTag("he")))
        val (system, user) = prompt(members, group.name, today, lines.filterNot { it.startsWith("---") })
        val reply = Summarizer(context, file, Device.summaryThreads()).ask(system, user, maxTokens = 300)
        return parseAnswer(reply, members, lines.joinToString("\n"))
    }

    /** `name` is in `text` as a word, with up to two of Hebrew's prefixes ("לנועה", "ולנועה", "של נועה").
     *  A geresh as an apostrophe too: the model wrote "נועל'ה" for "נועל׳ה". */
    fun named(text: String, name: String): Boolean {
        val n = apostrophes(name.trim())
        if (n.isEmpty()) return false
        return Regex("""(?<!\p{L})[והלבמשכ]{0,2}${Regex.escape(n)}(?![\p{L}'])""").containsMatchIn(apostrophes(text))
    }

    private fun apostrophes(s: String) = s.replace(Regex("""[׳’`]"""), "'")

    /** Whether `text` mentions `m`, by name or nickname. */
    fun mentions(text: String, m: FamilyMember): Boolean = m.names.any { named(text, it) }
}
