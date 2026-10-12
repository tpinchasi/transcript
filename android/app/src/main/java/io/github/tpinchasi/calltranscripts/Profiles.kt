package io.github.tpinchasi.calltranscripts

import android.content.Context
import org.json.JSONObject

/** What the user tells the app about one of their contacts, in their own
 *  words, to steer that contact's summaries (Summarizer.summarizeChat). */
data class ContactProfile(
    /** Who they are: "my accountant, handles the company's taxes". */
    val about: String = "",
    /** What summaries should cover: "only money and deadlines". */
    val focus: String = "",
    /** What to be reminded about: "payments I have to make, documents they ask for". */
    val remind: String = "",
) {
    val isEmpty: Boolean get() = about.isBlank() && focus.isBlank() && remind.isBlank()
}

/** Contact profiles, by contact name (as in Settings.autoContacts). */
object Profiles {
    private fun prefs(context: Context) = context.getSharedPreferences("profiles", Context.MODE_PRIVATE)

    fun load(context: Context, name: String): ContactProfile =
        prefs(context).getString(name, null)?.let { s ->
            runCatching {
                JSONObject(s).let { o -> ContactProfile(o.optString("about"), o.optString("focus"), o.optString("remind")) }
            }.getOrNull()
        } ?: ContactProfile()

    fun save(context: Context, name: String, p: ContactProfile) {
        val e = prefs(context).edit()
        if (p.isEmpty) e.remove(name)
        else e.putString(name, JSONObject().put("about", p.about.trim()).put("focus", p.focus.trim()).put("remind", p.remind.trim()).toString())
        e.apply()
    }
}
