package io.github.tpinchasi.perfectspouse

import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.exp

/**
 * The checks against over-eager tasks and events (a beta tester, 0.9.35:
 * "most calls and messages should produce no new task or event"), on the
 * Mac's Gemma at temperature 0, with EAGER_LLAMA (the server, e.g.
 * http://localhost:8111) set: CallTasks.real, MessageTasks.toDoInGroup and
 * MessageTasks.attended. Each case and its P("כן") go to EAGER_OUT
 * (build/over-eager.txt).
 */
class OverEagerMacTest {
    private class Server(private val url: String) : Misheard.Asker {
        var last = -1f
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
            last = (0 until top.length()).map { top.getJSONObject(it) }
                .filter { it.getString("token").trim().startsWith("כן") }.sumOf { exp(it.getDouble("logprob")) }.toFloat()
            return last
        }
    }

    /** A call: who said what, in turn ("אני": the owner). */
    private fun call(vararg lines: Pair<String, String>) = lines.map { (who, s) -> Misheard.Said(who, s, s) }

    private class Case(val said: List<Misheard.Said>, val item: ParsedTask, val real: Boolean)

    private val d = "דנה"
    private fun task(what: String) = ParsedTask("אני", what)
    private fun event(what: String) = ParsedTask("", what, due = 1L, event = true)

    private val calls = listOf(
        // Asked, or promised: real.
        Case(call(d to "תוכל לאסוף את הילדים היום מהגן?", d to "אני נתקעת בעבודה עד מאוחר.", "אני" to "כן, אין בעיה."), task("לאסוף את הילדים מהגן"), true),
        Case(call(d to "אל תשכח להתקשר לאינסטלטור.", d to "הברז עדיין מטפטף."), task("להתקשר לאינסטלטור בגלל הברז המטפטף"), true),
        Case(call(d to "מה עם המסמכים לרואה החשבון?", "אני" to "אני אשלח לך אותם עד מחר."), task("לשלוח לדנה את המסמכים לרואה החשבון"), true),
        Case(call(d to "תביא בבקשה לחם וחלב בדרך הביתה.", "אני" to "טוב."), task("לקנות לחם וחלב"), true),
        Case(call(d to "הילד כבר שבוע משתעל.", "אני" to "אז אני אקבע לו תור לרופא לשבוע הבא."), task("לקבוע תור לרופא לילד"), true),
        Case(call(d to "צריך לחדש את הביטוח של האוטו עד סוף החודש, תטפל בזה?", "אני" to "כן, אני אטפל."), task("לחדש את ביטוח הרכב עד סוף החודש"), true),
        Case(call(d to "תעביר לי את המספר של החשמלאי כשתוכל."), task("להעביר לדנה את המספר של החשמלאי"), true),
        Case(call("אני" to "אני אדבר עם המורה מחר ואעדכן אותך.", d to "מעולה."), task("לדבר עם המורה ולעדכן את דנה"), true),
        Case(call(d to "אמא שלך ביקשה שתחזור אליה היום.", "אני" to "בסדר, אתקשר אליה בערב."), task("להתקשר לאמא בערב"), true),
        Case(call(d to "יש לך זמן להעביר את הכסף לוועד הבית?", "אני" to "כן, אעשה את זה היום."), task("להעביר את הכסף לוועד הבית"), true),
        // Talked about: not.
        Case(call("אני" to "אתמול הייתי בסופר וקניתי לחם.", d to "יופי."), task("לקנות לחם"), false),
        Case(call(d to "אני חושבת לצבוע את הסלון מתישהו.", "אני" to "נראה."), task("לצבוע את הסלון"), false),
        Case(call(d to "ראית את הסדרה החדשה?", d to "היא ממש טובה."), task("לראות את הסדרה החדשה"), false),
        Case(call("אני" to "הייתי צריך להתקשר לאמא שלך, אבל כבר דיברנו בבוקר."), task("להתקשר לאמא של דנה"), false),
        Case(call(d to "המחירים בסופר עלו נורא.", "אני" to "כן, שמתי לב."), task("לבדוק את המחירים בסופר"), false),
        Case(call("אני" to "אולי פעם ניסע לאיטליה.", d to "הלוואי."), task("לתכנן נסיעה לאיטליה"), false),
        Case(call(d to "הבוס שלי ביקש ממני להכין מצגת עד יום חמישי.", "אני" to "בהצלחה."), task("להכין מצגת עד יום חמישי"), false),
        Case(call(d to "השכנים שיפצו את המטבח.", d to "יצא מהמם."), task("לשפץ את המטבח"), false),
        Case(call("אני" to "כבר שילמתי את החשבון אתמול.", d to "תודה."), task("לשלם את החשבון"), false),
        Case(call(d to "איך הייתה הפגישה?", "אני" to "הייתה בסדר, סגרנו את הפרויקט."), task("לספר לדנה איך הייתה הפגישה"), false),
        Case(call(d to "קראתי שיש מבצע על מזגנים.", "אני" to "מעניין."), task("לבדוק את המבצע על מזגנים"), false),
        Case(call(d to "אחותי עוברת דירה בשבוע הבא.", "אני" to "וואו, לאן?"), task("לעזור לאחות של דנה לעבור דירה"), false),
        // Events: theirs or the household's, to come — real; told of — not.
        Case(call(d to "נפגשים ביום חמישי בשמונה אצל ההורים שלי.", "אני" to "סגור."), event("ארוחה אצל ההורים של דנה"), true),
        Case(call(d to "יש לנו תור לרופא ילדים מחר בעשר.", "אני" to "אני אבוא איתכם."), event("תור לרופא ילדים"), true),
        Case(call(d to "החתונה של אחי ב-20 לחודש, אתם מוזמנים."), event("החתונה של אח של דנה"), true),
        Case(call(d to "יש לי ישיבה עם הבוס מחר בתשע, אז אני לא יכולה לקחת את הילדים."), event("ישיבה של דנה עם הבוס"), false),
        Case(call(d to "אסיפת ההורים של נועה ביום שלישי ב-19:00.", "אני" to "אני אגיע."), event("אסיפת הורים של נועה"), true),
        Case(call(d to "הייתי אתמול בחתונה של חברה מהעבודה.", d to "היה שמח."), event("חתונה של חברה מהעבודה של דנה"), false),
        Case(call(d to "אחותי טסה לתאילנד בשבוע הבא.", "אני" to "כיף לה."), event("טיסה של אחות של דנה לתאילנד"), false),
        Case(call("אני" to "המשחק של מכבי בשבת יהיה מעניין.", d to "אתה הולך?", "אני" to "לא, אני אראה בטלוויזיה."), event("משחק של מכבי"), false),
        Case(call(d to "השכנה סיפרה שיש לה ניתוח ביום ראשון.", "אני" to "שתהיה בריאה."), event("ניתוח של השכנה"), false),
        Case(call(d to "בשבוע שעבר היינו בהופעה של עומר אדם.", d to "היה מדהים."), event("הופעה של עומר אדם"), false),
        // The other's own afternoons, said in passing (S25, a call of 5.11 with תומר עקירב: "פגישה משפחתית עם הילדים").
        // A known miss: "נצא" ("we'll go out") reads as taking the user in, 0.55 (0.39 with the phone's lines),
        // above the wedding they're invited to (0.48): no bar parts them. That one was over already (Over).
        Case(call(d to "בסדר.", d to "אז אני אשלח לו היום, רביעי חמישי עם הילדים אחר הצהריים, נצא עם הילדים.", "אני" to "מה אתה צריך?"), event("פגישה משפחתית עם הילדים"), false),
        Case(call(d to "בימי שני אני עם הילדים אחר הצהריים, אז רק בבוקר.", "אני" to "אוקיי."), event("אחר צהריים עם הילדים"), false),
    )

    private val g = "הורי כיתה ג׳2"
    /** A group message; the task the summary made the user's or everyone's; real. */
    private val groupTasks = listOf(
        Triple("ועד ההורים" to "נא להעביר 50 ש״ח לוועד עד יום חמישי", "להעביר 50 ש״ח לוועד", true),
        Triple("המורה דנה" to "מחר להביא בגדים לבנים לטקס", "להביא בגדים לבנים לטקס", true),
        Triple("המורה דנה" to "נא לאשר הגעה לאסיפה עד מחר בערב", "לאשר הגעה לאסיפה", true),
        Triple("הספרנית" to "תזכורת: להחזיר את הספרים לספרייה עד יום ראשון", "להחזיר את הספרים לספרייה", true),
        Triple("המורה דנה" to "צריך לחתום על טופס האישור לטיול ולהחזיר אותו למורה", "לחתום על טופס האישור לטיול", true),
        Triple("ועד ההורים" to "כל אחד מביא משהו למסיבה, נא להירשם בטבלה", "להירשם בטבלה למסיבה", true),
        Triple("אמא של יואב" to "תודה לכל מי שעזר בהסעות!", "לעזור בהסעות", false),
        Triple("אמא של יואב" to "מישהו ראה את הכובע של יואב?", "לחפש את הכובע של יואב", false),
        Triple("אבא של נועם" to "התמונות מהטיול מהממות", "לראות את התמונות מהטיול", false),
        Triple("אבא של נועם" to "מי שרוצה יכול להצטרף לריצה בשבת בבוקר בפארק", "להצטרף לריצה בשבת", false),
        Triple("אמא של מאיה" to "יש למישהו המלצה על חוג שחייה?", "להמליץ על חוג שחייה", false),
        Triple("אמא של מאיה" to "מזל טוב לנועה ליום ההולדת!", "לברך את נועה ליום ההולדת", false),
        Triple("אבא של נועם" to "המשחק אתמול היה מטורף", "לראות את המשחק", false),
        Triple("אמא של יואב" to "מישהו יכול להקפיץ את יואב מחר? אני תקועה", "להקפיץ את יואב מחר", false),
    )

    /** Messages that name the user (תומר): asked of them, or not. */
    private val named = listOf(
        Triple("ועד ההורים" to "תומר, תביא בבקשה את הרמקול למסיבה מחר", "להביא את הרמקול למסיבה", true),
        Triple("אמא של יואב" to "תומר, תודה רבה על ההסעה אתמול!", "להסיע את יואב", false),
        Triple("המורה דנה" to "תומר, אתה יכול לשלוח לי את הטופס החתום עד מחר?", "לשלוח למורה את הטופס החתום", true),
    )

    /** An event in a message; one-to-one (the sender's name) or a group; real. */
    private val events = listOf(
        Triple("המורה דנה" to "ביום שישי בעשר מסיבת סוף שנה בגן, כולם מוזמנים", "מסיבת סוף שנה בגן" to true, true),
        Triple("ועד ההורים" to "אסיפת הורים ביום שלישי ב-19:00 בכיתה", "אסיפת הורים" to true, true),
        Triple("המורה דנה" to "הטיול השנתי יהיה ביום חמישי, יוצאים ב-8:00", "טיול שנתי" to true, true),
        Triple("אמא של יואב" to "אני טסה לאילת בסופ״ש, מישהו צריך משהו?", "טיסה לאילת" to true, false),
        Triple("אבא של נועם" to "אתמול היה המשחק של הבן שלי, ניצחו!", "משחק של הבן של אבא של נועם" to true, false),
        Triple("אמא של מאיה" to "יש לי ניתוח ביום שני, אז לא אהיה זמינה השבוע", "ניתוח של אמא של מאיה" to true, false),
        Triple("אמא של מאיה" to "החתונה של אחותי בשבוע הבא, אז אני לא בהסעות", "חתונה של אחות של אמא של מאיה" to true, false),
        Triple("דנה" to "יש לי ישיבה עם הבוס מחר בתשע", "ישיבה של דנה עם הבוס" to false, false),
        Triple("דנה" to "יש הופעה של שלמה ארצי בשבת, אבל אני לא הולכת", "הופעה של שלמה ארצי" to false, false),
        Triple("דנה" to "קבעתי לנו תור לרופא שיניים ביום שני ב-16:00", "תור לרופא שיניים" to false, true),
        Triple("דנה" to "אמא שלי עושה ארוחת חג ביום שישי, אנחנו מוזמנים", "ארוחת חג אצל אמא של דנה" to false, true),
        Triple("דנה" to "אתמול הייתה הפגישה עם המורה, היה בסדר", "פגישה עם המורה" to false, false),
        Triple("דנה" to "ביום שישי ארוחת ערב אצל ההורים שלי, תגיד לילדים", "ארוחת ערב אצל ההורים של דנה" to false, true),
        Triple("דנה" to "אחותי טסה לתאילנד בשבוע הבא", "טיסה של אחות של דנה לתאילנד" to false, false),
        Triple("דנה" to "שמעתי שיש הופעה של עומר אדם בפארק הירקון בקיץ", "הופעה של עומר אדם" to false, false),
        Triple("דנה" to "השכנה עושה מסיבת יום הולדת לבעלה בשבת, לא הזמינו אותנו", "מסיבת יום הולדת של בעל השכנה" to false, false),
    )

    /** The wordings tried side by side (EAGER_VARIANTS=1): P("כן") of each, per case. The ones in the
     *  app: D (a call's task), E5 (a call's event), G3 and G6 (a group's task), O1 (a message's event). */
    @Test
    fun variants() {
        if (System.getenv("EAGER_VARIANTS") == null) return
        val server = Server(System.getenv("EAGER_LLAMA") ?: return)
        val out = File(System.getenv("EAGER_OUT") ?: "build/over-eager-variants.txt").apply { parentFile?.mkdirs(); writeText("") }
        fun p(system: String, q: String) = "%.2f".format(server.yes(system, q))
        val sys = "אתה קורא משפטים משיחות טלפון בעברית."
        val head = "משיחת טלפון של בעל הטלפון עם {who}:\n{lines}\n\n"
        val taskQs = listOf(
            "A" to head + "האם בשיחה הזו בעל הטלפון התבקש לעשות את זה אחרי השיחה, או אמר שיעשה: \"{what}\"? ענה רק כן או לא.",
            "B" to head + "האם {who} ביקש/ה מבעל הטלפון לעשות את זה, או שבעל הטלפון אמר שיעשה את זה: \"{what}\"? ענה רק כן או לא.",
            "Cask" to head + "האם {who} מבקש/ת מבעל הטלפון לעשות את זה: \"{what}\"? ענה רק כן או לא.",
            "Cself" to head + "האם בעל הטלפון אומר שהוא יעשה את זה: \"{what}\"? ענה רק כן או לא.",
            "D" to head + "האם בעל הטלפון צריך לעשות את זה אחרי השיחה: \"{what}\" — כי ביקשו ממנו, או כי אמר שיעשה? ענה רק כן או לא.",
            "E" to head + "האם יש כאן משימה לבעל הטלפון: \"{what}\" — משהו שביקשו ממנו לעשות או שהוא הסכים או אמר שיעשה, ולא רק משהו שדיברו עליו? ענה רק כן או לא.",
        )
        val eventQs = listOf(
            "E1" to head + "האם \"{what}\" הוא אירוע שעוד לא היה, שבעל הטלפון או בני ביתו משתתפים בו או מוזמנים אליו — ולא רק משהו שמסופר עליו? ענה רק כן או לא.",
            "E2" to head + "האם בעל הטלפון, או מישהו מבני ביתו, עומד ללכת ל\"{what}\" או הוזמן אליו? ענה רק כן או לא.",
            "E3" to head + "האם \"{what}\" הוא אירוע עתידי שבעל הטלפון צריך לזכור, כי הוא או משפחתו ישתתפו בו? ענה רק כן או לא.",
            "E4" to head + "האם בעל הטלפון או בני ביתו ישתתפו ב\"{what}\", או שהוזמנו אליו? ענה רק כן או לא.",
            "E5" to head + "האם \"{what}\" הוא אירוע שבעל הטלפון צריך לזכור כי הוא או משפחתו ישתתפו בו או הוזמנו אליו — ולא אירוע של אחרים, או כזה שכבר היה? ענה רק כן או לא.",
            "E6" to head + "האם בעל הטלפון אמור להגיע ל\"{what}\", או מוזמן אליו, הוא או מישהו מבני ביתו? ענה רק כן או לא.",
        )
        for (c in calls) {
            val lines = CallTasks.around(c.item, c.said).joinToString("\n")
            val ps = (if (c.item.event) eventQs else taskQs).map { (n, q) -> n + "=" + p(sys, q.replace("{who}", d).replace("{lines}", lines).replace("{what}", c.item.what)) }
            out.appendText("${if (c.real) "+" else "-"} «${c.item.what}» ${ps.joinToString(" ")}\n")
        }
        val gsys = "אתה קורא הודעות בקבוצות וואטסאפ בעברית."
        val group = "{sender} כתב/ה בקבוצת הוואטסאפ \"{group}\": \"{msg}\"\n"
        val gqs = listOf(
            "G1" to group + "האם ההודעה מבקשת מבעל הטלפון, או מכל חברי הקבוצה, לעשות את זה: \"{what}\" — משהו שצריך לזכור ולעשות, לא רק לקרוא, לענות או להחליט אם רוצים? ענה רק כן או לא.",
            "G2" to group + "האם ההודעה מטילה את זה על כל חברי הקבוצה, או על בעל הטלפון: \"{what}\" — ולא רק שואלת אם מישהו יכול או רוצה? ענה רק כן או לא.",
            "G3" to group + "האם כל אחד מחברי הקבוצה צריך לעשות את זה: \"{what}\"? ענה רק כן או לא.",
            "G4" to group + "האם בעל הטלפון, או כל אחד מחברי הקבוצה, צריך לעשות את זה: \"{what}\"? ענה רק כן או לא.",
            "G5" to group + "בעל הטלפון הוא תומר. האם תומר צריך לעשות את זה: \"{what}\" — כי ביקשו ממנו, או מכל חברי הקבוצה? ענה רק כן או לא.",
            "G6" to group + "בעל הטלפון הוא תומר. האם {sender} מבקש/ת מבעל הטלפון לעשות את זה: \"{what}\" — משהו שצריך לזכור ולעשות, לא רק לענות? ענה רק כן או לא.",
            "G7" to group + "בעל הטלפון הוא תומר. האם {sender} מבקש/ת מתומר לעשות את זה: \"{what}\"? ענה רק כן או לא.",
        )
        for ((m, what, real) in groupTasks + named) {
            val ps = gqs.map { (n, q) -> n + "=" + p(gsys, q.replace("{sender}", m.first).replace("{group}", g).replace("{msg}", m.second).replace("{what}", what)) }
            out.appendText("${if (real) "+" else "-"} group «$what» ${ps.joinToString(" ")}\n")
        }
        val osys = "אתה קורא הודעות בעברית שנשלחו לבעל הטלפון."
        val oqs = listOf(
            "O1" to "{sender} כתב/ה לבעל הטלפון: \"{msg}\"\nהאם \"{what}\" הוא אירוע שעוד לא היה, שבעל הטלפון או בני ביתו משתתפים בו או מוזמנים אליו — ולא רק משהו ש{sender} מספר/ת עליו? ענה רק כן או לא.",
            "O5" to "{sender} כתב/ה לבעל הטלפון: \"{msg}\"\nהאם \"{what}\" הוא אירוע שבעל הטלפון צריך לזכור כי הוא או משפחתו ישתתפו בו או הוזמנו אליו — ולא אירוע של אחרים, או כזה שכבר היה? ענה רק כן או לא.",
        )
        for ((m, e, real) in events.filter { !it.second.second }) {
            val ps = oqs.map { (n, q) -> n + "=" + p(osys, q.replace("{sender}", m.first).replace("{msg}", m.second).replace("{what}", e.first)) }
            out.appendText("${if (real) "+" else "-"} one «${e.first}» ${ps.joinToString(" ")}\n")
        }
    }

    @Test
    fun onTheMac() {
        val server = Server(System.getenv("EAGER_LLAMA") ?: return)
        val out = File(System.getenv("EAGER_OUT") ?: "build/over-eager.txt").apply { parentFile?.mkdirs(); writeText("") }
        fun line(ok: Boolean, text: String) = out.appendText("${if (ok) "OK " else "BAD"} ${"%.2f".format(server.last)} $text\n")
        var right = 0
        for (c in calls) {
            val got = CallTasks.real(server, c.item, c.said)
            if (got == c.real) right++
            line(got == c.real, "${if (c.item.event) "event" else "task"} «${c.item.what}» ← ${c.said.joinToString(" / ") { it.who + ": " + it.sentence }}")
        }
        out.appendText("calls: $right/${calls.size}\n\n")
        right = 0
        // Each as everyone's and as the user's (MessageTasks.doer's answer), and the ones that name the user.
        val asked = groupTasks.flatMap { c -> listOf(Chats.EVERYONE to c, "אני" to c) } + named.map { "אני" to it }
        for ((who, c) in asked) {
            val (m, what, real) = c
            val got = MessageTasks.toDoInGroup(server, ParsedTask(who, what, sources = listOf("${m.first}: ${m.second}")), g, "תומר כהן")
            if (got == real) right++
            line(got == real, "$who: «$what» ← ${m.first}: ${m.second}")
        }
        out.appendText("group tasks: $right/${asked.size}\n\n")
        right = 0
        for ((m, e, real) in events) {
            val (what, group) = e
            val chat = Chat(if (group) g else m.first, group = group)
            val got = MessageTasks.attended(server, ParsedTask("", what, due = 1L, event = true, sources = listOf("${m.first}: ${m.second}")), chat, "תומר")
            if (got == real) right++
            line(got == real, "${if (group) "group" else "one"} «$what» ← ${m.first}: ${m.second}")
        }
        out.appendText("events: $right/${events.size}\n")
    }
}
