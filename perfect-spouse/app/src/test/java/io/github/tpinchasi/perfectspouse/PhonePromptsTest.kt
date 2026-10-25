package io.github.tpinchasi.perfectspouse

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File

/**
 * With PHONE_PROMPTS set to a JSON file of jobs, writes the prompt the app
 * would give the model for each, from data copied off the phone (run-as, on
 * a -Pdebuggable build), to try changes with llama.cpp on the Mac:
 *
 *   {"chat": "<chat>.json", "from": ms, "to": ms, "out": "<file>"}  messages from..to
 *   {"call": "<transcript>.json", "title": "חיים שלי", "time": "2026-10-14T13:13:26",
 *    "me": "<owner>", "chatFile": "<their chat>.json", "out": "<file>"}  a call
 *
 *   {"chat": …, "from": …, "to": …, "familyAsk": true, "family": …, "out": …}  the question about
 *     the messages that mention the family (Family.prompt)
 *
 * Optional: "about", "focus", "remind" (the person's profile), "shopping"
 * (marked for the shopping list: a list they sent is said, not shown),
 * "family" (a group's family members, as names: "נועה|הבת שלי, כיתה ג׳2|נועל׳ה;…"). What was
 * saved before (reminders, events) is what the chat had from before then.
 */
class PhonePromptsTest {
    @Test
    fun writePhonePrompts() {
        val jobs = System.getenv("PHONE_PROMPTS")?.let { JSONArray(File(it).readText()) } ?: return
        for (i in 0 until jobs.length()) {
            val j = jobs.getJSONObject(i)
            val (system, user) = if (j.has("call")) call(j) else if (j.optBoolean("familyAsk")) familyAsk(j) else chat(j)
            File(j.getString("out")).writeText(JSONObject().put("system", system).put("user", user).toString())
        }
    }

    private fun load(path: String) = Chat.fromJson(JSONObject(File(path).readText()))

    private fun chat(j: JSONObject): Pair<String, String> {
        val chat = load(j.getString("chat"))
        val from = j.getLong("from")
        val to = j.getLong("to")
        val messages = chat.messages.filter { it.time in from..to }
        val before = chat.copy(tasks = chat.tasks.filter { it.to < from })
        val open = Chats.openItems(before, to, source = "", from = messages.first().time, to = messages.last().time)
        val family = family(j)
        val (header, lines) = Chats.summaryInput(before, messages, true, j.optString("about"), open, j.optString("me"), j.optBoolean("shopping"), Family.describe(family))
        return Summarizer.chatPrompt(header, lines, true, j.optString("focus"), j.optString("remind"), open.isNotEmpty(), before.group, before.service)
    }

    private fun family(j: JSONObject) = j.optString("family").split(';').filter { it.isNotBlank() }.map { m ->
        m.split('|').let { FamilyMember(it[0], it.getOrElse(1) { "" }, it.getOrElse(2) { "" }.split(',').filter { n -> n.isNotBlank() }, it.getOrElse(3) { "" }) }
    }

    private fun familyAsk(j: JSONObject): Pair<String, String> {
        val chat = load(j.getString("chat"))
        val members = family(j)
        val about = Family.aboutThem(chat.messages.filter { it.time in j.getLong("from")..j.getLong("to") }, members)
        val (_, lines) = Chats.summaryInput(chat, about, true)
        val today = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd", java.util.Locale.forLanguageTag("he")))
        return Family.prompt(members, chat.name, today, lines.filterNot { it.startsWith("---") })
    }

    private fun call(j: JSONObject): Pair<String, String> {
        val transcript = Transcript.fromJson(JSONObject(File(j.getString("call")).readText()))
        val time = java.time.LocalDateTime.parse(j.getString("time"))
        val at = time.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val open = j.optString("chatFile").takeIf { it.isNotEmpty() }
            ?.let { load(it) }?.let { c -> Chats.openItems(c.copy(tasks = c.tasks.filter { it.from < at }), at) }.orEmpty()
        val hebrew = Summarizer.isHebrew(transcript)
        // callPrompt adds what's saved to the header itself.
        val (header, lines) = Summarizer.callInput(j.getString("title"), time, transcript, hebrew, j.optString("about"), j.optString("me"), emptyList())
        return Summarizer.callPrompt(header, lines, hebrew, j.optString("focus"), j.optString("remind"), open)
    }
}
