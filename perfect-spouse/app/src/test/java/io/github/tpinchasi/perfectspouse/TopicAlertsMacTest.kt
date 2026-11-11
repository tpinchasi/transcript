package io.github.tpinchasi.perfectspouse

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.ZoneId

/**
 * TopicAlerts on the Mac's Gemma (temperature 0, as on the phone), with a
 * real WhatsApp export: ALERTS_LLAMA (the server), ALERTS_CHAT (the export),
 * ALERTS_OWNER, ALERTS_FROM (YYYY-MM-DD), ALERTS_TOPICS ("מניות|SanDisk").
 * The topics offered for the chat (suggest), then, day by day as the phone
 * would get them, what each topic finds; then again with the first message
 * found for the first topic marked "לא בנושא". To ALERTS_OUT (build/alerts.txt).
 */
class TopicAlertsMacTest {
    private fun ask(url: String, system: String, user: String, max: Int): String {
        val body = JSONObject()
            .put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", system)).put(JSONObject().put("role", "user").put("content", user)))
            .put("temperature", 0).put("max_tokens", max)
            .put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
        val c = URL("$url/v1/chat/completions").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.readTimeout = 600_000
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        return JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim()
    }

    @Test
    fun onTheMac() {
        val url = System.getenv("ALERTS_LLAMA") ?: return
        val file = File(System.getenv("ALERTS_CHAT") ?: return)
        val owner = System.getenv("ALERTS_OWNER") ?: return
        val from = LocalDate.parse(System.getenv("ALERTS_FROM") ?: return)
        val topics = (System.getenv("ALERTS_TOPICS") ?: return).split('|').map { it.trim() }
        val out = File(System.getenv("ALERTS_OUT") ?: "build/alerts.txt").apply { parentFile?.mkdirs(); writeText("") }
        fun say(s: String) = out.appendText(s + "\n")
        val zone = ZoneId.systemDefault()
        val lines = WhatsAppExport.parse(file.readText()).filter { it.sender != null && !it.time.toLocalDate().isBefore(from) }
        val them = lines.mapNotNull { it.sender }.filter { it != owner }.groupingBy { it }.eachCount().maxBy { it.value }.key
        val messages = lines.map { l -> ChatMessage(l.time.atZone(zone).toInstant().toEpochMilli(), l.sender.takeUnless { it == owner }, l.text, history = true) }
        val chat = Chat(them, messages = messages)
        val where = TopicAlerts.where(chat)
        val (_, all) = Chats.summaryInput(chat, messages, true, "", emptyList(), owner)
        val t0 = System.currentTimeMillis()
        say("offered: " + TopicAlerts.suggest(where, all) { s, u -> ask(url, s, u, 120) }.joinToString(" | ") + "  (${(System.currentTimeMillis() - t0) / 1000}s)")
        val off = HashMap<String, MutableList<String>>()
        for (round in 1..2) {
            say("\n===== round $round" + if (round == 2) " (marked off: ${off.entries.joinToString { "${it.key}: «${it.value.first()}»" }})" else "")
            var asked = 0L
            for (day in messages.groupBy { java.time.Instant.ofEpochMilli(it.time).atZone(zone).toLocalDate() }.toSortedMap()) {
                val (_, dayLines) = Chats.summaryInput(chat, day.value, true, "", emptyList(), owner)
                val t = System.currentTimeMillis()
                val found = TopicAlerts.theirs(TopicAlerts.look(topics, where, dayLines, { off[it].orEmpty() }) { s, u -> ask(url, s, u, 200) })
                asked += System.currentTimeMillis() - t
                say("--- ${day.key} (${day.value.size} messages): ${found.size} of theirs found" + if (found.isEmpty()) "" else ", one alert: " + found.map { it.first }.distinct().joinToString(", "))
                found.forEach { (topic, line) -> say("  [$topic] $line") }
                if (round == 1 && off.isEmpty()) found.firstOrNull { it.first == topics.first() }?.let { off[it.first] = mutableListOf(it.second) }
            }
            say("asking: ${asked / 1000}s")
        }
    }
}
