package io.github.tpinchasi.perfectspouse

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** A task the user corrected ("עריכה", ChatTask.original) stays as they wrote it (Chats.merge); one
 *  the last check wasn't sure of waits apart, and one the user said isn't a task isn't made again (Chats.withTasks). */
class TaskFixesTest {
    private val call = "call:שיחה תומר_261101_161158.m4a"

    @Test
    fun summarizedAgainItStaysAsWritten() {
        val made = ChatTask("תומר", "לבדוק את בעל הטלפון", 100, 200, id = 1, source = call)
        val edited = made.copy(who = "אני", what = "לבדוק את הבעיות בתוכנה", original = made.what)
        // The same call summarized again: an open task of its own is replaced by what's said now...
        assertEquals(listOf("לבדוק משהו אחר"), Chats.merge(listOf(made), listOf(ParsedTask("תומר", "לבדוק משהו אחר")), call, 100, 200).map { it.what })
        // ...not one the user changed; and the model's old words don't bring it back next to it.
        val merged = Chats.merge(listOf(edited), listOf(ParsedTask("תומר", "לבדוק את בעל הטלפון")), call, 100, 200)
        assertEquals(listOf("לבדוק את הבעיות בתוכנה"), merged.map { it.what })
        assertEquals("אני", merged.single().who)
    }

    @Test
    fun keptInItsFile() {
        val t = ChatTask("אני", "להכין פיצה טעימה", 1, 2, id = 7, original = "בעל הטלפון: להכין פיצה טהרה")
        val back = Chat.fromJson(JSONObject(Chat("עופרי", tasks = listOf(t)).toJson().toString())).tasks.single()
        assertEquals(t.original, back.original)
        assertEquals(null, Chat.fromJson(JSONObject(Chat("עופרי", tasks = listOf(t.copy(original = null))).toJson().toString())).tasks.single().original)
    }

    @Test
    fun unsureWaitsApartAndNotATaskIsntMadeAgain() {
        val chat = Chat("חיים שלי", tasks = listOf(ChatTask("אני", "לקנות חלב", 1, 2, id = 1)))
        val got = Chats.withTasks(
            chat,
            listOf(ParsedTask("אני", "להביא קינואה"), ParsedTask("אני", "לא להשתמש בחלב רגיל", review = true), ParsedTask("אני", "לא להשתמש בחלב רגיל!", review = true)),
            "", 10, 20,
        )
        assertEquals(listOf("לקנות חלב", "להביא קינואה"), got.tasks.map { it.what })
        // Once, however it's punctuated.
        assertEquals(listOf("לא להשתמש בחלב רגיל"), got.review.map { it.what })
        // Summarized again: not twice.
        assertEquals(1, Chats.withTasks(got, listOf(ParsedTask("אני", "לא להשתמש בחלב רגיל", review = true)), "", 10, 20).review.size)
        // "לא משימה": not made again, sure or not.
        val dismissed = got.copy(review = emptyList(), dismissed = listOf(Chats.taskKey("לא להשתמש בחלב רגיל")))
        val again = Chats.withTasks(dismissed, listOf(ParsedTask("אני", "לא להשתמש בחלב רגיל"), ParsedTask("אני", "לא להשתמש בחלב רגיל", review = true)), "", 30, 40)
        assertEquals(listOf("לקנות חלב", "להביא קינואה"), again.tasks.map { it.what })
        assertEquals(emptyList<ChatTask>(), again.review)
        // Both kept in the chat's file.
        val back = Chat.fromJson(JSONObject(got.copy(dismissed = listOf("x")).toJson().toString()))
        assertEquals(got.review.map { it.what }, back.review.map { it.what })
        assertEquals(listOf("x"), back.dismissed)
    }

    @Test
    fun unsureIsForTheUserAndUnclearIsLeftOut() {
        assertEquals(RealTask.Verdict.KEEP, RealTask.verdict(RealTask.Asked(later = 0.9f, clear = 0.9f, once = 0.5f)))
        // A rule, not a task: for the user to look at, never left out by that alone.
        assertEquals(RealTask.Verdict.REVIEW, RealTask.verdict(RealTask.Asked(later = 0.9f, clear = 0.9f, once = 0.01f)))
        assertEquals(RealTask.Verdict.REVIEW, RealTask.verdict(RealTask.Asked(later = 0.5f, clear = 0.99f)))
        assertEquals(RealTask.Verdict.OUT, RealTask.verdict(RealTask.Asked(later = 1f, clear = 0.05f)))
        assertEquals(RealTask.Verdict.OUT, RealTask.verdict(RealTask.Asked(later = 0.02f, clear = 0.97f)))
    }
}
