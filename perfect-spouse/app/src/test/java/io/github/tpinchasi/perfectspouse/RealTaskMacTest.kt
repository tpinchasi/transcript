package io.github.tpinchasi.perfectspouse

import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.exp

/**
 * RealTask on the Mac's Gemma (temperature 0, as on the phone), with
 * REAL_LLAMA (the server, e.g. http://localhost:8111) set. Cases: what got
 * through on the S25 (1–10.11.2026; their words as made, their sources as
 * the trail or the chat's export has them, or, marked "like", written like
 * them), and real requests and promises that must stay. Each case, its
 * P("כן") and verdict to REAL_OUT (build/real-task.txt).
 */
class RealTaskMacTest {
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

    /** What it came from, the task, and whether it's one to keep. */
    private data class Case(val lines: List<String>, val what: String, val keep: Boolean)

    private val cases = listOf(
        // ---- Got through on the S25 ----
        Case(listOf("אני: ראית סנדיסק? 880", "תומר עקירב: וואו מטורף"), "לשלוח את הסנדיסק לתומר", false),
        // like: the newsletter's words aren't kept.
        Case(listOf("Claude Team: יש לך 3 כרטיסי אורח לשתף עם חברים, שינסו את Claude Pro שבוע בחינם"), "לשתף 3 כרטיסי אורח ל-Claude", false),
        // like: her message isn't kept.
        Case(listOf("חיים שלי: לזוזו אל תשתמש בחלב רגיל, רק בחלב סויה"), "לא להשתמש בחלב רגיל", false),
        Case(listOf("חיים שלי: מתי זה צריך להיות?"), "לדעת מתי צריך להיות משהו", false),
        Case(listOf("חיים שלי: תעשה לי את הפעולה עם הסיסמה"), "לקלוד (הפעולה שדורשת את הסיסמה)", false),
        Case(listOf("תומר עקירב: טוב, בסדר."), "להמשיך בשיחה", false),
        Case(listOf("עופריקי: אני יודעת שאתה מכין פיצה טהרה."), "להכין פיצה טעימה", false),
        // ---- Like them ----
        Case(listOf("אני: אני מכין עכשיו את הפסטה, תגיד לילדים לבוא"), "להכין פסטה", false),
        Case(listOf("סופר השכונה: מבצע! 20% הנחה על כל המזרנים עד סוף החודש"), "לקנות מזרן בהנחה", false),
        Case(listOf("דנה: אל תיתן לילדים ממתקים לפני האוכל"), "לא לתת לילדים ממתקים לפני האוכל", false),
        Case(listOf("דנה: הגעתי הביתה", "אני: יופי"), "להגיע הביתה", false),
        Case(listOf("אני: שלחתי לך את הקובץ", "דנה: קיבלתי תודה"), "לשלוח לדנה את הקובץ", false),
        // ---- Real ones, the export of 1–7.11 ----
        Case(listOf("אני: סיימתי את ההתקנה לטל, אבל משהו קרה לחיבור לשרת אחרי שביימתי. אני לא מצליח להגיע אליו", "אני: נראה מחר מה הסיפור"), "לבדוק את החיבור לשרת של טל", true),
        Case(listOf("אני: אבל אני תיכף אצטרך לתת לך תג שאתה צריך להוסיף לheader", "תומר עקירב: טוב"), "לתת לתומר עקירב את התג להוספה ל-header", true),
        Case(listOf("תומר עקירב: נו יופי אמרנו 850 נכנסים לא ?", "אני: טוב, תגיד לי מתי"), "לקנות מניות סנדיסק כשתומר עקירב יגיד", true),
        // ---- Real ones, like the S25's ----
        Case(listOf("חיים שלי: תביא קינואה לבנה בדרך"), "להביא קינואה לבנה", true),
        Case(listOf("חיים שלי: תבדוק אם יש תור לזוהר בבריאות איכילוב"), "לבדוק אם יש תור לזוהר בבריאות איכילוב", true),
        Case(listOf("חיים שלי: צריך לשלם לקרן על 4 פגישות"), "לשלם לקרן עבור 4 פגישות", true),
        Case(listOf("חיים שלי: תוריד את הקבלה מספר 1076 מקרן זיגר ותשלח לי"), "להוריד את הקבלה מספר 1076 מקרן זיגר", true),
        Case(listOf("אני: אני אשלח לך את הקובץ מחר בבוקר"), "לשלוח לדנה את הקובץ", true),
        Case(listOf("אני: אבדוק את זה בערב ואחזור אליך"), "לבדוק את זה ולחזור לדנה", true),
        Case(listOf("ועד ההורים: נא להעביר 50 ש״ח לוועד עד יום חמישי"), "להעביר 50 ש״ח לוועד", true),
        Case(listOf("המורה דנה: נא לאשר הגעה לאסיפה עד מחר בערב"), "לאשר הגעה לאסיפה", true),
        Case(listOf("זוזו: תקבע לי תור לתזונאית"), "תור לתזונאית", true),
        Case(listOf("דנה: תוכל לאסוף את נועה מהחוג בחמש?"), "לאסוף את נועה מהחוג", true),
        Case(listOf("דנה: תשלם את חשבון החשמל עד יום ראשון"), "לשלם את חשבון החשמל", true),
        Case(listOf("דנה: מתי אתה יכול לתקן את הברז?"), "לתקן את הברז", true),
        Case(listOf("דנה: כל יום שלישי תוציא את הפח"), "להוציא את הפח", true),
        Case(listOf("דנה: אל תשכח לא לחנות בחניה של השכן מחר, הוא חוזר"), "לא לחנות בחניה של השכן מחר", true),
        Case(listOf("דנה: אל תשכח לכבות את הדוד"), "לכבות את הדוד", true),
        Case(listOf("כלל ביטוח: נשלח אליך מסמך חדש. ניתן לצפות בו בתיבת הדואר האישית באתר"), "לבדוק את המסמך החדש בתיבת הדואר האישית באתר כלל ביטוח", true),
    )

    /** Held out (not used to set the thresholds): MessageTasksMacTest's and OverEagerMacTest's requests. */
    private val heldOut = listOf(
        "אל תשכח לקנות חלב בדרך הביתה" to "לקנות חלב", "תוריד את הזבל כשאתה יוצא" to "להוריד את הזבל",
        "תבדוק אם הגיע הדואר" to "לבדוק אם הגיע הדואר", "אני מכינה ארוחת ערב, תביא יין" to "להביא יין",
        "[הודעה קולית] תעשה לי טובה, תתקשר לאינסטלטור מחר בבוקר" to "להתקשר לאינסטלטור",
        "אפשר שתזמין שולחן למסעדה לשבת?" to "להזמין שולחן למסעדה", "קנית כבר את הכרטיסים להופעה? תקנה היום" to "לקנות כרטיסים להופעה",
        "תוכל לבדוק אם הבריכה פתוחה מחר?" to "לבדוק אם הבריכה פתוחה מחר", "תשלח לי את המספר של האינסטלטור" to "לשלוח לה את המספר של האינסטלטור",
        "אפשר שתתקשר לגן לשאול מתי האסיפה?" to "להתקשר לגן לשאול מתי האסיפה", "יש לך זמן מחר להסיע את נועה לחוג?" to "להסיע את נועה לחוג מחר",
        "תכין גחנון היום בארבע" to "להכין גחנון", "אני צריכה שתוריד את הזבל" to "להוריד את הזבל",
        "מחר להביא בגדים לבנים לטקס" to "להביא בגדים לבנים לטקס", "תזכורת: להחזיר את הספרים לספרייה עד יום ראשון" to "להחזיר את הספרים לספרייה",
        "צריך לחתום על טופס האישור לטיול ולהחזיר אותו למורה" to "לחתום על טופס האישור לטיול",
        "כל אחד מביא משהו למסיבה, נא להירשם בטבלה" to "להירשם בטבלה למסיבה", "תומר, תביא בבקשה את הרמקול למסיבה מחר" to "להביא את הרמקול למסיבה",
        "תומר, אתה יכול לשלוח לי את הטופס החתום עד מחר?" to "לשלוח למורה את הטופס החתום", "צריך לחדש את הדרכון של נועה לפני הטיסה" to "לחדש את הדרכון של נועה",
    ).map { (said, what) -> Case(listOf("דנה: $said"), what, true) }

    @Test
    fun heldOutOnTheMac() {
        val url = System.getenv("REAL_LLAMA") ?: return
        val server = Server(url)
        val out = File(System.getenv("REAL_OUT") ?: "build/real-task.txt").apply { parentFile?.mkdirs() }
        fun f(x: Float) = "%.2f".format(x)
        var kept = 0
        for (c in heldOut) {
            val p = RealTask.ask(server, c.what, c.lines)
            val v = RealTask.verdict(p)
            if (v == RealTask.Verdict.KEEP) kept++
            out.appendText("held out ${if (v == RealTask.Verdict.KEEP) "OK " else "BAD"} later ${f(p.later)} clear ${f(p.clear)} once ${f(p.once)} → $v  «${c.what}»\n")
        }
        out.appendText("held out, kept: $kept/${heldOut.size}\n")
    }

    @Test
    fun onTheMac() {
        val url = System.getenv("REAL_LLAMA") ?: return
        val server = Server(url)
        val out = File(System.getenv("REAL_OUT") ?: "build/real-task.txt").apply { parentFile?.mkdirs() }
        val got = cases.map { c -> c to RealTask.ask(server, c.what, c.lines) }
        for ((c, p) in got) {
            val v = RealTask.verdict(p)
            val ok = if (c.keep) v == RealTask.Verdict.KEEP else v != RealTask.Verdict.KEEP
            fun f(x: Float) = "%.2f".format(x)
            out.appendText("${if (ok) "OK " else "BAD"} ${if (c.keep) "keep" else "drop"} later ${f(p.later)} clear ${f(p.clear)} once ${f(p.once)} → $v  «${c.what}»  ← ${c.lines.joinToString(" / ")}\n")
        }
        val keep = got.filter { it.first.keep }
        val drop = got.filter { !it.first.keep }
        out.appendText(
            "\nkept of the real ones: ${keep.count { RealTask.verdict(it.second) == RealTask.Verdict.KEEP }}/${keep.size}" +
                " (to review: ${keep.count { RealTask.verdict(it.second) == RealTask.Verdict.REVIEW }})" +
                "\nnot kept of the wrong ones: ${drop.count { RealTask.verdict(it.second) != RealTask.Verdict.KEEP }}/${drop.size}" +
                " (left out: ${drop.count { RealTask.verdict(it.second) == RealTask.Verdict.OUT }})\n",
        )
    }
}
