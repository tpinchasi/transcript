package io.github.tpinchasi.perfectspouse

import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.exp

/**
 * Misheard on the Mac, with the phone's model under llama-server, on the
 * sentences it was tuned with (light mishearings, heavy garbling, everyday
 * tasks) and those kept aside: misheard-cases.tsv. Runs only with
 * MISHEARD_LLAMA (the server, e.g. http://localhost:8111) and MISHEARD_WORDS
 * (FrequencyWords' he_full.txt) set; prints each case and the score.
 */
class MisheardMacTest {
    private val names = "נועה יואב הדר טל רונית מיכל דנה תומר אמא אבא סבתא סבא".split(' ').toSet()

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

    @Test
    fun onTheMac() {
        val url = System.getenv("MISHEARD_LLAMA") ?: return
        val list = System.getenv("MISHEARD_WORDS") ?: return
        val words = Words(Words.parse(File(list).bufferedReader().lineSequence()), names)
        val server = Server(url)
        val only = System.getenv("MISHEARD_SETS")?.split(',')?.toSet()
        val rows = javaClass.classLoader!!.getResource("misheard-cases.tsv")!!.readText().lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }.filter { only == null || it[0] in only }
            .filter { r -> System.getenv("MISHEARD_ONLY")?.split('|')?.any { it in r[1] } ?: true }
        val score = linkedMapOf<String, MutableList<Boolean>>()
        val out = File(System.getenv("MISHEARD_OUT") ?: "build/misheard.txt").apply { parentFile?.mkdirs(); writeText("") }
        fun println(s: String) = out.appendText(s + "\n")
        for (r in rows) {
            val (set, heard, around, want) = r + List(4 - r.size) { "" }
            val steps = mutableListOf<String>()
            val got = Misheard.check(server, words, heard, if (around.isEmpty()) { t -> t } else { t -> around.replace("{}", t) }) { steps += it }
            val good = got.text == want.ifEmpty { null } || (set == "heavy" && got.text == null)
            score.getOrPut(set) { mutableListOf() } += good
            println("${if (good) "OK " else "BAD"} [$set] $heard -> ${got.text}  ${got.fixed}" + if (good) "" else "   (want ${want.ifEmpty { "left out" }})")
            if (!good || System.getenv("MISHEARD_STEPS") != null) steps.forEach { println("      $it") }
        }
        score.forEach { (k, v) -> println("$k: ${v.count { it }}/${v.size}") }
    }

    /** The call of 27.10.2026 (the S25), and the task its summary made: written again from what she said? */
    @Test
    fun theCall() {
        val url = System.getenv("MISHEARD_LLAMA") ?: return
        val list = System.getenv("MISHEARD_WORDS") ?: return
        val call = System.getenv("MISHEARD_CALL") ?: return
        val words = Words(Words.parse(File(list).bufferedReader().lineSequence()), names)
        val t = Transcript.fromJson(JSONObject(File(call).readText()))
        val said = Misheard.sentences(t, "תומר")
        val out = File(System.getenv("MISHEARD_OUT") ?: "build/misheard-call.txt").apply { parentFile?.mkdirs(); writeText("") }
        val day = java.time.LocalDate.of(2026, 10, 27)
        val today = day.atTime(9, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        for (item in listOf(
            ParsedTask("חיים שלי", "להספיק מה שנשאר מהאננה לקניון איילון", due = today, event = false),
            ParsedTask("חיים שלי", "לחסוך מהאננה", event = false),
            ParsedTask("", "לשבת עם חיים שלי", event = true),
        )) {
            val (fixed, trail) = Misheard.item(Server(url), words, item, said)
            val got = fixed?.let { f -> CallTasks.doer(Server(url), f, said)?.let { f.copy(who = it) } ?: f }
                ?.let { f -> CallTasks.undated(listOf(f), said, day).single() }
            out.appendText("[due: ${got?.due?.let { java.time.Instant.ofEpochMilli(it) } ?: "none"}] ")
            out.appendText("${item.who}: ${item.what}  ->  ${got?.let { "${it.who}: ${it.what}" } ?: "left out"}\n" + trail.joinToString("\n") + "\n\n")
        }
    }

    /** The S25's rewrites of 1–5.11.2026 that made wrong tasks (0.9.49): the item, the sentences the trail
     *  traced it to, and what must not come of it. Not written again from a sentence it only shares a word with. */
    @Test
    fun theS25Rewrites() {
        val url = System.getenv("MISHEARD_LLAMA") ?: return
        val list = System.getenv("MISHEARD_WORDS") ?: return
        val words = Words(Words.parse(File(list).bufferedReader().lineSequence()), names)
        val out = File(System.getenv("MISHEARD_OUT") ?: "build/misheard-s25.txt").apply { parentFile?.mkdirs() }
        fun said(who: String, s: String) = Misheard.Said(who, s, s)
        val cases = listOf(
            Triple(
                ParsedTask("אני", "לבדוק את הבעיות הקיימות בתוכנה"),
                listOf(said("תומר עקירב", "לא, אני רוצה לבדוק אותך, כי ראית פעם שעברה לך דברים כאלה."), said("אני", "תבדוק, אחי, אם עוד בעיות יש לי, תגיד לי, ננסה לחשוב על פתרונות.")),
                "בעל הטלפון",
            ),
            Triple(
                ParsedTask("תומר עקירב", "לסדר את ההפעלה מחדש של המערכת לאחר שהצד השני יספק את המידע"),
                listOf(
                    said("תומר עקירב", "טוב, בסדר."),
                    said("תומר עקירב", "קיצור, הוא כתב לי מאה אחוז ישלם, מפעיל מטעם, אני עושה הפעלה מחדש, מה אתה צריך?"),
                    said("תומר עקירב", "עכשיו הוא התקין איזה תיקון, גם לא יודע לקפוץ לתיקון האחרון, חשב שזה, לא, אתה יודע, הראשון, השני, השלישי."),
                ),
                "להמשיך בשיחה",
            ),
            Triple(ParsedTask("תומר", "להכין פיצה טהרה"), listOf(said("עופריקי", "אני יודעת שאתה מכין פיצה טהרה.")), "בעל הטלפון"),
        )
        for ((item, sentences, bad) in cases) {
            val (fixed, trail) = Misheard.item(Server(url), words, item, sentences)
            val got = fixed?.let { "${it.who}: ${it.what}" } ?: "left out"
            out.appendText("${if (bad in got) "BAD" else "OK "} ${item.who}: ${item.what}  ->  $got\n" + trail.joinToString("\n") + "\n\n")
        }
    }
}
