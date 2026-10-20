package io.github.tpinchasi.perfectspouse

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * A sharing group's sheet in Google (Sharing): made in the owner's Drive by
 * the app itself (Drive's per-file permission, "drive.file": nothing else
 * in Drive is touched), shared with the members' Google accounts without
 * Google emailing them, and read and written by every member's app
 * (Sheets). Two tabs: "items", a row per shared thing (SharedRow), and
 * "members", a row per member; and "מה זה", saying what the sheet is, for
 * whoever comes across it in Drive. Straight from the phone to Google.
 */
object SharedSheets {
    private const val SHEETS = "https://sheets.googleapis.com/v4/spreadsheets"
    private const val DRIVE = "https://www.googleapis.com/drive/v3/files"
    const val ITEMS = "items"
    const val MEMBERS = "members"
    val HEADER = listOf("id", "kind", "list", "what", "at", "timed", "due", "done", "by", "updated", "deleted")
    private val MEMBERS_HEADER = listOf("email", "name", "joined")
    private const val ABOUT = "מה זה"

    /** A member, as their app wrote itself in. */
    data class Member(val email: String, val name: String, val joined: Long)

    /** Makes the group's sheet; returns its id. */
    fun create(token: String, name: String, me: Member): String {
        val file = JSONObject(
            call("POST", "$DRIVE?fields=id", token, JSONObject().put("name", "IFocus · $name").put("mimeType", "application/vnd.google-apps.spreadsheet").toString()),
        )
        val id = file.getString("id")
        val first = JSONObject(call("GET", "$SHEETS/$id?fields=sheets.properties", token, null))
            .getJSONArray("sheets").getJSONObject(0).getJSONObject("properties").getInt("sheetId")
        val requests = JSONArray()
            .put(JSONObject().put("updateSheetProperties", JSONObject().put("properties", JSONObject().put("sheetId", first).put("title", ITEMS)).put("fields", "title")))
            .put(JSONObject().put("addSheet", JSONObject().put("properties", JSONObject().put("title", MEMBERS))))
            .put(JSONObject().put("addSheet", JSONObject().put("properties", JSONObject().put("title", ABOUT))))
        call("POST", "$SHEETS/$id:batchUpdate", token, JSONObject().put("requests", requests).toString())
        val about = "הגיליון הזה משמש את IFocus לשיתוף משימות, אירועים ורשימות בקבוצה ״$name״. " +
            "האפליקציה כותבת וקוראת אותו לבד; עדיף לא לשנות אותו ביד."
        batchUpdate(
            token, id,
            listOf("$ITEMS!A1" to listOf(HEADER), "$MEMBERS!A1" to listOf(MEMBERS_HEADER, me.row()), "'$ABOUT'!A1" to listOf(listOf(about))),
        )
        return id
    }

    /** The sheet's name in Drive, without "IFocus · ": the group's name. */
    fun title(token: String, id: String): String =
        JSONObject(call("GET", "$SHEETS/$id?fields=properties.title", token, null)).getJSONObject("properties").getString("title").removePrefix("IFocus · ")

    /** No access by link (an invitation of before 20.10.2026 opened one): only the members' accounts. */
    fun closeLink(token: String, id: String) {
        permissions(token, id).filter { it.optString("type") == "anyone" }.forEach { p ->
            call("DELETE", "$DRIVE/$id/permissions/${p.getString("id")}", token, null)
        }
    }

    /** Shared with these accounts (those not yet), without Google emailing them. */
    fun shareWith(token: String, id: String, emails: List<String>) {
        val have = permissions(token, id).map { it.optString("emailAddress").lowercase() }.toSet()
        emails.map { it.trim().lowercase() }.filter { it.isNotEmpty() && it !in have }.forEach { email ->
            call("POST", "$DRIVE/$id/permissions?sendNotificationEmail=false", token, JSONObject().put("type", "user").put("role", "writer").put("emailAddress", email).toString())
        }
    }

    private const val CLOSED = "closed"

    /** The group closed by its owner (Sharing.leave), for the others' apps: who, and when. */
    fun markClosed(token: String, id: String, by: String, at: Long) =
        batchUpdate(token, id, listOf("'$ABOUT'!A2:C2" to listOf(listOf(CLOSED, by, at.toString()))))

    /** Who closed the group (Sharing.leave); null: it's open. */
    fun closedMark(token: String, id: String): String? =
        rows(token, id, "'$ABOUT'!A2:C2").firstOrNull()?.takeIf { it.getOrNull(0) == CLOSED }?.let { it.getOrElse(1) { "" } }

    /** The group ended (its owner): the sheet to Drive's trash. */
    fun trash(token: String, id: String) {
        call("PATCH", "$DRIVE/$id", token, JSONObject().put("trashed", true).toString())
    }

    private fun permissions(token: String, id: String): List<JSONObject> {
        val a = JSONObject(call("GET", "$DRIVE/$id/permissions?fields=permissions(id,type,emailAddress,role)", token, null)).optJSONArray("permissions") ?: JSONArray()
        return (0 until a.length()).map { a.getJSONObject(it) }
    }

    fun members(token: String, id: String): List<Member> =
        rows(token, id, "$MEMBERS!A2:C").mapNotNull { r ->
            r.getOrNull(0)?.takeIf { it.contains('@') }?.let { Member(it, r.getOrElse(1) { "" }, r.getOrNull(2)?.toLongOrNull() ?: 0) }
        }

    /** Writes this member in (joining), unless they're there. */
    fun join(token: String, id: String, me: Member) {
        if (members(token, id).any { it.email.equals(me.email, ignoreCase = true) }) return
        append(token, id, MEMBERS, listOf(me.row()))
    }

    /** Leaving: the member's row goes (the owner then stops sharing with them). */
    fun leave(token: String, id: String, email: String) {
        val all = rows(token, id, "$MEMBERS!A2:C")
        val i = all.indexOfFirst { it.getOrNull(0).equals(email, ignoreCase = true) }
        if (i >= 0) batchUpdate(token, id, listOf("$MEMBERS!A${i + 2}:C${i + 2}" to listOf(listOf("", "", ""))))
    }

    /** The items, each with its row (from 2). */
    fun items(token: String, id: String): List<Pair<Int, SharedRow>> =
        rows(token, id, "$ITEMS!A2:K").mapIndexedNotNull { i, r -> SharedRow.of(r)?.let { i + 2 to it } }

    fun appendItems(token: String, id: String, rows: List<SharedRow>) {
        if (rows.isNotEmpty()) append(token, id, ITEMS, rows.map { it.cells() })
    }

    fun updateItems(token: String, id: String, rows: List<Pair<Int, SharedRow>>) {
        if (rows.isNotEmpty()) batchUpdate(token, id, rows.map { (n, r) -> "$ITEMS!A$n:K$n" to listOf(r.cells()) })
    }

    private fun Member.row() = listOf(email, name, joined.toString())

    private fun rows(token: String, id: String, range: String): List<List<String>> {
        val a = JSONObject(call("GET", "$SHEETS/$id/values/${encode(range)}?valueRenderOption=UNFORMATTED_VALUE", token, null)).optJSONArray("values") ?: return emptyList()
        return (0 until a.length()).map { i -> a.optJSONArray(i)?.let { r -> (0 until r.length()).map { r.optString(it) } }.orEmpty() }
    }

    private fun append(token: String, id: String, tab: String, rows: List<List<String>>) {
        val body = JSONObject().put("values", JSONArray(rows.map { JSONArray(it) }))
        // RAW: written as they are, never as a formula.
        call("POST", "$SHEETS/$id/values/${encode("$tab!A1")}:append?valueInputOption=RAW&insertDataOption=INSERT_ROWS", token, body.toString())
    }

    private fun batchUpdate(token: String, id: String, ranges: List<Pair<String, List<List<String>>>>) {
        val data = JSONArray(ranges.map { (range, rows) -> JSONObject().put("range", range).put("values", JSONArray(rows.map { JSONArray(it) })) })
        call("POST", "$SHEETS/$id/values:batchUpdate", token, JSONObject().put("valueInputOption", "RAW").put("data", data).toString())
    }

    private fun encode(range: String): String = URLEncoder.encode(range, "UTF-8").replace("+", "%20")

    private fun call(method: String, url: String, token: String, body: String?): String {
        val c = URL(url).openConnection() as HttpURLConnection
        // HttpURLConnection has no PATCH: Google takes it as a POST with the override.
        if (method == "PATCH") {
            c.requestMethod = "POST"
            c.setRequestProperty("X-HTTP-Method-Override", "PATCH")
        } else {
            c.requestMethod = method
        }
        c.connectTimeout = 20_000
        c.readTimeout = 30_000
        c.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        try {
            val code = c.responseCode
            if (code == 401) throw GoogleSheets.Expired()
            if (code == 403 || code == 404) {
                val message = runCatching { JSONObject(c.errorStream.bufferedReader().readText()).getJSONObject("error").optString("message") }.getOrNull()
                throw GoogleSheets.NotAllowed(message ?: "HTTP $code")
            }
            if (code !in 200..299) throw IOException("HTTP $code")
            return if (code == 204) "{}" else c.inputStream.bufferedReader().readText()
        } finally {
            c.disconnect()
        }
    }
}

/**
 * One shared thing, as a row of the group's sheet: a task, an event, or an
 * item of a shared list (`list`: "קניות" for the shopping list, else the
 * list's name). `by`: who added it; `updated`: when it last changed;
 * `deleted`: gone, for everyone. Times in epoch ms.
 */
data class SharedRow(
    val id: String,
    val kind: String,
    val list: String = "",
    val what: String,
    val at: Long? = null,
    val timed: Boolean = false,
    val due: Long? = null,
    val done: Boolean = false,
    val by: String = "",
    val updated: Long = 0,
    val deleted: Boolean = false,
) {
    /** What two copies are compared by: the same, nothing to do. */
    val hash: String get() = listOf(kind, list, what, at ?: "", timed, due ?: "", done, deleted).joinToString("|")

    fun cells(): List<String> = listOf(
        id, kind, list, what, at?.toString().orEmpty(), if (timed) "1" else "", due?.toString().orEmpty(),
        if (done) "1" else "", by, updated.toString(), if (deleted) "1" else "",
    )

    companion object {
        const val TASK = "task"
        const val EVENT = "event"
        const val ITEM = "item"
        /** The shopping list's name in the sheet. */
        const val SHOPPING = "קניות"

        private fun flag(s: String?) = s != null && s.isNotBlank() && s != "0" && !s.equals("false", ignoreCase = true)

        fun of(cells: List<String>): SharedRow? {
            val id = cells.getOrNull(0)?.trim().orEmpty()
            val kind = cells.getOrNull(1)?.trim().orEmpty()
            if (id.isEmpty() || kind !in setOf(TASK, EVENT, ITEM)) return null
            return SharedRow(
                id, kind, cells.getOrElse(2) { "" }, cells.getOrElse(3) { "" },
                cells.getOrNull(4)?.trim()?.toLongOrNull(), flag(cells.getOrNull(5)), cells.getOrNull(6)?.trim()?.toLongOrNull(),
                flag(cells.getOrNull(7)), cells.getOrElse(8) { "" }, cells.getOrNull(9)?.trim()?.toLongOrNull() ?: 0, flag(cells.getOrNull(10)),
            )
        }
    }
}
