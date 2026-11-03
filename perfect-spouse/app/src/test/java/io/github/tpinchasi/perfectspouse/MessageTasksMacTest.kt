package io.github.tpinchasi.perfectspouse

import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.exp

/**
 * MessageTasks.doerWith on the Mac's Gemma (as on the phone, temperature 0),
 * with MESSAGES_LLAMA (the server, e.g. http://localhost:8111) set: a task
 * the summary made the writer's, in a chat with them alone — theirs, or
 * asked of the owner? Writes each case to MESSAGES_OUT
 * (build/message-tasks.txt).
 */
class MessageTasksMacTest {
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

        /** As on the phone: P("כן") of the first token. */
        override fun yes(system: String, user: String): Float {
            val top = post(system, user, 2, true).getJSONObject("logprobs").getJSONArray("content").getJSONObject(0).getJSONArray("top_logprobs")
            return (0 until top.length()).map { top.getJSONObject(it) }
                .filter { it.getString("token").trim().startsWith("כן") }.sumOf { exp(it.getDouble("logprob")) }.toFloat()
        }
    }

    /** Their message; the task; true if it's the owner's. */
    private val cases = listOf(
        Triple("תכין גחנון היום בארבע", "להכין גחנון", true),
        Triple("אל תשכח לקנות חלב בדרך הביתה", "לקנות חלב", true),
        Triple("תוכל לאסוף את נועה מהחוג בחמש?", "לאסוף את נועה מהחוג", true),
        Triple("תוריד את הזבל כשאתה יוצא", "להוריד את הזבל", true),
        Triple("תשלם את חשבון החשמל עד יום ראשון", "לשלם את חשבון החשמל", true),
        Triple("תבדוק אם הגיע הדואר", "לבדוק אם הגיע הדואר", true),
        Triple("אני מכינה ארוחת ערב, תביא יין", "להביא יין", true),
        Triple("[הודעה קולית] תעשה לי טובה, תתקשר לאינסטלטור מחר בבוקר", "להתקשר לאינסטלטור", true),
        Triple("אני אאסוף את הילדים היום", "לאסוף את הילדים", false),
        Triple("אני צריכה לקבוע תור לרופא שיניים", "לקבוע תור לרופא שיניים", false),
        Triple("אני אקנה מתנה לדנה מחר", "לקנות מתנה לדנה", false),
        Triple("אני אדבר עם המורה מחר", "לדבר עם המורה", false),
        Triple("מחר אני לוקחת את האוטו למוסך", "לקחת את האוטו למוסך", false),
        Triple("אני מכינה ארוחת ערב, תביא יין", "להכין ארוחת ערב", false),
        Triple("אפשר שתזמין שולחן למסעדה לשבת?", "להזמין שולחן למסעדה", true),
        Triple("קנית כבר את הכרטיסים להופעה? תקנה היום", "לקנות כרטיסים להופעה", true),
        Triple("אני חייבת לסיים את הדוח עד מחר", "לסיים את הדוח", false),
        Triple("אני אתקשר לאמא שלך בערב", "להתקשר לאמא שלו", false),
    )

    @Test
    fun onTheMac() {
        val url = System.getenv("MESSAGES_LLAMA") ?: return
        val server = Server(url)
        val out = File(System.getenv("MESSAGES_OUT") ?: "build/message-tasks.txt").apply { parentFile?.mkdirs(); writeText("") }
        var good = 0
        var all = 0
        // Her contact's name as on the phone ("שלי" in it), and a plain one.
        for (name in listOf("חיים שלי", "עינת")) for ((said, what, mine) in cases) {
            val t = ParsedTask(name, what, sources = listOf("$name: $said"))
            val got = MessageTasks.doerWith(server, t, name, "תומר") == "אני"
            all++
            if (got == mine) good++
            out.appendText("${if (got == mine) "OK " else "BAD"} $name: «$said» → $what: ${if (got) "the owner's" else "theirs"}\n")
        }
        out.appendText("$good/$all\n")

        // The user's, from their messages alone: to do, or only to answer (toDo)?
        val toDo = listOf(
            "תכין גחנון היום בארבע" to "להכין גחנון", "אל תשכח לקנות חלב בדרך הביתה" to "לקנות חלב",
            "תוכל לאסוף את נועה מהחוג בחמש?" to "לאסוף את נועה מהחוג", "תוריד את הזבל כשאתה יוצא" to "להוריד את הזבל",
            "תשלם את חשבון החשמל עד יום ראשון" to "לשלם את חשבון החשמל", "תבדוק אם הגיע הדואר" to "לבדוק אם הגיע הדואר",
            "אני מכינה ארוחת ערב, תביא יין" to "להביא יין", "[הודעה קולית] תעשה לי טובה, תתקשר לאינסטלטור מחר בבוקר" to "להתקשר לאינסטלטור",
            "אפשר שתזמין שולחן למסעדה לשבת?" to "להזמין שולחן למסעדה", "קנית כבר את הכרטיסים להופעה? תקנה היום" to "לקנות כרטיסים להופעה",
            "תוכל לבדוק אם הבריכה פתוחה מחר?" to "לבדוק אם הבריכה פתוחה מחר", "תשלח לי את המספר של האינסטלטור" to "לשלוח לה את המספר של האינסטלטור",
            "אפשר שתתקשר לגן לשאול מתי האסיפה?" to "להתקשר לגן לשאול מתי האסיפה", "מתי אתה יכול לתקן את הברז?" to "לתקן את הברז",
            "יש לך זמן מחר להסיע את נועה לחוג?" to "להסיע את נועה לחוג מחר", "אני צריכה שתוריד את הזבל" to "להוריד את הזבל",
        ).map { Triple(it.first, it.second, true) } + listOf(
            "מה הכוונה השיעור השני שם? איפה?" to "להבין את הכוונה של השיעור השני ואיפה הוא מתקיים",
            "לא העפרון הכי מפורט" to "להבין את המידע המפורט יותר על העפרון",
            "מה הכוונה השיעור השני שם? איפה?" to "להסביר לבובי מה הכוונה בשיעור השני",
            "לא העפרון הכי מפורט" to "לקבל את הפרטים המפורטים של השיעור",
            "איפה שמת את המפתחות?" to "להגיד לה איפה המפתחות", "מתי אתה חוזר היום?" to "לענות לה מתי אני חוזר",
            "איך היה בעבודה?" to "לספר לה איך היה בעבודה", "מה אתה רוצה לאכול בערב?" to "להחליט מה לאכול בערב",
            "הגשנו עד כה 4 מתוך 12" to "לבדוק את מספר ההגשות", "זה יהיה 8 מתוך 12" to "להגיע ל-8 מתוך 12 הגשות",
            "ראית את הסרט החדש?" to "לראות את הסרט החדש", "מה שלומך?" to "לענות לה מה שלומי",
        ).map { Triple(it.first, it.second, false) }
        var right = 0
        var asked = 0
        for (name in listOf("בובי", "חיים שלי")) for ((said, what, keep) in toDo) {
            val got = MessageTasks.toDo(server, ParsedTask("אני", what, sources = listOf("$name: $said")), "תומר") == true
            asked++
            if (got == keep) right++
            out.appendText("${if (got == keep) "OK " else "BAD"} $name: «$said» → $what: ${if (got) "to do" else "left out"}\n")
        }
        out.appendText("to do: $right/$asked\n")
    }
}
