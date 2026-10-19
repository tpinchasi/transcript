package io.github.tpinchasi.perfectspouse

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Sharing tasks, events and lists with up to four groups of people (asked
 * for, 19.10.2026): a partner, the family… Each group is a sheet in the
 * owner's Google Drive (SharedSheets), made and shared by the app; every
 * member's app reads and writes it — after each change, when the app opens,
 * and every 15 minutes (SharingJob). No server of ours: Google's.
 *
 * What's shared with a group: what the user picks ("לשתף עם…" on a task, an
 * event, the shopping list or a list of theirs; "שתף עם הבית" said), and
 * what the group's own rule takes, in the user's words ("מה לשתף כאן",
 * read by the summary model as new tasks come: [assignPrompt]). What others
 * share comes in as tasks of the group (chat "<name> · משותף"), into the
 * shopping list, or into a list of the same name.
 *
 * A change goes both ways, three-way ([plan]): each row is compared with how
 * it was at the last sync; the side that changed wins; both changed, the
 * sheet's, but done on either side stays done. Deleted anywhere, deleted
 * everywhere.
 *
 * Joining: the owner's invitation (a link, in a message or as a QR code)
 * opens the sheet to anyone with the link for two days; the invited app
 * writes itself into the members, and the owner's app then shares the sheet
 * with that account, and later closes the link.
 */
object Sharing {
    private const val TAG = "Sharing"
    const val MAX_GROUPS = 4
    /** An invitation's link stays open this long. */
    private const val INVITE_MS = 48 * 3600_000L
    private const val SEP = "\u0001"
    const val SHOPPING = "L${SEP}shopping"
    private const val CHAT_SUFFIX = " · משותף"
    const val JOIN_URL = "https://tpinchasi.github.io/join/"

    data class Group(
        val id: String,
        val name: String,
        val owner: Boolean,
        /** What to share here, in the user's words; "" only what's picked. */
        val rule: String = "",
        val members: List<SharedSheets.Member> = emptyList(),
        /** The invitation's link is open until then (owner); 0: closed. */
        val inviteUntil: Long = 0,
        val syncedAt: Long = 0,
        /** What went wrong the last time, in the user's words. */
        val error: String? = null,
    ) {
        /** The scopes its sync needs: the owner shares the sheet (Drive), the others only read and write it. */
        val scopes: List<String> get() = if (owner) GoogleAccess.SHARING else listOf(GoogleSheets.SCOPE)
    }

    // ---- Groups, kept on the phone.

    private fun prefs(context: Context) = context.getSharedPreferences("sharing", Context.MODE_PRIVATE)

    @Synchronized
    fun groups(context: Context): List<Group> = runCatching {
        val a = JSONArray(prefs(context).getString("groups", "[]"))
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val m = o.optJSONArray("members") ?: JSONArray()
            Group(
                o.getString("id"), o.getString("name"), o.optBoolean("owner"), o.optString("rule"),
                (0 until m.length()).map { j -> m.getJSONObject(j).let { SharedSheets.Member(it.getString("email"), it.optString("name"), it.optLong("joined")) } },
                o.optLong("inviteUntil"), o.optLong("syncedAt"), o.optString("error").takeIf { it.isNotEmpty() },
            )
        }
    }.getOrDefault(emptyList())

    fun group(context: Context, id: String): Group? = groups(context).firstOrNull { it.id == id }

    @Synchronized
    private fun write(context: Context, groups: List<Group>) {
        val a = JSONArray(groups.map { g ->
            JSONObject().put("id", g.id).put("name", g.name).put("owner", g.owner).put("rule", g.rule)
                .put("members", JSONArray(g.members.map { JSONObject().put("email", it.email).put("name", it.name).put("joined", it.joined) }))
                .put("inviteUntil", g.inviteUntil).put("syncedAt", g.syncedAt).put("error", g.error ?: "")
        })
        prefs(context).edit().putString("groups", a.toString()).apply()
    }

    @Synchronized
    fun update(context: Context, id: String, change: (Group) -> Group) = write(context, groups(context).map { if (it.id == id) change(it) else it })

    @Synchronized
    private fun add(context: Context, g: Group) = write(context, groups(context).filter { it.id != g.id } + g)

    /** Gone from this phone: the group, what came from it, and what was picked for it. */
    @Synchronized
    fun forget(context: Context, id: String) {
        val g = group(context, id) ?: return
        write(context, groups(context).filter { it.id != id })
        applying = true
        try {
            Chats.delete(context, chatName(g))
        } finally {
            applying = false
        }
        prefs(context).edit().remove("links:$id").remove("base:$id").remove("picked:$id").apply()
        if (groups(context).isEmpty()) SharingJob.cancel(context)
    }

    /** This phone's id, in the rows it adds. */
    private fun install(context: Context): String =
        prefs(context).getString("install", null) ?: UUID.randomUUID().toString().take(8).also { prefs(context).edit().putString("install", it).apply() }

    // ---- What's shared with a group.

    fun chatName(g: Group) = g.name + CHAT_SUFFIX
    fun isChat(name: String) = name.endsWith(CHAT_SUFFIX)

    fun taskRef(chat: String, id: Long) = "t$SEP$chat$SEP$id"
    fun listRef(listId: Long) = "L$SEP$listId"

    private fun picked(context: Context, gid: String): Set<String> = prefs(context).getStringSet("picked:$gid", emptySet())!!.toSet()

    private fun setPicked(context: Context, gid: String, refs: Set<String>) = prefs(context).edit().putStringSet("picked:$gid", refs).apply()

    /** Shares `ref` (a task, the shopping list, a list) with group `gid`. */
    fun share(context: Context, gid: String, ref: String) {
        setPicked(context, gid, picked(context, gid) + ref)
        later(context)
    }

    /** No longer shared: it goes from the others' (the row is marked deleted). */
    fun unshare(context: Context, gid: String, ref: String) {
        setPicked(context, gid, picked(context, gid) - ref)
        later(context)
    }

    /** The groups `ref` is shared with: picked for them, or come from them. */
    fun groupsOf(context: Context, ref: String): List<Group> = groups(context).filter { g ->
        ref in picked(context, g.id) || (ref.startsWith("t$SEP") && ref.split(SEP).getOrNull(1) == chatName(g)) ||
            links(context, g.id).containsValue(ref)
    }

    private fun links(context: Context, gid: String): MutableMap<String, String> = readMap(context, "links:$gid")
    private fun base(context: Context, gid: String): MutableMap<String, String> = readMap(context, "base:$gid")

    private fun readMap(context: Context, key: String): MutableMap<String, String> = runCatching {
        val o = JSONObject(prefs(context).getString(key, "{}")!!)
        o.keys().asSequence().associateWith { o.getString(it) }.toMutableMap()
    }.getOrDefault(mutableMapOf())

    private fun writeMap(context: Context, key: String, map: Map<String, String>) = prefs(context).edit().putString(key, JSONObject(map).toString()).apply()

    // ---- Merging, three-way.

    /** What a sync does: here (create, update, delete) and in the sheet
     *  (append, update by row), and how every row is after it (`base`). */
    class Plan(
        val createHere: List<SharedRow>,
        val updateHere: List<SharedRow>,
        val deleteHere: List<String>,
        val append: List<SharedRow>,
        val update: List<Pair<Int, SharedRow>>,
        val base: Map<String, String>,
    )

    /**
     * `local` (rows here, by id), `remote` (the sheet's, with their row
     * number), and `base` (each row's hash at the last sync).
     */
    internal fun plan(local: Map<String, SharedRow>, remote: Map<String, Pair<Int, SharedRow>>, base: Map<String, String>, now: Long): Plan {
        val createHere = mutableListOf<SharedRow>()
        val updateHere = mutableListOf<SharedRow>()
        val deleteHere = mutableListOf<String>()
        val append = mutableListOf<SharedRow>()
        val update = mutableListOf<Pair<Int, SharedRow>>()
        val after = mutableMapOf<String, String>()
        for (id in local.keys + remote.keys) {
            val l = local[id]
            val (n, r) = remote[id] ?: (0 to null)
            val b = base[id]
            when {
                r == null -> if (l != null) {
                    append += l.copy(updated = now)
                    after[id] = l.hash
                }
                r.deleted -> if (l != null) deleteHere += id
                l == null -> if (b == null) {
                    createHere += r
                    after[id] = r.hash
                } else {
                    // Gone here since the last sync (deleted, or no longer shared): gone for everyone.
                    update += n to r.copy(deleted = true, updated = now)
                }
                l.hash == r.hash -> after[id] = r.hash
                l.hash == b -> {
                    updateHere += r
                    after[id] = r.hash
                }
                r.hash == b -> {
                    update += n to l.copy(by = r.by, updated = now)
                    after[id] = l.hash
                }
                else -> {
                    // Both changed: the sheet's, but done is done.
                    val merged = r.copy(done = r.done || l.done)
                    if (merged.hash != l.hash) updateHere += merged
                    if (merged.hash != r.hash) update += n to merged.copy(updated = now)
                    after[id] = merged.hash
                }
            }
        }
        return Plan(createHere, updateHere, deleteHere, append, update, after)
    }

    // ---- Here: rows from what's shared, and back.

    /** The rows of what's shared with `g` here: id → (what it is here, the row). */
    private fun collect(context: Context, g: Group, me: String): Map<String, Pair<String, SharedRow>> {
        val install = install(context)
        val byRef = links(context, g.id).entries.associate { (k, v) -> v to k }
        val out = mutableMapOf<String, Pair<String, SharedRow>>()
        fun put(ref: String, fallback: String, row: SharedRow) {
            val id = byRef[ref] ?: fallback
            out[id] = ref to row.copy(id = id)
        }
        val picked = picked(context, g.id)
        // Tasks and events: picked from anywhere, and the group's own.
        val tasks = picked.filter { it.startsWith("t$SEP") }.mapNotNull { ref ->
            val (_, chat, id) = ref.split(SEP)
            Chats.load(context, chat)?.tasks?.firstOrNull { it.id.toString() == id }?.let { ref to it }
        } + Chats.load(context, chatName(g))?.tasks.orEmpty().map { taskRef(chatName(g), it.id) to it }
        for ((ref, t) in tasks) {
            put(
                ref, "$install-t${t.id}",
                SharedRow(
                    "", if (t.event) SharedRow.EVENT else SharedRow.TASK, "", t.what, t.at, t.timed, if (t.event) null else t.due,
                    t.done || t.cancelled, me,
                ),
            )
        }
        // The shopping list.
        if (SHOPPING in picked) for (item in Shopping.load(context)) {
            put("s$SEP${item.id}", "$install-s${item.id}", SharedRow("", SharedRow.ITEM, SharedRow.SHOPPING, item.text, done = item.bought != null, by = me))
        }
        // Lists.
        for (ref in picked.filter { it.startsWith("L$SEP") && it != SHOPPING }) {
            val list = Lists.get(context, ref.substringAfter(SEP).toLongOrNull() ?: continue) ?: continue
            for (item in list.items) {
                put("l$SEP${list.id}$SEP${item.id}", "$install-l${list.id}-${item.id}", SharedRow("", SharedRow.ITEM, list.name, item.text, done = item.done, by = me))
            }
        }
        return out
    }

    /** A row of the sheet, here: made, or changed (`ref`: what it is here). Returns what it is here. */
    private fun applyHere(context: Context, g: Group, ref: String?, row: SharedRow): String? {
        val now = System.currentTimeMillis()
        return when (row.kind) {
            SharedRow.TASK, SharedRow.EVENT -> {
                val event = row.kind == SharedRow.EVENT && row.at != null
                val existing = ref?.split(SEP)?.let { (_, chat, id) -> Chats.load(context, chat)?.tasks?.firstOrNull { it.id.toString() == id }?.let { chat to it } }
                if (existing != null) {
                    val (chat, t) = existing
                    Chats.restoreTask(
                        context, chat,
                        t.copy(
                            what = row.what, at = if (event) row.at else null, timed = row.timed,
                            due = if (event) Chats.eventReminder(row.at!!, row.timed) else row.due, done = row.done,
                        ),
                    )
                    ref
                } else {
                    val t = ChatTask(
                        "", row.what, now, now, done = row.done,
                        due = if (event) Chats.eventReminder(row.at!!, row.timed) else row.due,
                        id = now * 100 + (made.getAndIncrement() % 100), source = "share:" + row.by,
                        at = if (event) row.at else null, timed = row.timed,
                    )
                    Chats.restoreTask(context, chatName(g), t)
                    taskRef(chatName(g), t.id)
                }
            }
            SharedRow.ITEM -> if (row.list == SharedRow.SHOPPING) {
                val id = ref?.substringAfter(SEP)?.toLongOrNull()?.takeIf { i -> Shopping.load(context).any { it.id == i } }
                    ?: run {
                        Shopping.add(context, listOf(Shopping.Entry(row.what)), row.by)
                        Shopping.load(context).lastOrNull { it.text == row.what.trim() }?.id
                    }
                    ?: return null
                val item = Shopping.load(context).firstOrNull { it.id == id }
                if (item != null && (item.bought != null) != row.done) Shopping.setBought(context, id, row.done)
                setPicked(context, g.id, picked(context, g.id) + SHOPPING)
                "s$SEP$id"
            } else {
                val parts = ref?.split(SEP)
                val listId = parts?.getOrNull(1)?.toLongOrNull() ?: listFor(context, g, row.list)
                val list = Lists.get(context, listId) ?: return null
                val itemId = parts?.getOrNull(2)?.toLongOrNull()?.takeIf { i -> list.items.any { it.id == i } }
                    ?: run {
                        Lists.add(context, listId, listOf(row.what), from = row.by, added = now)
                        Lists.get(context, listId)?.items?.lastOrNull { it.text == row.what.trim() }?.id
                    }
                    ?: return null
                Lists.setDone(context, listId, itemId, row.done)
                "l$SEP$listId$SEP$itemId"
            }
            else -> null
        }
    }

    /** The list here that `name` of group `g` goes into: one shared with it by that name, or a new one. */
    private fun listFor(context: Context, g: Group, name: String): Long {
        val shared = picked(context, g.id).filter { it.startsWith("L$SEP") && it != SHOPPING }.mapNotNull { it.substringAfter(SEP).toLongOrNull() }
        Lists.all(context).firstOrNull { it.id in shared && it.name == name }?.let { return it.id }
        val list = Lists.all(context).firstOrNull { it.name == name } ?: Lists.create(context, name)
        setPicked(context, g.id, picked(context, g.id) + listRef(list.id))
        return list.id
    }

    private fun deleteHere(context: Context, ref: String) {
        val parts = ref.split(SEP)
        when (parts[0]) {
            "t" -> Chats.load(context, parts[1])?.tasks?.firstOrNull { it.id.toString() == parts[2] }?.let { Chats.setTask(context, parts[1], it, null) }
            "s" -> parts[1].toLongOrNull()?.let { Shopping.remove(context, it) }
            "l" -> Lists.remove(context, parts[1].toLong(), parts[2].toLong())
        }
    }

    // ---- Syncing.

    @Volatile private var applying = false
    /** Tasks made in one go get ids apart. */
    private val made = java.util.concurrent.atomic.AtomicInteger()
    private val worker = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var queued = false

    /** Something shared may have changed: a sync, in a few seconds (one for a burst of changes). */
    fun later(context: Context) {
        if (applying || queued) return
        val app = context.applicationContext
        if (groups(app).isEmpty()) return
        queued = true
        worker.schedule({
            queued = false
            runCatching { syncAll(app) }.onFailure { Log.w(TAG, "sync failed", it) }
        }, 5, TimeUnit.SECONDS)
    }

    /** Every group, with the user's Google permission as it is (no screens: in the background). */
    fun syncAll(context: Context) {
        for (g in groups(context)) {
            val token = runCatching {
                kotlinx.coroutines.runBlocking { GoogleAccess.authorize(context, g.scopes) }
            }.getOrNull()?.takeIf { !it.hasResolution() }?.accessToken
            if (token == null) {
                update(context, g.id) { it.copy(error = "צריך לאשר שוב את Google, בדף של הקבוצה (הגדרות ← שיתוף)") }
                continue
            }
            try {
                sync(context, g, token)
            } catch (e: GoogleSheets.Expired) {
                kotlinx.coroutines.runBlocking { GoogleAccess.forget(context, token) }
            } catch (e: GoogleSheets.NotAllowed) {
                Log.w(TAG, "${g.name}: not allowed", e)
                update(context, g.id) { it.copy(error = "אין גישה לגיליון של הקבוצה (אולי נמחק, או שהוצאת ממנה)") }
            } catch (e: Exception) {
                Log.w(TAG, "${g.name}: sync failed", e)
                update(context, g.id) { it.copy(error = "לא הצלחנו לסנכרן (אין אינטרנט?)") }
            }
        }
        Jobs.changes.value++
    }

    @Synchronized
    fun sync(context: Context, g: Group, token: String) {
        val now = System.currentTimeMillis()
        val me = MyVoice.load(context).name.ifBlank { GoogleAccess.account(context)?.substringBefore('@').orEmpty() }
        val members = SharedSheets.members(token, g.id)
        var inviteUntil = g.inviteUntil
        if (g.owner) {
            // Who joined gets the sheet with their account; the link closes once the invitation's time is up.
            SharedSheets.shareWith(token, g.id, members.map { it.email }.filter { !it.equals(GoogleAccess.account(context), ignoreCase = true) })
            if (inviteUntil in 1 until now) {
                SharedSheets.closeLink(token, g.id)
                inviteUntil = 0
            }
        }
        val remote = SharedSheets.items(token, g.id).associateBy { it.second.id }
        val local = collect(context, g, me)
        val base = base(context, g.id)
        val p = plan(local.mapValues { it.value.second }, remote, base, now)
        val links = links(context, g.id)
        applying = true
        try {
            for (r in p.createHere) applyHere(context, g, null, r)?.let { links[r.id] = it }
            for (r in p.updateHere) applyHere(context, g, local[r.id]?.first ?: links[r.id], r)?.let { links[r.id] = it }
            for (id in p.deleteHere) (local[id]?.first ?: links[id])?.let { deleteHere(context, it) }
        } finally {
            applying = false
        }
        SharedSheets.appendItems(token, g.id, p.append.map { it.copy(by = it.by.ifBlank { me }) })
        SharedSheets.updateItems(token, g.id, p.update)
        // What's here and shared, linked; what's gone, not.
        local.forEach { (id, v) -> links[id] = v.first }
        links.keys.retainAll(p.base.keys + local.keys)
        writeMap(context, "links:${g.id}", links)
        writeMap(context, "base:${g.id}", p.base)
        update(context, g.id) { it.copy(members = members, inviteUntil = inviteUntil, syncedAt = now, error = null) }
        Log.i(TAG, "${g.name}: +${p.createHere.size} ~${p.updateHere.size} -${p.deleteHere.size} here; +${p.append.size} ~${p.update.size} there")
    }

    // ---- Making, inviting, joining.

    /** A new group, its sheet made in the user's Drive. */
    fun create(context: Context, token: String, name: String, rule: String): Group {
        val email = GoogleAccess.account(context).orEmpty()
        val me = SharedSheets.Member(email, MyVoice.load(context).name, System.currentTimeMillis())
        val id = SharedSheets.create(token, name.trim(), me)
        val g = Group(id, name.trim(), owner = true, rule = rule.trim(), members = listOf(me))
        add(context, g)
        SharingJob.schedule(context)
        return g
    }

    /** The invitation's link, its sheet open by link for two days. */
    fun invite(context: Context, token: String, g: Group): String {
        SharedSheets.openByLink(token, g.id)
        update(context, g.id) { it.copy(inviteUntil = System.currentTimeMillis() + INVITE_MS) }
        return inviteLink(g.id, g.name, MyVoice.load(context).name)
    }

    data class Invite(val id: String, val name: String, val from: String)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun inviteLink(id: String, name: String, from: String) = "${JOIN_URL}#g=$id&n=${enc(name)}&f=${enc(from)}"

    private val INVITE = Regex("""tpinchasi\.github\.io/join/?#g=([A-Za-z0-9_-]{20,})(?:&n=([^&\s]*))?(?:&f=([^&\s]*))?""")

    /** An invitation in a link or a message's text. */
    fun invite(text: String): Invite? = INVITE.find(text)?.let { m ->
        fun dec(s: String?) = s?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }.orEmpty()
        Invite(m.groupValues[1], dec(m.groupValues[2]), dec(m.groupValues[3]))
    }

    /** "לא עכשיו" on an invitation: not offered again. */
    fun dismissInvite(context: Context, id: String) {
        prefs(context).edit().putStringSet("dismissed", prefs(context).getStringSet("dismissed", emptySet())!! + id).apply()
    }

    /** Invitations in messages of the last two weeks (someone else's, not the
     *  user's own), to groups not joined nor set aside: chat → invitation. */
    fun pendingInvites(context: Context, now: Long = System.currentTimeMillis()): List<Pair<String, Invite>> {
        val have = groups(context).map { it.id }.toSet()
        val dismissed = prefs(context).getStringSet("dismissed", emptySet())!!
        return Chats.all(context).flatMap { c ->
            c.messages.filter { it.sender != null && it.time >= now - 14 * 24 * 3600_000L }.mapNotNull { m -> invite(m.text)?.let { c.name to it } }
        }.filter { it.second.id !in have && it.second.id !in dismissed }.distinctBy { it.second.id }
    }

    /** Joins: writes the user in; the owner's app then shares the sheet with them. */
    fun join(context: Context, token: String, invite: Invite): Group {
        val email = GoogleAccess.account(context).orEmpty()
        val name = runCatching { SharedSheets.title(token, invite.id) }.getOrDefault(invite.name).ifBlank { "שיתוף" }
        SharedSheets.join(token, invite.id, SharedSheets.Member(email, MyVoice.load(context).name, System.currentTimeMillis()))
        val g = Group(invite.id, name, owner = false)
        add(context, g)
        SharingJob.schedule(context)
        later(context)
        return g
    }

    /** Leaves (a member) or ends (the owner: the sheet goes to Drive's trash) a group. */
    fun leave(context: Context, token: String?, g: Group) {
        if (token != null) runCatching {
            if (g.owner) SharedSheets.trash(token, g.id)
            else SharedSheets.leave(token, g.id, GoogleAccess.account(context).orEmpty())
        }.onFailure { Log.w(TAG, "couldn't leave ${g.name}", it) }
        forget(context, g.id)
    }

    // ---- The group's rule, and what's said.

    /** For the summary model: which of `items` each group's rule takes. */
    fun assignPrompt(groups: List<Group>, items: List<String>): Pair<String, String> {
        val system = "אתה עוזר לשתף משימות ואירועים בקבוצות, לפי הכללים שהמשתמש כתב לכל קבוצה. כותבים בעברית בלבד, בפורמט שמתבקש."
        val user = "הקבוצות והכללים שלהן:\n" + groups.mapIndexed { i, g -> "${i + 1}. ${g.name}: ${g.rule}" }.joinToString("\n") +
            "\n\nהפריטים:\n" + items.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n") +
            "\n\nלכל פריט, שורה אחת: \"פריט <מספר>: <מספרי הקבוצות שהכלל שלהן מתאים לו, מופרדים בפסיקים>\", או \"פריט <מספר>: אין\". " +
            "רק מה שהכלל אומר במפורש; בספק — אין."
        return system to user
    }

    /** The model's lines: item index → group indexes (0-based). */
    fun parseAssign(reply: String, items: Int, groups: Int): Map<Int, List<Int>> {
        val line = Regex("""פריט\s*(\d+)\s*[:：]\s*(.*)""")
        return reply.lines().mapNotNull { line.find(it.replace("**", "")) }.mapNotNull { m ->
            val i = m.groupValues[1].toInt() - 1
            val gs = Regex("""\d+""").findAll(m.groupValues[2]).map { it.value.toInt() - 1 }.filter { it in 0 until groups }.distinct().toList()
            if (i in 0 until items && gs.isNotEmpty()) i to gs else null
        }.toMap()
    }

    /** New tasks from a summary of `chat`: shared with the groups whose rule takes them. */
    fun assign(context: Context, s: Summarizer, chat: String, tasks: List<ChatTask>) {
        val ruled = groups(context).filter { it.rule.isNotBlank() }
        if (ruled.isEmpty() || tasks.isEmpty() || isChat(chat)) return
        val (system, user) = assignPrompt(ruled, tasks.map { t -> t.what + (t.at?.let { " (" + Dates.dayAndTime(it) + ")" } ?: "") })
        val picks = parseAssign(runCatching { s.ask(system, user, maxTokens = 120) }.getOrDefault(""), tasks.size, ruled.size)
        for ((i, gs) in picks) for (gi in gs) setPicked(context, ruled[gi].id, picked(context, ruled[gi].id) + taskRef(chat, tasks[i].id))
        if (picks.isNotEmpty()) {
            Log.i(TAG, "$chat: ${picks.size} shared by rule")
            later(context)
        }
    }

    // "שתף", "תשתף" (a final ף), "שתפי", "תשתפו", "לשתף".
    private val SAID = Regex("""(?:^|\s)(?:ו)?(?:ת?שתף|ת?שתפ(?:י|ו)|לשתף)\s+(?:את\s+)?(?:זה\s+)?עם\s+(?:ה|ב)?([^\s,.:]+)""")

    /** "…, ושתף עם הבית": the group named, and the words without it. */
    fun said(text: String, groups: List<Group>): Pair<Group, String>? {
        val m = SAID.find(text) ?: return null
        val word = m.groupValues[1]
        fun bare(s: String) = s.removePrefix("ה")
        val g = groups.firstOrNull { g -> g.name.split(Regex("""\s+""")).any { bare(it) == bare(word) } } ?: return null
        return g to text.removeRange(m.range).trim().trimEnd(',', '.', ' ')
    }
}

/** Every 15 minutes, with a network: what's shared, synced (Sharing). */
class SharingJob : JobService() {
    companion object {
        private const val ID = 5

        fun schedule(context: Context) {
            val job = JobInfo.Builder(ID, ComponentName(context, SharingJob::class.java))
                .setPeriodic(15 * 60_000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build()
            context.getSystemService(JobScheduler::class.java).schedule(job)
        }

        fun cancel(context: Context) = context.getSystemService(JobScheduler::class.java).cancel(ID)
    }

    override fun onStartJob(params: JobParameters): Boolean {
        // No group left: nothing to wake for.
        if (Sharing.groups(this).isEmpty()) {
            cancel(this)
            return false
        }
        Thread {
            runCatching { Sharing.syncAll(applicationContext) }.onFailure { Log.w("SharingJob", "sync failed", it) }
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}
