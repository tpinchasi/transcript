package io.github.tpinchasi.perfectspouse

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Writing the user's name into a cell of a Google sheet, with their Google
 * account's permission (GoogleAccess), for signing up for a turn (SignUps):
 * the cell is read first and written only if it's empty, then read again to
 * see it holds the name — two parents taking the same turn at once can't
 * both have it, and the second is told. Nothing else is written or deleted;
 * "לבטל" clears only a cell still holding what was written. Straight to
 * Google's Sheets service from the phone. (18.10.2026)
 */
object GoogleSheets {
    /** Google's permission to see and edit the user's sheets: there's none for one sheet. */
    const val SCOPE = "https://www.googleapis.com/auth/spreadsheets"
    private const val API = "https://sheets.googleapis.com/v4/spreadsheets"

    /** The token is no longer good: get another (GoogleAccess) and try again. */
    class Expired : IOException("token expired")
    /** Google says no: the sheet isn't editable by the user's account (or not by link). */
    class NotAllowed(message: String) : IOException(message)

    sealed class Outcome {
        object Done : Outcome()
        /** Someone else's name is there already. */
        data class Taken(val by: String) : Outcome()
        /** Written, but read back it isn't there. */
        object NotKept : Outcome()
    }

    private val ID = Regex("""docs\.google\.com/spreadsheets/(?:u/\d+/)?d/([A-Za-z0-9_-]{20,})""")

    /** A sheet's id, from its link; a link to a sheet published to the web ("/d/e/…") has none to write to. */
    fun id(url: String): String? = ID.find(url)?.groupValues?.get(1)

    /** Signs up: `text` into `range` (SignUps.a1) of sheet `id`, if it's empty. */
    fun signUp(token: String, id: String, range: String, text: String): Outcome {
        val now = cell(token, id, range)
        if (now.isNotBlank()) return if (same(now, text)) Outcome.Done else Outcome.Taken(now)
        write(token, id, range, text)
        val after = cell(token, id, range)
        return when {
            same(after, text) -> Outcome.Done
            after.isNotBlank() -> Outcome.Taken(after)
            else -> Outcome.NotKept
        }
    }

    /** "לבטל": empties `range` if it still holds `text`; false if it holds something else. */
    fun undo(token: String, id: String, range: String, text: String): Boolean {
        val now = cell(token, id, range)
        if (now.isBlank()) return true
        if (!same(now, text)) return false
        call("POST", "$API/$id/values/${encode(range)}:clear", token, "{}")
        return true
    }

    private fun same(a: String, b: String) = a.trim() == b.trim()

    fun cell(token: String, id: String, range: String): String =
        valueOf(call("GET", "$API/$id/values/${encode(range)}?valueRenderOption=FORMATTED_VALUE", token, null))

    private fun write(token: String, id: String, range: String, text: String) {
        val body = JSONObject().put("range", range).put("majorDimension", "ROWS").put("values", JSONArray().put(JSONArray().put(text)))
        // RAW: written as it is, never as a formula.
        call("PUT", "$API/$id/values/${encode(range)}?valueInputOption=RAW", token, body.toString())
    }

    /** The value in a values response: `{"range":…,"values":[["x"]]}`, or "" if there's none. */
    internal fun valueOf(json: String): String =
        JSONObject(json).optJSONArray("values")?.optJSONArray(0)?.optString(0).orEmpty()

    /** A range in a URL's path: spaces as %20, and the tab's quotes and "!" escaped. */
    internal fun encode(range: String): String = URLEncoder.encode(range, "UTF-8").replace("+", "%20")

    private fun call(method: String, url: String, token: String, body: String?): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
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
            if (code == 401) throw Expired()
            if (code == 403 || code == 404) {
                val message = runCatching { JSONObject(c.errorStream.bufferedReader().readText()).getJSONObject("error").optString("message") }.getOrNull()
                throw NotAllowed(message ?: "HTTP $code")
            }
            if (code !in 200..299) throw IOException("HTTP $code")
            return c.inputStream.bufferedReader().readText()
        } finally {
            c.disconnect()
        }
    }
}
