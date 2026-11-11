package io.github.tpinchasi.perfectspouse

import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.exp

/**
 * Wanted on the Mac's Gemma (temperature 0, as on the phone), with
 * WANTED_LLAMA (the server, e.g. http://localhost:8111) set. Cases: the
 * kinds' own words (Kinds) and words a user would write, with events and
 * tasks that fit them and that don't. Each case, its P("כן") and verdict to
 * WANTED_OUT (build/wanted.txt).
 */
class WantedMacTest {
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

    private data class Case(val wanted: String, val t: ParsedTask, val keep: Boolean, val with: String = "")

    private fun ev(what: String) = ParsedTask("", what, 1L, event = true)
    private fun mine(what: String) = ParsedTask("אני", what, null)
    private fun of(who: String, what: String) = ParsedTask(who, what, null)

    private val parentsEvents = "ביקורים, תורים לרופא ואירועים משפחתיים"
    private val parentsTasks = "במה צריך לעזור, בריאות וסידורים"
    private val childEvents = "בית ספר, חוגים, הסעות ואירועים"
    private val childTasks = "מה שצריך לקנות, לשלם, לחתום, להביא או להסיע"
    private val work = "פגישות ודדליינים"
    private val workTasks = "משימות שביקשו ממני ודדליינים"
    private val classEvents = "אירועים, טיולים ושינויים במערכת"
    private val classTasks = "תשלומים, טפסים לחתום וציוד להביא"
    private val building = "תשלומים ומה שמבקשים מכל דייר"
    private val buy = "רק מה שביקשו ממני לקנות"
    private val money = "רק כסף שאני צריך לשלם או להחזיר"

    private val cases = listOf(
        Case(parentsEvents, ev("תור לרופא עיניים של אמא"), true, "אמא שלי"),
        Case(parentsEvents, ev("ארוחת שישי אצל ההורים"), true, "אמא שלי"),
        Case(parentsEvents, ev("בר מצווה של נדב"), true, "אמא שלי"),
        Case(parentsEvents, ev("מבצע בסופר עד יום חמישי"), false, "אמא שלי"),
        Case(parentsEvents, ev("הרצאה בזום על השקעות"), false, "אמא שלי"),
        Case(parentsTasks, mine("לאסוף את אמא מהבדיקה"), true, "אמא שלי"),
        Case(parentsTasks, mine("לקנות לאבא תרופות"), true, "אמא שלי"),
        Case(parentsTasks, mine("לתקן לאמא את הטלוויזיה"), true, "אמא שלי"),
        Case(parentsTasks, of("אמא", "לקבוע תור לקוסמטיקאית"), false, "אמא שלי"),
        Case(childEvents, ev("אסיפת הורים"), true, "הבת שלי"),
        Case(childEvents, ev("אימון כדורסל"), true, "הבת שלי"),
        Case(childEvents, ev("מסיבת יום הולדת של חבר מהכיתה"), true, "הבת שלי"),
        Case(childEvents, ev("השקה של מוצר חדש בעבודה"), false, "הבת שלי"),
        Case(childTasks, mine("לחתום על אישור לטיול"), true, "הבת שלי"),
        Case(childTasks, mine("להסיע את נועה לחוג"), true, "הבת שלי"),
        Case(childTasks, mine("לקנות מחברות"), true, "הבת שלי"),
        Case(childTasks, mine("לראות את הסרט שנועה המליצה עליו"), false, "הבת שלי"),
        Case(work, ev("פגישת צוות ביום שני"), true, "מישהו מהעבודה"),
        Case(work, ev("הגשת הדוח הרבעוני"), true, "מישהו מהעבודה"),
        Case(work, ev("יום הולדת לבן של דני"), false, "מישהו מהעבודה"),
        Case(workTasks, mine("לשלוח לדני את המצגת"), true, "מישהו מהעבודה"),
        Case(workTasks, mine("לעדכן את הלקוח עד מחר"), true, "מישהו מהעבודה"),
        Case(workTasks, of("דני", "להזמין חדר ישיבות"), false, "מישהו מהעבודה"),
        Case(workTasks, mine("לקנות מתנה לחתונה של רונית"), false, "מישהו מהעבודה"),
        Case(classEvents, ev("טיול שנתי"), true, "קבוצת ההורים של הכיתה"),
        Case(classEvents, ev("יום קצר ביום שישי"), true, "קבוצת ההורים של הכיתה"),
        Case(classEvents, ev("מסיבת חנוכה"), true, "קבוצת ההורים של הכיתה"),
        Case(classEvents, ev("מכירה של ספרי קריאה משומשים"), false, "קבוצת ההורים של הכיתה"),
        Case(classTasks, mine("לשלם 50 ש״ח לוועד"), true, "קבוצת ההורים של הכיתה"),
        Case(classTasks, of(Chats.EVERYONE, "להביא כובע לטיול"), true, "קבוצת ההורים של הכיתה"),
        Case(classTasks, mine("לחתום על טופס הצהרת בריאות"), true, "קבוצת ההורים של הכיתה"),
        Case(classTasks, of("רונית", "לארגן את מתנת סוף השנה"), false, "קבוצת ההורים של הכיתה"),
        Case(building, of(Chats.EVERYONE, "לפנות את המחסן עד שישי"), true, "קבוצת השכנים בבניין"),
        Case(building, mine("לשלם ועד בית"), true, "קבוצת השכנים בבניין"),
        Case(building, of("יוסי", "להחליף נורה בלובי"), false, "קבוצת השכנים בבניין"),
        Case(buy, mine("לקנות חלב"), true),
        Case(buy, mine("לקנות מתנה לרונית"), true),
        Case(buy, mine("לתקן את הברז"), false),
        Case(buy, mine("להתקשר לאינסטלטור"), false),
        Case(money, mine("להחזיר לדני 200 ש״ח"), true),
        Case(money, mine("לשלם על הכרטיסים"), true),
        Case(money, mine("לשלוח לדני את התמונות"), false),
    )

    @Test
    fun onTheMac() {
        val url = System.getenv("WANTED_LLAMA") ?: return
        val out = File(System.getenv("WANTED_OUT") ?: "build/wanted.txt").apply { parentFile?.mkdirs(); writeText("") }
        val a = Server(url)
        var kept = 0; var dropped = 0; var reviewWanted = 0; var lostWanted = 0; var keptUnwanted = 0; var reviewUnwanted = 0
        for (c in cases) {
            val p = a.yes("אתה עוזר לבעל הטלפון לשמור רק את מה שהוא רוצה מתוך מה שנכתב אוטומטית מהשיחות וההודעות שלו.", Wanted.question(c.t, c.wanted, "תומר", c.with))
            val v = Wanted.verdict(p)
            out.appendText("%s %.2f %-6s «%s» ← «%s»\n".format(if (c.keep) "WANT" else "NOT ", p, v, c.t.what, c.wanted))
            when {
                c.keep && v == RealTask.Verdict.KEEP -> kept++
                c.keep && v == RealTask.Verdict.REVIEW -> reviewWanted++
                c.keep -> lostWanted++
                v == RealTask.Verdict.OUT -> dropped++
                v == RealTask.Verdict.REVIEW -> reviewUnwanted++
                else -> keptUnwanted++
            }
        }
        out.appendText("\nwanted: $kept kept, $reviewWanted to review, $lostWanted LOST\nnot wanted: $dropped out, $reviewUnwanted to review, $keptUnwanted kept\n")
    }
}
