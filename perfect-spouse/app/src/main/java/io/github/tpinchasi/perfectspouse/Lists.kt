package io.github.tpinchasi.perfectspouse

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ListItem(val id: Long, val text: String, val done: Boolean = false)

data class FixedList(val id: Long, val name: String, val items: List<ListItem> = emptyList()) {
    val open: List<ListItem> get() = items.filter { !it.done }
}

/**
 * The user's own fixed lists ("לפני שבת": flowers, challah…), beside the
 * shopping list (Shopping) on משימות: the designer's "משימות קבועות"
 * (17.10.2026). A checklist kept as it is: what's ticked stays ticked until
 * the list is started over, for a list used again and again.
 */
object Lists {
    private fun file(context: Context) = File(context.filesDir, "lists.json")

    @Synchronized
    fun all(context: Context): List<FixedList> = runCatching {
        val a = JSONArray(file(context).readText())
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val items = o.optJSONArray("items") ?: JSONArray()
            FixedList(
                o.getLong("id"), o.getString("name"),
                (0 until items.length()).map { j ->
                    val it = items.getJSONObject(j)
                    ListItem(it.getLong("id"), it.getString("text"), it.optBoolean("done"))
                },
            )
        }
    }.getOrDefault(emptyList())

    fun get(context: Context, id: Long): FixedList? = all(context).firstOrNull { it.id == id }

    @Synchronized
    private fun write(context: Context, lists: List<FixedList>) {
        val a = JSONArray(lists.map { l ->
            JSONObject().put("id", l.id).put("name", l.name).put("items", JSONArray(l.items.map {
                JSONObject().put("id", it.id).put("text", it.text).put("done", it.done)
            }))
        })
        val tmp = File(file(context).path + ".tmp")
        tmp.writeText(a.toString())
        tmp.renameTo(file(context))
    }

    @Synchronized
    private fun update(context: Context, id: Long, change: (FixedList) -> FixedList?) =
        write(context, all(context).mapNotNull { if (it.id == id) change(it) else it })

    @Synchronized
    fun create(context: Context, name: String): FixedList {
        val l = FixedList(System.currentTimeMillis(), name.trim())
        write(context, all(context) + l)
        return l
    }

    fun rename(context: Context, id: Long, name: String) = update(context, id) { it.copy(name = name.trim()) }

    fun delete(context: Context, id: Long) = update(context, id) { null }

    /** Brings back a list deleted ("לבטל"). */
    @Synchronized
    fun restore(context: Context, list: FixedList) = write(context, all(context).filter { it.id != list.id } + list)

    fun add(context: Context, id: Long, texts: List<String>) = update(context, id) { l ->
        var next = (l.items.maxOfOrNull { it.id } ?: 0) + 1
        l.copy(items = l.items + texts.map { it.trim() }.filter { it.isNotEmpty() }.map { ListItem(next++, it) })
    }

    fun setDone(context: Context, id: Long, item: Long, done: Boolean) =
        update(context, id) { l -> l.copy(items = l.items.map { if (it.id == item) it.copy(done = done) else it }) }

    fun remove(context: Context, id: Long, item: Long) =
        update(context, id) { l -> l.copy(items = l.items.filter { it.id != item }) }

    /** Everything unticked, for the list's next round. */
    fun startOver(context: Context, id: Long) = update(context, id) { l -> l.copy(items = l.items.map { it.copy(done = false) }) }
}
