package io.github.tpinchasi.perfectspouse.agents

import android.content.Context
import android.os.SystemClock
import android.util.Log
import io.github.tpinchasi.perfectspouse.AgentsMode
import io.github.tpinchasi.perfectspouse.ChatTask
import io.github.tpinchasi.perfectspouse.Chats
import io.github.tpinchasi.perfectspouse.Misheard
import io.github.tpinchasi.perfectspouse.ParsedTask
import io.github.tpinchasi.perfectspouse.People
import io.github.tpinchasi.perfectspouse.Search
import io.github.tpinchasi.perfectspouse.Settings
import io.github.tpinchasi.perfectspouse.Summarizer
import io.github.tpinchasi.perfectspouse.Trail
import io.github.tpinchasi.perfectspouse.VoiceRequests
import java.util.concurrent.CancellationException

/**
 * Where the agents (beta, Settings.agents) take over from today's code, and
 * how they're measured against it (the user's, 5.11.2026: "measure latency
 * and accuracy compared to current code"). Each takes today's way as a
 * function:
 * - OFF: today's only.
 * - MEASURE: today's, then the agent on the same input; today's result is
 *   used, and both — their time and what they found, item by item — go to
 *   the trail ("agents: …").
 * - ON: the agent; if it fails, or the input doesn't fit it, today's.
 */
object Agents {
    private const val TAG = "Agents"

    fun mode(context: Context): AgentsMode = Settings.load(context).agents

    private fun <T> safely(context: Context, what: String, block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Log.w(TAG, "$what failed", e)
        Trail.note(context, "agents: $what failed: ${e.message ?: e.javaClass.simpleName}")
        null
    }

    // ---- A chat's summary (TranscribeService.summarizeChat).

    /**
     * A chat's summary, today's or the Planner's: `system` and `user` are
     * today's prompt (Summarizer.chatPrompt), `open` the saved items it
     * numbers. Only Hebrew chats that fit one pass go to the Planner.
     */
    fun chat(
        context: Context, s: Summarizer, chat: String, system: String, user: String, open: List<ChatTask>, hebrew: Boolean,
        progress: (Float) -> Unit, today: () -> Summarizer.Result,
    ): Summarizer.Result {
        val mode = mode(context)
        if (mode == AgentsMode.OFF) return today()
        val fits = hebrew && safely(context, "measuring the chat") { s.fitsOnePass(system, user, TOOLS_TOKENS) } == true
        if (!fits) {
            Trail.note(context, "agents ($chat): today's way (${if (hebrew) "too long for one pass" else "not Hebrew"})")
            return today()
        }
        fun agent(): Pair<Planner.Result, Long>? = safely(context, "the planner ($chat)") {
            val t = SystemClock.elapsedRealtime()
            Planner.chat(s.toolModel(progress = progress), "chat:$chat", system, user, open.size) to SystemClock.elapsedRealtime() - t
        }
        if (mode == AgentsMode.MEASURE) {
            val r = today()
            val a = agent()
            Trail.note(context, "agents ($chat), measured: " + compareChat(r.text, r.ms, a?.first, a?.second, open))
            return r
        }
        val a = agent()
        val p = a?.first
        if (p == null || !p.outcome.ok) {
            Trail.note(context, "agents ($chat): the planner failed (${p?.outcome?.task?.reason ?: "error"}); today's way")
            return today()
        }
        Trail.note(context, "agents ($chat): the planner in ${a.second / 1000}s, ${p.outcome.turns} turn(s), ${p.proposals.count} proposal(s)" +
            if (p.wroteItems) "; it wrote items as text too (left out)" else "")
        return Summarizer.Result(p.reply, "agents/planner", a.second, p.outcome.turns)
    }

    /** Extra room in the context for the tools' schemas and their results. */
    private const val TOOLS_TOKENS = 700

    /** Today's reply against the Planner's, for the trail. */
    internal fun compareChat(todayReply: String, todayMs: Long, agent: Planner.Result?, agentMs: Long?, open: List<ChatTask>): String {
        val (_, mine) = Chats.parseTasks(todayReply)
        val head = "today ${todayMs / 1000}s, ${count(mine)}" + changesOf(todayReply, open)
        if (agent == null || agentMs == null) return "$head; the agent: error"
        if (!agent.outcome.ok) return "$head; the agent failed in ${agentMs / 1000}s: ${agent.outcome.task.reason}"
        val (_, theirs) = Chats.parseTasks(agent.reply)
        val d = diff(mine, theirs)
        return "$head; the agent ${agentMs / 1000}s in ${agent.outcome.turns} turn(s), ${count(theirs)}" + changesOf(agent.reply, open) +
            (if (agent.wroteItems) " (wrote items as text too)" else "") +
            "\n  same: ${d.same.size}" + (if (d.otherTime > 0) " (${d.otherTime} at another time)" else "") +
            d.onlyToday.joinToString("") { "\n  only today: ${line(it)}" } +
            d.onlyAgent.joinToString("") { "\n  only the agent: ${line(it)}" }
    }

    private fun count(t: List<ParsedTask>) = "${t.count { it.event }} event(s), ${t.count { !it.event }} task(s)"

    private fun changesOf(reply: String, open: List<ChatTask>) =
        Chats.parseChanges(reply, open).let { if (it.isEmpty()) "" else ", ${it.size} change(s)" }

    private fun line(t: ParsedTask) = (if (t.event) "event «" else "«${t.who}: ") + t.what + "»" +
        (t.due?.let { " · " + io.github.tpinchasi.perfectspouse.Dates.day(it) } ?: "")

    data class Diff(val same: List<Pair<ParsedTask, ParsedTask>>, val otherTime: Int, val onlyToday: List<ParsedTask>, val onlyAgent: List<ParsedTask>)

    /** The same item in both: of the same kind, with half its words (or more) the same. */
    internal fun diff(a: List<ParsedTask>, b: List<ParsedTask>): Diff {
        val left = b.toMutableList()
        val same = mutableListOf<Pair<ParsedTask, ParsedTask>>()
        val only = mutableListOf<ParsedTask>()
        for (x in a) {
            val m = left.filter { it.event == x.event }.maxByOrNull { alike(x.what, it.what) }?.takeIf { alike(x.what, it.what) >= 0.5 }
            if (m == null) only += x else { same += x to m; left.remove(m) }
        }
        val otherTime = same.count { (x, y) -> x.due?.let { day(it) } != y.due?.let { day(it) } }
        return Diff(same, otherTime, only, left)
    }

    private fun day(ms: Long) = ms / 86_400_000L

    private fun words(s: String) = s.lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length > 1 }
        .map { w -> var r = w; repeat(2) { if (r.length > 3 && r[0] in "והבלמשכ") r = r.drop(1) }; r }.toSet()

    internal fun alike(a: String, b: String): Double {
        val x = words(a)
        val y = words(b)
        if (x.isEmpty() || y.isEmpty()) return 0.0
        return x.intersect(y).size.toDouble() / minOf(x.size, y.size)
    }

    // ---- A request said at home (VoiceRequests.handle).

    fun voice(
        context: Context, s: Summarizer, person: String, owner: String, text: String, notes: MutableList<String>,
        today: () -> VoiceRequests.Request?,
    ): VoiceRequests.Request? {
        val mode = mode(context)
        if (mode == AgentsMode.OFF) return today()
        fun agent() = safely(context, "the assistant (a request)") {
            Assistant.request(s.toolModel(contextTokens = 2048), Misheard.asker(s), person, owner, text) { notes += it }
        }
        if (mode == AgentsMode.MEASURE) {
            val t = SystemClock.elapsedRealtime()
            val r = today()
            val ms = SystemClock.elapsedRealtime() - t
            val a = agent()
            notes += "agents, measured: today ${ms}ms ${r?.what?.let { "«$it»" } ?: "none"}; the agent ${a?.outcome?.ms ?: "-"}ms " +
                (a?.request?.what?.let { "«$it»" } ?: if (a?.proposed == true) "proposed, the checker said no" else "none")
            return r
        }
        val a = agent()
        if (a == null || !a.outcome.ok) {
            notes += "agents: the assistant failed (${a?.outcome?.task?.reason ?: "error"}); today's way"
            return today()
        }
        return a.request
    }

    // ---- A question in search (ui/SearchScreen).

    fun search(context: Context, s: Summarizer, question: String, items: List<People.Item>, today: () -> Search.Query?): Search.Query? {
        val mode = mode(context)
        if (mode == AgentsMode.OFF) return today()
        val people = Search.people(context, items)
        fun agent() = safely(context, "the assistant (search)") { Assistant.search(s.toolModel(contextTokens = 4096), question, items, people) }
        if (mode == AgentsMode.MEASURE) {
            val t = SystemClock.elapsedRealtime()
            val q = today()
            val ms = SystemClock.elapsedRealtime() - t
            val a = agent()
            Trail.note(
                context,
                "agents (search), measured: today ${ms}ms, ${q?.let { Search.find(items, it).size } ?: 0} found; " +
                    "the agent ${a?.outcome?.ms ?: "-"}ms, ${a?.searches ?: 0} search(es), ${a?.found ?: 0} found" +
                    (a?.outcome?.task?.reason?.let { " ($it)" } ?: ""),
            )
            return q
        }
        val a = agent()
        if (a == null || !a.outcome.ok || a.query == null) {
            Trail.note(context, "agents (search): the assistant failed (${a?.outcome?.task?.reason ?: "no search"}); today's way")
            return today()
        }
        return a.query
    }

    // ---- A question in help (ui/HelpScreen).

    fun help(context: Context, s: Summarizer, question: String, today: () -> String?): String? {
        val mode = mode(context)
        if (mode == AgentsMode.OFF) return today()
        fun agent() = safely(context, "the assistant (help)") { Assistant.help(s.toolModel(contextTokens = 4096), question) }
        if (mode == AgentsMode.MEASURE) {
            val t = SystemClock.elapsedRealtime()
            val r = today()
            val ms = SystemClock.elapsedRealtime() - t
            val a = agent()
            Trail.note(
                context,
                "agents (help), measured: today ${ms}ms, ${if (r == null) "no answer" else "answered"}; " +
                    "the agent ${a?.outcome?.ms ?: "-"}ms, ${if (a?.answer == null) "no answer" else "answered"} from ${a?.topics?.size ?: 0} topic(s)",
            )
            return r
        }
        val a = agent()
        return a?.answer ?: today().also { Trail.note(context, "agents (help): no answer from the assistant; today's way") }
    }
}
