package io.github.tpinchasi.perfectspouse

import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.exp

/**
 * Shopping.inSentence on the Mac, with the phone's model under llama-server:
 * her sentences while her list is open, and what each adds. Runs only with
 * SHOP_LLAMA (the server, e.g. http://localhost:8111) set; writes each case
 * to SHOP_OUT (build/shopping-sentences.txt). With SHOP_WORDS (FrequencyWords'
 * he_full.txt), each message's spelling is checked too, as on the phone.
 */
class ShoppingMacTest {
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

    /** Her message; what it adds (the things, by key), or "" for nothing. */
    private val cases = listOf(
        "ואולי קצת יותר בננות ואז נוכל להוסיף לשייק" to "בננות",
        "נראה לי שנגמר לנו הסבון כלים" to "סבון כלים",
        "היה טוב אם תיקח גם קוטג' לילדים" to "קוטג",
        "תעבור גם במאפייה ותיקח לחם" to "לחם",
        "שכחתי לכתוב גם חלב" to "חלב",
        "אפשר גם שתי חבילות פסטה?" to "פסטה",
        "הילדים ביקשו במבה לגן מחר" to "במבה",
        "בא לי גלידה, אם יש במבצע" to "גלידה",
        "תסתכל אם יש אבטיח טוב" to "אבטיח",
        "נגמרו לנו המגבונים" to "מגבונים",
        "לא לשכוח שמן זית" to "שמן זית",
        "ואם אתה כבר שם, עוד כמה עגבניות" to "עגבניות",
        "כמה פיטנס שוקולד קנית?" to "",
        "קנית כבר את הלחם?" to "",
        "אני אקנה את הלחם בדרך הביתה" to "",
        "אני אאסוף את נועה מהגן היום" to "",
        "תזכיר לי מחר להתקשר לאמא" to "",
        "אכלתי את כל השוקולד אתמול חחח" to "",
        "אל תשכח את המפתחות" to "",
        "הילדים כבר ישנים" to "",
        "אני בסופר עכשיו, קניתי חלב" to "",
        "תגיד לי כשאתה יוצא מהעבודה" to "",
        "יש לנו מספיק ביצים למחר" to "",
        "זה בשביל שיתחפש בשבת לרוח רפאים..." to "",
        "לא יודעת איזה יש" to "",
        "יש לי עוד קצת" to "",
        "6 שלמים ונחצה אותם" to "",
        "החלב שקנית אתמול היה מקולקל" to "",
        "תודה אהוב שלי, אתה הכי" to "",
        "הבננות שקנית היו מעולות" to "",
        "הקוטג' שקנית פג תוקף" to "",
        "קנית את הלחם הנכון?" to "",
        "תשאיר את החלב על השיש" to "",
        "אמא שלי קנתה לנו ביצים" to "",
        "מה אתה רוצה לאכול בערב?" to "",
        "אני מכינה שקשוקה" to "",
        // A word alone, while her list is open (4.11.2026: "ביטוח" and "לקלוד" went on it).
        "זיתים" to "זיתים",
        "קולורבי" to "קולורבי",
        "ביטוח" to "",
        "לקלוד" to "",
        "חתונה" to "",
        // Names the word list lacks: kept, whatever their spelling is taken for.
        "תביא גם גבנצ" to "גבנצ",
        "תקנה גם לואקר" to "לואקר",
        "צריך קרמבו" to "קרמבו",
        "אז תקנה פירורית" to "פירורית",
    )

    /** With what was written around it (Shopping.talkAround): "יש פירורית" went on the list (S25, 12.11.2026). */
    private val inTalk = listOf(
        Triple(listOf("אני: דרך אגב, צריך להכין שניצלים", "אני: נגמר", "חיים שלי: 😳"), "יש פירורית\u0000אני: נראה לי שכן\u0000חיים שלי: יש.", ""),
        Triple(listOf("אני: נגמר לנו הקמח?"), "יש עוד בארון העליון", ""),
        Triple(listOf("אני: מה נכין לארוחת ערב?"), "יש פסטה ורוטב", ""),
        Triple(listOf("אני: אני בסופר עכשיו"), "וגם קצת בננות", "בננות"),
        Triple(listOf("אני: צריך משהו מהסופר?"), "אין לנו חלב", "חלב"),
        Triple(listOf("חיים שלי: מחר יום הולדת לנועה", "אני: נכון"), "צריך עוגה", "עוגה"),
        Triple(listOf("אני: דרך אגב, צריך להכין שניצלים", "אני: נגמרה הפירורית"), "אז תקנה פירורית", "פירורית"),
        Triple(listOf("אני: יש לנו ביצים?"), "יש, קניתי אתמול", ""),
        // A typo: "לצאת" (to leave) at a quarter to; "חצאת ברבע" went on the list (S25, 12.11.2026).
        Triple(listOf("חיים שלי: תוכל לקחת את קיקי?"), "צריך חצאת ברבע ל", ""),
        Triple(emptyList(), "צריך לבתוב לה משהו", ""),
    )

    /** Lists the rules aren't sure of (few groceries): on the list, or not. The notice went on it line by line (4.11.2026). */
    private val lists = listOf(
        "שלום הורים יקרים,\nמחר מתקיים מפגש הכנה:\nמפגש א'-ב' 16:10-17:00\nמפגש ג'-ד' 15:15-16:10\nההגעה והחזרה למפגש באחריות ההורים\nבהצלחה לכולנו" to false,
        "ביטוח\nבנים למיסים\nחשבון חשמל\nגז\nארנונה" to false,
        "קולורבי\nפינק ליידי\nשרי תמר\nרוזה\nמילקי" to true,
        "- קרם ידיים\n- משחת שיניים\n- דאודורנט\n- צמר גפן" to true,
    )

    @Test
    fun onTheMac() {
        val url = System.getenv("SHOP_LLAMA") ?: return
        val server = Server(url)
        val wordList = System.getenv("SHOP_WORDS")?.let { Words(Words.parse(File(it).bufferedReader().lineSequence())) }
        fun words(m: String) = wordList?.without(Regex("[\u05D0-\u05EA]+").findAll(m).map { it.value }.toList())
        val out = File(System.getenv("SHOP_OUT") ?: "build/shopping-sentences.txt").apply { parentFile?.mkdirs(); writeText("") }
        var asks = 0
        var others = 0
        for ((said, want) in cases) {
            val steps = mutableListOf<String>()
            val got = Shopping.inSentence(server, "חיים שלי", said, words = words(said)) { steps += it }
            val ok = if (want.isEmpty()) got.isEmpty() else got.map(Shopping::key) == listOf(Shopping.key(want))
            if (ok && want.isEmpty()) others++ else if (ok) asks++
            out.appendText("${if (ok) "OK " else "BAD"} $said -> ${got.ifEmpty { listOf("(none)") }.joinToString(", ")}\n")
            steps.forEach { out.appendText("      $it\n") }
        }
        out.appendText("requests $asks/${cases.count { it.second.isNotEmpty() }}, others $others/${cases.count { it.second.isEmpty() }}\n")
        var inTalkRight = 0
        for ((before, said, want) in inTalk) {
            val steps = mutableListOf<String>()
            // After the message, its answers (split by \u0000).
            val (msg, after) = said.split('\u0000').let { it[0] to it.drop(1) }
            val got = Shopping.inSentence(server, "חיים שלי", msg, before, after, words(msg)) { steps += it }
            val ok = if (want.isEmpty()) got.isEmpty() else got.map(Shopping::key) == listOf(Shopping.key(want))
            if (ok) inTalkRight++
            out.appendText("${if (ok) "OK " else "BAD"} [${before.joinToString(" / ")}] $said -> ${got.ifEmpty { listOf("(none)") }.joinToString(", ")}\n")
            steps.forEach { out.appendText("      $it\n") }
        }
        out.appendText("in talk $inTalkRight/${inTalk.size}\n")
        var right = 0
        for ((text, buy) in lists) {
            val list = Shopping.readList(text)!!
            val steps = mutableListOf<String>()
            val got = if (list.sure) list.items.map { it.text } else Shopping.listAsked(server, "חיים שלי", text, list) { steps += it }
            val ok = got.isNotEmpty() == buy
            if (ok) right++
            out.appendText("${if (ok) "OK " else "BAD"} ${if (list.sure) "sure" else "asked"}: ${text.lines().first()}… -> ${got.size} items\n")
            steps.forEach { out.appendText("      $it\n") }
        }
        out.appendText("lists $right/${lists.size}\n")
    }
}
