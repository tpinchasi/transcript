package io.github.tpinchasi.perfectspouse

import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.exp

/**
 * VoiceRequests on the Mac, with the phone's model under llama-server: is
 * each sentence said to the owner a request, and what's to be done. Runs only
 * with VOICE_LLAMA (the server, e.g. http://localhost:8111) set; writes each
 * case to VOICE_OUT (build/voice-requests.txt).
 */
class VoiceRequestsMacTest {
    private class Server(private val url: String) : Misheard.Asker {
        private fun post(system: String, user: String, maxTokens: Int, probs: Boolean): JSONObject {
            val body = JSONObject()
                .put("messages", listOf(mapOf("role" to "system", "content" to system), mapOf("role" to "user", "content" to user)))
                .put("temperature", 0).put("max_tokens", maxTokens)
                .put("chat_template_kwargs", mapOf("enable_thinking" to false))
            if (probs) body.put("logprobs", true).put("top_logprobs", 8)
            val c = URL("$url/v1/chat/completions").openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            return JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("choices").getJSONObject(0)
        }

        override fun ask(system: String, user: String, maxTokens: Int) = post(system, user, maxTokens, false).getJSONObject("message").getString("content").trim()

        override fun yes(system: String, user: String): Float {
            val top = post(system, user, 2, true).getJSONObject("logprobs").getJSONArray("content").getJSONObject(0).getJSONArray("top_logprobs")
            return (0 until top.length()).map { top.getJSONObject(it) }
                .filter { it.getString("token").trim().startsWith("כן") }.sumOf { exp(it.getDouble("logprob")) }.toFloat()
        }
    }

    /** What was said; what's to be done (a word it must have), or "" for none. */
    private val cases = listOf(
        "היי תומר, אני צריכה שתוריד את הזבל" to "זבל",
        "תומר, תזכור לקנות חלב בדרך הביתה" to "חלב",
        "הייתי אומר, אני צריכה שתוריד את הזבל" to "זבל",
        "תומר, מחר אתה לוקח את נועה מהגן" to "נועה",
        "שלום תומר, תתקשר לאמא שלך היום בערב" to "להתקשר",
        "תומר אתה יכול לתקן את הברז במטבח?" to "ברז",
        "היי תומר, אל תשכח לשלם את החשבון של החשמל עד יום חמישי" to "חשמל",
        "תומר איפה אתה?" to "",
        "תומר בוא לאכול" to "",
        "היי תומר, מה שלומך?" to "",
        "תומר, הילדים כבר ישנים" to "",
        "תומר, ראית את המפתחות שלי?" to "",
        "אני ותומר הולכים מחר לסרט" to "",
        "תומר תודה רבה" to "",
        "תומר, אתה שומע אותי?" to "",
    )

    @Test
    fun onTheMac() {
        val url = System.getenv("VOICE_LLAMA") ?: return
        val server = Server(url)
        val now = ZonedDateTime.of(2026, 10, 30, 18, 30, 0, 0, ZoneId.of("Asia/Jerusalem"))
        val out = File(System.getenv("VOICE_OUT") ?: "build/voice-requests.txt").apply { parentFile?.mkdirs(); writeText("") }
        var good = 0
        for ((said, want) in cases) {
            val steps = mutableListOf<String>()
            val r = VoiceRequests.understand(server, "עינת", "תומר", said, now) { steps += it }
            val ok = if (want.isEmpty()) r == null else r != null && want in r.what
            if (ok) good++
            out.appendText("${if (ok) "OK " else "BAD"} $said -> ${r?.what ?: "(none)"}${r?.due?.let { " · " + java.time.Instant.ofEpochMilli(it).atZone(now.zone).toLocalDateTime() } ?: ""}\n")
            steps.forEach { out.appendText("      $it\n") }
        }
        out.appendText("$good/${cases.size}\n")
    }
}
