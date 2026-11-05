package io.github.tpinchasi.perfectspouse

import io.github.tpinchasi.perfectspouse.agents.A2aTask
import io.github.tpinchasi.perfectspouse.agents.AgentCard
import io.github.tpinchasi.perfectspouse.agents.AgentRuntime
import io.github.tpinchasi.perfectspouse.agents.Agents
import io.github.tpinchasi.perfectspouse.agents.Budget
import io.github.tpinchasi.perfectspouse.agents.Planner
import io.github.tpinchasi.perfectspouse.agents.TaskState
import io.github.tpinchasi.perfectspouse.agents.Tool
import io.github.tpinchasi.perfectspouse.agents.ToolModel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class AgentsTest {
    /** A model that answers from a script, turn by turn, and keeps what it was sent. */
    private class Scripted(vararg val replies: ToolModel.Reply) : ToolModel {
        val sent = mutableListOf<JSONArray>()
        override fun turn(messages: JSONArray, tools: JSONArray, maxTokens: Int, keep: Boolean): ToolModel.Reply {
            sent += JSONArray(messages.toString())
            return replies[sent.size - 1]
        }
    }

    private fun call(name: String, args: String) = ToolModel.Call("c" + name.hashCode(), name, args)
    private val card = AgentCard("test", "1", emptyList(), emptyList(), Budget(3, 100, 60))

    @Test
    fun callsThenTextCompletes() {
        val p = Planner.Proposals()
        val m = Scripted(
            ToolModel.Reply("", listOf(call("propose_task", """{"who":"אני","what":"לקנות חלב","why":"ביקשה"}"""))),
            ToolModel.Reply("**בקצרה:** ביקשה חלב.", emptyList()),
        )
        val out = AgentRuntime(m, card, Planner.tools(p, 0)).run(A2aTask("t", "c", "test"), "s", "u")
        assertEquals(TaskState.COMPLETED, out.task.state)
        assertEquals(2, out.turns)
        assertEquals("**בקצרה:** ביקשה חלב.", out.text)
        assertEquals(1, p.tasks.size)
        // The second turn was sent the call and its result.
        val second = m.sent[1]
        assertEquals("tool", second.getJSONObject(second.length() - 1).getString("role"))
    }

    @Test
    fun badArgumentsAreToldAndTwiceFail() {
        val p = Planner.Proposals()
        val bad = ToolModel.Reply("", listOf(call("propose_task", """{"what":"x"}""")))
        val out = AgentRuntime(Scripted(bad, bad, bad), card, Planner.tools(p, 0)).run(A2aTask("t", "c", "test"), "s", "u")
        assertEquals(TaskState.FAILED, out.task.state)
        assertTrue(out.calls.first().result.startsWith("error: missing"))
        assertEquals(0, p.count)
    }

    @Test
    fun aTimeNotInTheFormIsRefused() {
        val p = Planner.Proposals()
        val tool = Planner.tools(p, 0).first { it.name == "propose_task" }
        assertTrue(tool.validate(JSONObject("""{"who":"אני","what":"x","why":"y","when":"מחר"}"""))!!.contains("when"))
        assertNull(tool.validate(JSONObject("""{"who":"אני","what":"x","why":"y","when":"2026-11-06 17:00"}""")))
    }

    @Test
    fun aChangeOutsideTheListIsRefused() {
        val p = Planner.Proposals()
        val tool = Planner.tools(p, 2).first { it.name == "propose_change" }
        assertTrue(tool.run(JSONObject("""{"number":5,"change":"cancel"}""")).startsWith("error"))
        assertTrue(tool.run(JSONObject("""{"number":1,"change":"move"}""")).startsWith("error"))
        assertFalse(tool.run(JSONObject("""{"number":2,"change":"cancel"}""")).startsWith("error"))
        assertEquals(1, p.changes.size)
    }

    @Test
    fun proposalsOnlyStopWithoutText() {
        val tool = Tool("propose_task", "", Tool.params(listOf("what"), "what" to Tool.string("")), Tool.Kind.PROPOSE) { "נרשם" }
        val m = Scripted(ToolModel.Reply("", listOf(call("propose_task", """{"what":"לקנות חלב"}"""))))
        val out = AgentRuntime(m, card, listOf(tool)).run(A2aTask("t", "c", "test"), "s", "u", untilText = false)
        assertTrue(out.ok)
        assertEquals(1, m.sent.size)
    }

    @Test
    fun noTurnsLeftFails() {
        val tool = Tool("search", "", Tool.params(emptyList()), Tool.Kind.READ) { "לא נמצא דבר" }
        val again = ToolModel.Reply("", listOf(call("search", "{}")))
        val out = AgentRuntime(Scripted(again, again, again), card, listOf(tool)).run(A2aTask("t", "c", "test"), "s", "u")
        assertEquals(TaskState.FAILED, out.task.state)
    }

    @Test
    fun theReplyReadsAsTodays() {
        val zone = ZoneId.systemDefault()
        val p = Planner.Proposals()
        val tools = Planner.tools(p, 1).associateBy { it.name }
        tools.getValue("propose_event").run(JSONObject("""{"what":"אסיפת הורים בגן","when":"2026-11-06 17:00","why":"הגננת כתבה"}"""))
        tools.getValue("propose_task").run(JSONObject("""{"who":"אני","what":"לקנות חלב","why":"עינת ביקשה"}"""))
        tools.getValue("propose_task").run(JSONObject("""{"who":"עינת","what":"לקחת את איתי לכדורגל","when":"2026-11-10 17:00","repeats":"כל יום שלישי ב-17:00","why":"סיכמו"}"""))
        tools.getValue("propose_change").run(JSONObject("""{"number":1,"change":"cancel"}"""))
        val text = "**בקצרה:** עינת ביקשה חלב.\n**תזכורות:**\n- אני: לקנות חלב\n**לזכור:**\n- עינת אוהבת שוקולד"
        val reply = Planner.reply(text, p)
        val (summary, tasks) = Chats.parseTasks(reply, zone)
        assertEquals("**בקצרה:** עינת ביקשה חלב.", summary)
        // Its own item lines are left out: the tools' only, once each.
        assertEquals(3, tasks.size)
        val event = tasks.single { it.event }
        assertEquals("אסיפת הורים בגן", event.what)
        assertEquals(LocalDate.of(2026, 11, 6).atTime(17, 0).atZone(zone).toInstant().toEpochMilli(), event.due)
        assertEquals("הגננת כתבה", event.why)
        val milk = tasks.single { it.what == "לקנות חלב" }
        assertEquals("אני", milk.who)
        assertNull(milk.due)
        val ball = tasks.single { it.who == "עינת" }
        assertTrue(ball.timed)
        assertTrue(ball.repeat != null)
        assertEquals(listOf("עינת אוהבת שוקולד"), Chats.parseNotes(reply))
        val saved = ChatTask("", "ארוחת ערב", 0, 0, id = 7, at = 1L)
        assertEquals(7L, Chats.parseChanges(reply, listOf(saved), zone).single().task.id)
    }

    @Test
    fun itemsCompareByTheirWords() {
        val a = listOf(ParsedTask("אני", "לקנות חלב בדרך"), ParsedTask("", "אסיפת הורים בגן", event = true), ParsedTask("אני", "להתקשר לאינסטלטור"))
        val b = listOf(ParsedTask("אני", "לקנות חלב"), ParsedTask("", "אסיפת הורים", event = true, due = 86_400_000L), ParsedTask("עינת", "לאסוף את נועה"))
        val d = Agents.diff(a, b)
        assertEquals(2, d.same.size)
        assertEquals(1, d.otherTime)
        assertEquals("להתקשר לאינסטלטור", d.onlyToday.single().what)
        assertEquals("לאסוף את נועה", d.onlyAgent.single().what)
    }

    @Test
    fun aReplyFromTheServer() {
        val r = ToolModel.reply(JSONObject("""{"role":"assistant","content":null,"tool_calls":[{"id":"x","type":"function","function":{"name":"search","arguments":"{\"words\":\"חלב\"}"}}]}"""))
        assertEquals("", r.content)
        assertEquals("search", r.calls.single().name)
        assertEquals("""{"words":"חלב"}""", r.calls.single().arguments)
        val n = ToolModel.reply(JSONObject("""{"content":"שלום","tool_calls":[{"id":"","name":"get_help","arguments":"{}"}]}"""))
        assertEquals("get_help", n.calls.single().name)
        assertEquals("c0", n.calls.single().id)
    }

    @Test
    fun theAgentsPromptAsksForCallsNotLines() {
        for (changes in listOf(false, true)) for (group in listOf(false, true)) {
            val (_, user) = Summarizer.chatPrompt("פרטי ההודעות", listOf("[10:00] עינת: שלום"), hebrew = true, focus = "", remind = "", changes = changes, group = group)
            assertEquals(emptyList<String>(), Planner.rewrites(user))
            val agent = Planner.agentPrompt(user)
            assertFalse(agent.contains("**אירועים:**"))
            assertFalse(agent.contains("**תזכורות:**"))
            assertFalse(agent.contains("בצורה: \"- מי"))
            assertTrue(agent.contains("propose_task"))
            assertTrue(agent.contains("**לזכור:**"))
        }
    }
}
