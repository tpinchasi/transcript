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
 * what the user accepts of what the group's rule suggests, in the user's
 * words ("מה לשתף כאן", read by the summary model: [rulePrompt]; nothing is
 * shared by a rule without a tap, 20.10.2026). What others
 * share comes in as tasks of the group (chat "<name> · משותף"), into the
 * shopping list, or into a list of the same name.
 *
 * A change goes both ways, three-way ([plan]): each row is compared with how
 * it was at the last sync; the side that changed wins; both changed, the
 * sheet's, but done on either side stays done. Deleted anywhere, deleted
 * everywhere.
 *
 * Joining: the owner invites people by their Google address (kept with the
 * person, ContactProfile.email): the sheet is shared with those accounts
 * only, and the link (in a message, or as a QR code) just tells the
 * invited app which sheet. Until 20.10.2026 an invitation opened the sheet
 * to anyone with the link for two days; the owner's sync closes any such
 * link still open.
 */
object Sharing {
    private const val TAG = "Sharing"
    const val MAX_GROUPS = 4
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
        /** The Google addresses invited (owner): the sheet is shared with them, joined or not. */
        val invited: List<String> = emptyList(),
        val syncedAt: Long = 0,
        /** What went wrong the last time, in the user's words. */
        val error: String? = null,
        /** Closed by its owner (not ours), when this phone found out; 0: open. */
        val closedAt: Long = 0,
        /** Who closed it, as the sheet says; "" not known (the sheet was just gone). */
        val closedBy: String = "",
    ) {
        val closed: Boolean get() = closedAt > 0

        /** The scopes its sync needs: Drive's per-file one, for the sheet the owner's app made and the others picked. */
        val scopes: List<String> get() = GoogleAccess.SHARING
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
                (o.optJSONArray("invited") ?: JSONArray()).let { a -> (0 until a.length()).map { a.getString(it) } },
                // Saved before 0.9.25 in the old words: the new ones (round 3, K1, K2).
                o.optLong("syncedAt"), o.optString("error").takeIf { it.isNotEmpty() }?.let { if (it.startsWith("אין גישה לגיליון של הקבוצה")) NO_ACCESS else it },
                o.optLong("closedAt"), o.optString("closedBy"),
            )
        }
    }.getOrDefault(emptyList())

    fun group(context: Context, id: String): Group? = groups(context).firstOrNull { it.id == id }

    @Synchronized
    private fun write(context: Context, groups: List<Group>) {
        val a = JSONArray(groups.map { g ->
            JSONObject().put("id", g.id).put("name", g.name).put("owner", g.owner).put("rule", g.rule)
                .put("members", JSONArray(g.members.map { JSONObject().put("email", it.email).put("name", it.name).put("joined", it.joined) }))
                .put("invited", JSONArray(g.invited)).put("syncedAt", g.syncedAt).put("error", g.error ?: "")
                .put("closedAt", g.closedAt).put("closedBy", g.closedBy)
        })
        prefs(context).edit().putString("groups", a.toString()).apply()
    }

    @Synchronized
    fun update(context: Context, id: String, change: (Group) -> Group) = write(context, groups(context).map { if (it.id == id) change(it) else it })

    @Synchronized
    private fun add(context: Context, g: Group) = write(context, groups(context).filter { it.id != g.id } + g)

    /** Gone from this phone: the group, what came from it, and what was picked for it. Its chat
     *  is deleted outside this object's lock: Chats' lock is taken before it elsewhere (Chats.delete
     *  → Reminders.sync → [later]), and the two in the other order hung the app (8.11.2026). */
    fun forget(context: Context, id: String) {
        val g = synchronized(this) {
            group(context, id)?.also { write(context, groups(context).filter { it.id != id }) }
        } ?: return
        applying = true
        try {
            Chats.delete(context, chatName(g))
        } finally {
            applying = false
        }
        prefs(context).edit().remove("links:$id").remove("base:$id").remove("picked:$id").remove("ruleChecked:$id").remove("ruleFound:$id")
            .remove("suggested:$id").remove("declined:$id").apply()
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

    /**
     * Why a call to Google failed, for the user: creating a group said only
     * "אין אינטרנט?" whatever happened, and on the S25 (19.10.2026) it was
     * online, approved, and still failed — Google's own reason was lost.
     */
    fun reason(e: Throwable): String {
        val m = e.message.orEmpty()
        return when {
            e is GoogleSheets.Expired -> "האישור של Google פג. אפשר לנסות שוב."
            e is GoogleSheets.NotAllowed && (m.contains("has not been used") || m.contains("is disabled") || m.contains("SERVICE_DISABLED") || m.contains("accessNotConfigured")) ->
                "Google Drive עוד לא מופעל לאפליקציה (בצד של המפתח). Google: $m"
            e is GoogleSheets.NotAllowed && (m.contains("insufficient", ignoreCase = true) || m.contains("scope", ignoreCase = true)) ->
                "חסר אישור ל-Google Drive. אפשר לנסות שוב, ובמסך של Google לסמן גם את Drive."
            e is GoogleSheets.NotAllowed -> "Google סירב: $m"
            e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.SocketTimeoutException -> "אין חיבור לאינטרנט, או ש-Google לא ענה. אפשר לנסות שוב."
            m.startsWith("HTTP ") -> "Google החזיר שגיאה ($m). אפשר לנסות שוב."
            else -> "משהו השתבש" + (m.takeIf { it.isNotBlank() }?.let { ": $it" } ?: ".")
        }
    }

    /** Every group, with the user's Google permission as it is (no screens: in the background). */
    fun syncAll(context: Context) {
        for (g in groups(context).filter { !it.closed }) {
            val token = runCatching {
                kotlinx.coroutines.runBlocking { GoogleAccess.authorize(context, g.scopes) }
            }.getOrNull()?.takeIf { !it.hasResolution() }?.accessToken
            if (token == null) {
                update(context, g.id) { it.copy(error = "צריך לאשר שוב את Google") }
                continue
            }
            try {
                sync(context, g, token)
            } catch (e: GoogleSheets.Expired) {
                kotlinx.coroutines.runBlocking { GoogleAccess.forget(context, token) }
            } catch (e: GoogleSheets.NotAllowed) {
                Log.w(TAG, "${g.name}: not allowed", e)
                // The sheet gone, or the user out of it; else Google's reason (Drive off, no Drive permission).
                val m = e.message.orEmpty()
                // The per-file permission didn't cover it (or lapsed): "לאשר שוב" on the group's page shows Google's picker.
                GoogleAccess.ungrant(context, g.id)
                // A member's sheet deleted for good (its owner's trash emptied): the group is over.
                if (!g.owner && m.contains("not found", ignoreCase = true)) { closedHere(context, g, ""); continue }
                update(context, g.id) { it.copy(error = if (m.contains("not found", ignoreCase = true) || m.contains("permission", ignoreCase = true)) NO_ACCESS else reason(e)) }
            } catch (e: Exception) {
                Log.w(TAG, "${g.name}: sync failed", e)
                update(context, g.id) { it.copy(error = "לא הצלחנו לסנכרן: " + reason(e)) }
            }
        }
        Jobs.changes.value++
    }

    /**
     * One sync at a time. Not this object's lock, which [groups] takes: a
     * sync holds it for its calls to Google and while it reads the chats
     * (collect → Chats.load), and with "להפסיק לנטר" deleting a chat on the
     * screen (Chats.delete, holding Chats' lock, → Reminders.sync → [later]
     * → [groups]) each waited for the other and the app hung (an S25 Ultra,
     * 8.11.2026).
     */
    private val syncing = Any()

    fun sync(context: Context, g: Group, token: String) = synchronized(syncing) { syncLocked(context, g, token) }

    private fun syncLocked(context: Context, g: Group, token: String) {
        val now = System.currentTimeMillis()
        val me = MyVoice.load(context).name.ifBlank { GoogleAccess.account(context)?.substringBefore('@').orEmpty() }
        // Closed by its owner (Sharing.leave): this phone's members don't sync any more, and are asked.
        if (!g.owner) SharedSheets.closedMark(token, g.id)?.let { by -> closedHere(context, g, by); return }
        val members = SharedSheets.members(token, g.id)
        if (g.owner) {
            // Only the members' accounts (invited, or joined): no access by link, an earlier version's included.
            SharedSheets.closeLink(token, g.id)
            SharedSheets.shareWith(token, g.id, members.map { it.email }.filter { !it.equals(GoogleAccess.account(context), ignoreCase = true) })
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
        update(context, g.id) { it.copy(members = members, syncedAt = now, error = null) }
        Log.i(TAG, "${g.name}: +${p.createHere.size} ~${p.updateHere.size} -${p.deleteHere.size} here; +${p.append.size} ~${p.update.size} there")
    }

    // ---- Making, inviting, joining.

    /** A new group, its sheet made in the user's Drive. */
    fun create(context: Context, token: String, name: String, rule: String): Group {
        val email = GoogleAccess.account(context).orEmpty()
        val me = SharedSheets.Member(email, MyVoice.load(context).name, System.currentTimeMillis())
        val id = SharedSheets.create(token, name.trim(), me)
        // Made by the app: Drive's per-file permission covers it without picking.
        GoogleAccess.grant(context, id)
        val g = Group(id, name.trim(), owner = true, rule = rule.trim(), members = listOf(me))
        add(context, g)
        SharingJob.schedule(context)
        checkRules(context)
        return g
    }

    /** Invites these Google accounts: the sheet shared with them (without Google emailing
     *  them), remembered as invited; returns the link that tells their app which sheet. */
    fun invite(context: Context, token: String, g: Group, emails: List<String>): String {
        val add = emails.map { it.trim().lowercase() }.filter { isEmail(it) }.distinct()
        SharedSheets.shareWith(token, g.id, add)
        update(context, g.id) { it.copy(invited = (it.invited + add).distinct()) }
        return inviteLink(g.id, g.name, MyVoice.load(context).name)
    }

    /** Looks like an address Google could have an account for. */
    fun isEmail(s: String): Boolean = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]{2,}$").matches(s.trim())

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
        GoogleAccess.grant(context, invite.id)
        val g = Group(invite.id, name, owner = false)
        add(context, g)
        SharingJob.schedule(context)
        later(context)
        return g
    }

    /** Leaves (a member) or ends (the owner: the sheet goes to Drive's trash) a group. */
    fun leave(context: Context, token: String?, g: Group) {
        if (token != null) runCatching {
            if (g.owner) {
                // The others' apps read it at their next sync, and ask what to do with what's theirs from it.
                SharedSheets.markClosed(token, g.id, MyVoice.load(context).name.ifBlank { GoogleAccess.account(context).orEmpty() }, System.currentTimeMillis())
                SharedSheets.trash(token, g.id)
            } else SharedSheets.leave(token, g.id, GoogleAccess.account(context).orEmpty())
        }.onFailure { Log.w(TAG, "couldn't leave ${g.name}", it) }
        forget(context, g.id)
    }

    // ---- A group its owner closed, on the others' phones.

    /**
     * Asked for (20.10.2026): when the owner deleted a group, the others'
     * apps went on syncing with its sheet in the owner's trash (Google keeps
     * it open to them until it's deleted for good, 30 days on), unaware; then
     * said only that there's no access. Now the owner's app marks the sheet
     * closed first (SharedSheets.markClosed); a member's next sync finds it
     * (or the sheet gone), stops syncing, tells them, and asks: keep what
     * others shared in it, as their own, or delete it ([settleClosed]).
     */
    private fun closedHere(context: Context, g: Group, by: String) {
        if (g.closed) return
        update(context, g.id) { it.copy(closedAt = System.currentTimeMillis(), closedBy = by, error = null) }
        Log.i(TAG, "${g.name}: closed by its owner")
        Jobs.changes.value++
        // Its line on home says so too; notified only if notifications are on (round 3, L6).
        if (Settings.notifies(context)) runCatching {
            TranscribeService.createChannels(context)
            val open = android.app.PendingIntent.getActivity(
                context, g.id.hashCode(), android.content.Intent(context, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                android.app.PendingIntent.FLAG_IMMUTABLE,
            )
            val n = android.app.Notification.Builder(context, TranscribeService.CHANNEL_DONE)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(context.getColor(R.color.launcher_bg))
                .setContentTitle("״${g.name}״ נסגרה")
                .setContentText((if (by.isNotBlank()) Dates.bidi(by) + " סגר/ה את קבוצת השיתוף. " else "קבוצת השיתוף נסגרה. ") + "לבחור מה לעשות עם מה ששותף בה.")
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
            context.getSystemService(android.app.NotificationManager::class.java).notify(3_000_000 + (g.id.hashCode() and 0xFFFF), n)
        }
    }

    /** How many tasks and events others shared in `g` are on this phone. */
    fun fromOthers(context: Context, g: Group): Int = Chats.load(context, chatName(g))?.tasks.orEmpty().count { !it.done }

    /** The user's answer for a closed group: `keep`, what others shared in it becomes the user's
     *  own (their reminders, "התזכורות שלי"); else it's deleted with the group. Theirs stays theirs. */
    fun settleClosed(context: Context, gid: String, keep: Boolean) {
        val g = group(context, gid) ?: return
        val theirs = Chats.load(context, chatName(g))?.tasks.orEmpty()
        // The group's chat goes first (its alarms with it), then what's kept, under the user's own.
        forget(context, gid)
        if (keep && theirs.isNotEmpty()) {
            val before = Chats.load(context, Reminders.SELF)?.tasks.orEmpty()
            val after = Chats.update(context, Reminders.SELF) { c -> c.copy(tasks = c.tasks + theirs.map { it.copy(source = "") }) }.tasks
            Reminders.sync(context, Reminders.SELF, before, after)
        }
        Jobs.changes.value++
    }

    // ---- The group's rule, and what's said.

    /**
     * For the summary model: which of `items` a group's rule takes, each
     * asked yes or no, one group at a time. Asked for the groups' numbers
     * per item ("פריט 3: 1"), the model wrote the group's number for every
     * item when there was one group: all were shared, whatever the rule
     * (gemma 4 E4B on llama.cpp, 19.10.2026: 40 wrong of 40 not in the
     * rule, 3 rules × 11 items × 2). Yes or no, at temperature 0: 2 wrong
     * (an eye doctor's appointment, for "אירועים ותשלומים של הכיתה של
     * נועה") and none missed, of 66.
     */
    fun rulePrompt(rule: String, items: List<String>): Pair<String, String> {
        val system = "אתה עוזר לשתף משימות ואירועים עם קבוצה, לפי כלל שהמשתמש כתב. כותבים בעברית בלבד, בפורמט שמתבקש."
        val user = "הכלל של הקבוצה: \"$rule\"\n\nהפריטים:\n" + items.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n") +
            "\n\nלכל פריט בנפרד: האם הנושא שלו הוא בדיוק מה שהכלל מתאר? משימה או אירוע אישיים של המשתמש, או של מישהו שהכלל לא מזכיר, אינם בכלל — " +
            "גם אם מי שביקש אותם הוא בן משפחה. כתוב שורה לכל פריט: \"פריט <מספר>: כן\" או \"פריט <מספר>: לא\". בספק — לא."
        return system to user
    }

    /** The items the model said yes to (0-based). */
    fun parseRule(reply: String, items: Int): Set<Int> =
        Regex("""פריט\s*(\d+)\s*[:：]\s*כן""").findAll(reply.replace("**", "")).map { it.groupValues[1].toInt() - 1 }.filter { it in 0 until items }.toSet()

    /** Which of `items` (as [describe] writes them) `rule` takes, [CHECK_BATCH] at a time. */
    private fun ruleTakes(s: Summarizer, rule: String, items: List<String>): Set<Int> =
        items.chunked(CHECK_BATCH).flatMapIndexed { b, batch ->
            val (system, user) = rulePrompt(rule, batch)
            parseRule(s.ask(system, user, maxTokens = 12 * batch.size, temperature = 0f), batch.size).map { b * CHECK_BATCH + it }
        }.toSet()

    /** Its sheet gone, or the user taken out of it: the designer's words (UX review round 3, 27.10.2026: K1, K2). */
    const val NO_ACCESS = "משהו בהגדרות הקבוצה השתבש\nאפשר ליצור קבוצה חדשה או לפנות ליוצר הקבוצה"

    /** New tasks from a summary of `chat`: suggested to the groups whose rule takes them. */
    fun assign(context: Context, s: Summarizer, chat: String, tasks: List<ChatTask>) {
        val ruled = groups(context).filter { it.rule.isNotBlank() }
        val open = tasks.filter { !it.done && !it.cancelled }
        if (ruled.isEmpty() || open.isEmpty() || isChat(chat)) return
        for (g in ruled) {
            val takes = runCatching { ruleTakes(s, g.rule, open.map { describe(chat, it) }) }
                .onFailure { Log.w(TAG, "${g.name}: rule not asked", it) }.getOrDefault(emptySet())
            if (takes.isNotEmpty()) suggest(context, g.id, takes.map { taskRef(chat, open[it].id) })
        }
    }

    // ---- What a rule suggests, and what the user does with it.

    /**
     * A rule only suggests (20.10.2026): put ten at a time in a different
     * order, the model got about 1 in 8 wrong each way (shared an eye
     * doctor's appointment for "הכיתה של נועה", missed a parents' meeting
     * for "הילדים והבית"). So what it takes is offered — on the group's
     * page, on בקרוב, and on the summary's notification — and shared only
     * when the user says so; what they untick isn't offered again.
     */
    private fun refSet(context: Context, key: String): Set<String> = prefs(context).getStringSet(key, emptySet())!!.toSet()

    /** Suggested to group `gid`, unless shared already or declined. */
    fun suggest(context: Context, gid: String, add: Collection<String>) {
        val fresh = add.toSet() - picked(context, gid) - refSet(context, "declined:$gid") - links(context, gid).values.toSet()
        if (fresh.isEmpty()) return
        prefs(context).edit().putStringSet("suggested:$gid", refSet(context, "suggested:$gid") + fresh).apply()
        Log.i(TAG, "${group(context, gid)?.name}: ${fresh.size} suggested")
        Jobs.changes.value++
    }

    /** A task or an event a rule suggests, as the user sees it. */
    data class Suggestion(val ref: String, val chat: String, val task: ChatTask)

    /** What's suggested to `gid` and still worth it: not shared yet, not done, not over. */
    fun suggestions(context: Context, gid: String, now: Long = System.currentTimeMillis()): List<Suggestion> {
        val shared = picked(context, gid)
        return refSet(context, "suggested:$gid").filter { it !in shared }.mapNotNull { ref ->
            val parts = ref.split(SEP)
            if (parts.size != 3 || parts[0] != "t") return@mapNotNull null
            val t = Chats.load(context, parts[1])?.tasks?.firstOrNull { it.id.toString() == parts[2] } ?: return@mapNotNull null
            if (t.done || t.cancelled || (t.event && (t.at ?: 0) < now - 3600_000L)) null else Suggestion(ref, parts[1], t)
        }.sortedBy { it.task.at ?: it.task.due ?: Long.MAX_VALUE }
    }

    /** The user's answer: `yes` shared with the group; `no` not suggested again. */
    fun answer(context: Context, gid: String, yes: Collection<String>, no: Collection<String>) {
        if (yes.isNotEmpty()) setPicked(context, gid, picked(context, gid) + yes)
        prefs(context).edit()
            .putStringSet("suggested:$gid", refSet(context, "suggested:$gid") - yes.toSet() - no.toSet())
            .putStringSet("declined:$gid", refSet(context, "declined:$gid") + no)
            .apply()
        Jobs.changes.value++
        if (yes.isNotEmpty()) later(context)
    }

    /** Of `refs` (a summary's new tasks), what's suggested to each group: the notification's buttons. */
    fun suggestedAmong(context: Context, refs: Collection<String>): List<Pair<Group, List<String>>> =
        groups(context).mapNotNull { g ->
            val mine = refSet(context, "suggested:${g.id}")
            refs.filter { it in mine }.takeIf { it.isNotEmpty() }?.let { g to it }
        }

    // ---- A rule set or changed: what's already there, checked against it.

    /**
     * Asked for (19.10.2026): a group's rule looked only at new tasks, from
     * the summaries after it was written; what was already saved and fits it
     * was left out. When a rule is set or changed, the open tasks and the
     * events not over are put to the summary model with it, and what it takes
     * is suggested. Done once per rule ("ruleChecked:<id>"); cut short (the
     * app closed), it's done again when the app opens.
     */
    @Volatile
    var checking: String? = null
        private set
    private val checker = Executors.newSingleThreadExecutor()
    private val checkQueued = java.util.concurrent.atomic.AtomicBoolean(false)
    private const val CHECK_BATCH = 10

    /** What a rule is checked against: open tasks, and events not over
     *  (an hour's grace), from every chat but the groups' own. */
    fun candidates(chats: List<Chat>, now: Long): List<Pair<String, ChatTask>> =
        chats.filterNot { isChat(it.name) }.flatMap { c ->
            c.tasks.filter { t -> !t.done && !t.cancelled && (!t.event || (t.at ?: 0) >= now - 3600_000L) }.map { c.name to it }
        }

    /** An item as the model reads it: whose, what, when, and where it came from. */
    fun describe(chat: String, t: ChatTask): String =
        (if (t.who.isBlank() || t.who == "אני") "" else t.who + ": ") + t.what +
            ((t.at ?: t.due)?.let { " (" + Dates.dayAndTime(it) + ")" } ?: "") + " — מ" + chat

    /** How many of what was already there the rule found, when it was checked; null: not checked (this rule). */
    fun foundCount(context: Context, g: Group): Int? =
        if (g.rule.isNotBlank() && prefs(context).getString("ruleChecked:${g.id}", null) == g.rule) prefs(context).getInt("ruleFound:${g.id}", 0) else null

    /** The groups whose rule isn't checked yet (new, changed, or cut short): checked in the background. */
    fun checkRules(context: Context) {
        val app = context.applicationContext
        fun due() = groups(app).filter { it.rule.isNotBlank() && foundCount(app, it) == null }
        if (due().isEmpty() || Models.summaryModelFile(app) == null || !checkQueued.compareAndSet(false, true)) return
        checker.execute {
            checkQueued.set(false)
            for (g in due()) runCatching { checkRule(app, g) }.onFailure { Log.w(TAG, "${g.name}: rule check failed", it) }
            checking = null
            Jobs.changes.value++
        }
    }

    private fun checkRule(context: Context, g: Group) {
        val file = Models.summaryModelFile(context) ?: return
        checking = g.id
        Jobs.changes.value++
        val skip = picked(context, g.id) + links(context, g.id).values + refSet(context, "declined:${g.id}") + refSet(context, "suggested:${g.id}")
        val items = candidates(Chats.all(context), System.currentTimeMillis()).filter { (chat, t) -> taskRef(chat, t.id) !in skip }
        val s = Summarizer(context, file, Device.summaryThreads())
        var found = 0
        for (batch in items.chunked(CHECK_BATCH)) {
            // Changed meanwhile, or the group gone: checked again with the new rule.
            if (group(context, g.id)?.rule != g.rule) return
            val refs = ruleTakes(s, g.rule, batch.map { (chat, t) -> describe(chat, t) }).map { i -> taskRef(batch[i].first, batch[i].second.id) }
            suggest(context, g.id, refs)
            found += refs.size
        }
        prefs(context).edit().putString("ruleChecked:${g.id}", g.rule).putInt("ruleFound:${g.id}", found).apply()
        Log.i(TAG, "${g.name}: rule checked against ${items.size} items, $found suggested")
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

/** "לשתף עם ״X״" on a summary's notification (TranscribeService.shareActions): what the
 *  group's rule suggested, shared; the notification goes. Synced within 15 minutes (SharingJob). */
class SharingReceiver : android.content.BroadcastReceiver() {
    companion object {
        const val ACTION_SHARE = "io.github.tpinchasi.perfectspouse.SHARE_SUGGESTED"
        const val EXTRA_GROUP = "group"
        const val EXTRA_REFS = "refs"
        const val EXTRA_NOTIFICATION = "notification"
    }

    override fun onReceive(context: Context, intent: android.content.Intent) {
        if (intent.action != ACTION_SHARE) return
        val gid = intent.getStringExtra(EXTRA_GROUP) ?: return
        val refs = intent.getStringArrayExtra(EXTRA_REFS)?.toList().orEmpty()
        Sharing.answer(context, gid, refs, emptyList())
        context.getSystemService(android.app.NotificationManager::class.java).cancel(intent.getIntExtra(EXTRA_NOTIFICATION, 0))
    }
}
