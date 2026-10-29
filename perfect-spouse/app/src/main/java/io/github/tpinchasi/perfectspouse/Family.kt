package io.github.tpinchasi.perfectspouse

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Someone in the user's family: a contact marked as family (Kinds: "אשתי",
 *  "הבת שלי"), by the contact's name; or someone without a phone (a young
 *  child), by their name. What a group says to or about them comes to the
 *  user (Family). */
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

    /** A contact marked as family, not someone added without a phone. */
    val isContact: Boolean get() = contact.isNotBlank() && name == contact

    /** What they're called, to the model and in a task ("עופרי: …"): a
     *  contact's first nickname, as "עופרי פינחסי 🦄" or "חיים שלי" isn't. */
    val called: String get() = if (isContact) nicknames.firstOrNull()?.trim()?.ifEmpty { null } ?: contactName(contact) else name
}

/** A contact's name as words ("עופרי 🦄" → "עופרי"): to find in messages. */
private fun contactName(contact: String): String =
    contact.replace(Regex("""[^\p{L}\p{N}\s'׳"״-]"""), " ").replace(Regex("""\s+"""), " ").trim()

/**
 * The user's family — the contacts marked as family, and those without a
 * phone (until 21.10.2026 all of them were a list of their own, beside the
 * contacts: "if I defined a contact as my wife, we don't need a separate
 * list") — and the groups about them: "הורי כיתה ג׳2" is נועה's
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
    /** The ones kept here: without a phone (and, from before, ones whose contact isn't followed). */
    private fun prefs(context: Context) = context.getSharedPreferences("family", Context.MODE_PRIVATE)

    fun all(context: Context): List<FamilyMember> {
        merge(context)
        val s = Settings.load(context)
        val contacts = s.autoContacts.keys.filter { !Chats.isGroup(context, it) }.mapNotNull { c ->
            val p = Profiles.load(context, c)
            if (Kinds.of(p.relationship)?.family == true) FamilyMember(c, p.about.trim().ifEmpty { p.relationship }, p.nicknames, c) else null
        }
        return (contacts + stored(context).filter { k -> contacts.none { it.name == k.name } }).sortedBy { it.name }
    }

    /** The ones without a phone (kept here, not contacts). */
    fun kept(context: Context): List<FamilyMember> {
        merge(context)
        return stored(context)
    }

    private fun stored(context: Context): List<FamilyMember> =
        prefs(context).all.mapNotNull { (name, v) ->
            runCatching {
                val o = JSONObject(v as String)
                val nick = o.optJSONArray("nicknames") ?: JSONArray()
                FamilyMember(name, o.optString("about"), (0 until nick.length()).map { nick.getString(it) }, o.optString("contact"))
            }.getOrNull()
        }.sortedBy { it.name }

    fun get(context: Context, name: String): FamilyMember? = all(context).firstOrNull { it.name == name }

    /** A contact's kind, as the words of a family member's "מי זה?" say it: for [merge]. */
    internal fun kindIn(words: String): Kind? {
        val w = words.replace(Regex("""[^\p{L}\s]"""), " ").split(Regex("""\s+""")).filter { it.isNotEmpty() }.toSet()
        fun has(vararg any: String) = any.any { it in w }
        val label = when {
            has("אשתי") -> "אשתי"
            has("בעלי") -> "בעלי"
            "בת הזוג" in words -> "בת הזוג שלי"
            "בן הזוג" in words -> "בן הזוג שלי"
            has("בתי") || "הבת שלי" in words || has("הבת", "בת") -> "הבת שלי"
            has("בני") || "הבן שלי" in words || has("הבן", "בן") -> "הבן שלי"
            has("אמא", "אמי") -> "אמא"
            has("אבא", "אבי") -> "אבא"
            has("אחותי", "אחות") -> "אחות"
            has("אחי", "אח") -> "אח"
            else -> return null
        }
        return Kinds.of(label)
    }

    /**
     * The family members kept here whose contact is followed and marked as
     * family become that contact: their name a nickname (so a sheet's "עופרי"
     * is still theirs), the groups linked to them linked to the contact. The
     * first time (21.10.2026, when the list went), a contact not marked as
     * anything yet is marked as what "מי זה?" says. The rest stay here.
     */
    private fun merge(context: Context) {
        val done = context.getSharedPreferences("family_merged", Context.MODE_PRIVATE)
        val first = !done.getBoolean("merged", false)
        val followed = Settings.load(context).autoContacts.keys
        for (m in stored(context)) {
            if (m.contact.isBlank() || m.contact !in followed || Chats.isGroup(context, m.contact)) continue
            val p = Profiles.load(context, m.contact)
            val now = Kinds.of(p.relationship)
            val kind = now?.takeIf { it.family } ?: (if (first && now == null) kindIn(m.about + " " + p.relationship) else null) ?: continue
            val named = Kinds.apply(p.copy(about = p.about.ifBlank { m.about }), kind)
            val nicknames = (p.nicknames + listOf(m.name).filter { it != contactName(m.contact) } + m.nicknames)
                .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            Profiles.save(context, m.contact, (if (now == kind) p else named).copy(nicknames = nicknames))
            for (g in groupsOf(context, m.name)) {
                val gp = Profiles.load(context, g)
                Profiles.save(context, g, gp.copy(family = gp.family.map { if (it == m.name) m.contact else it }.distinct()))
            }
            prefs(context).edit().remove(m.name).apply()
        }
        if (first) done.edit().putBoolean("merged", true).apply()
    }

    /** Words a contact's name may start with that aren't what anyone's called ("אמא", "חיים שלי"). */
    private val NOT_NAMES = setOf(
        "אמא", "אבא", "אמי", "אבי", "סבתא", "סבא", "אחי", "אחותי", "בעלי", "אשתי", "חיים", "אהובה", "אהובתי", "אהובי", "מאמי", "בובה", "נשמה",
        "mom", "dad", "mother", "father", "wife", "husband", "home", "my", "love",
    )

    /** A contact just marked as family, without nicknames yet: their contact's first name ("עופרי" of
     *  "עופרי פינחסי 🦄"), if it is one; shown, to change. */
    fun withName(p: ContactProfile, contact: String): ContactProfile {
        if (Kinds.of(p.relationship)?.family != true || p.nicknames.isNotEmpty()) return p
        val first = contactName(contact).substringBefore(' ').trim()
        return if (first.length >= 2 && first.lowercase() !in NOT_NAMES) p.copy(nicknames = listOf(first)) else p
    }

    /** Saves `m` (one without a phone); renamed from `oldName`: the groups linked to them follow. */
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
        val also = m.nicknames.filter { it != m.called }
        val more = listOfNotNull(m.about.trim().ifEmpty { null }, also.takeIf { it.isNotEmpty() }?.let { "נקרא/ת גם " + it.joinToString(", ") })
        if (more.isEmpty()) m.called else m.called + " (" + more.joinToString("; ") + ")"
    }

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
                m.nicknames.filter { it != m.called }.takeIf { it.isNotEmpty() }?.let { "נקרא/ת גם " + it.joinToString(", ") },
                m.contact.takeIf { it.isNotBlank() }?.let { "כותב/ת בשם \"" + contactName(it) + "\"" },
            )
            m.called + (if (m.about.isBlank()) " מהמשפחה שלי" else " — " + m.about.trim()) +
                (if (more.isEmpty()) "" else " (" + more.joinToString("; ") + ")")
        }
        val wrote = members.any { it.contact.isNotBlank() }
        val user = """היום $today. $who.
אלה ההודעות בקבוצה "$group" שמזכירות ${if (members.size == 1) "אותו או אותה" else "אותם"}${if (wrote) ", וגם ההודעות ש${if (members.size == 1) "לו או שלה" else "להם"}" else ""}:
${lines.joinToString("\n")}

מה מבקשים ממני או מ${members.joinToString(" או מ") { it.called }} לעשות, להביא או לענות? רק בקשות ודברים שצריך לעשות — לא תודות, ברכות או מחמאות. שורה לכל דבר, בצורה: "- מה לעשות | מועד". המועד בצורה YYYY-MM-DD HH:MM, או YYYY-MM-DD בלי שעה, ורק אם נאמר; ליד מילים כמו "מחר" או "יום ראשון" כתוב בסוגריים מרובעים התאריך שלהן — העתק אותו משם; כשכתובים שם שני תאריכים, המילה יכולה להתכוון לשניהם — בחר את זה שמתאים למה שנאמר. אם אין מועד, השמט את "| מועד". כתוב כל דבר כך שיובן גם לבד. אם אין מה לעשות — 0."""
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
            val named = if (them.isNotEmpty()) what else members.filter { mem -> mentions(said, mem) }.ifEmpty { members }.joinToString(" ו") { it.called } + ": " + what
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
