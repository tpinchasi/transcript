package io.github.tpinchasi.perfectspouse

import android.content.Context
import org.json.JSONObject

/** What the user tells the app about one of the people they follow, in their
 *  own words, to steer that person's summaries (Summarizer). */
data class ContactProfile(
    /** Who they are: "אשתי. עובדת בהייטק, ויש לנו שני ילדים". Goes into the
     *  summary prompt: without it, the model sometimes gave a reminder to the
     *  wrong person (Call Transcripts' README). */
    val about: String = "",
    /** What summaries should cover: "only money and deadlines". */
    val focus: String = "",
    /** What to be reminded about: "payments I have to make, documents they ask for". */
    val remind: String = "",
    /** "אשתי", "אמא", … as chosen when they were added (RelationshipChips). */
    val relationship: String = "",
) {
    val isEmpty: Boolean get() = about.isBlank() && focus.isBlank() && remind.isBlank()
}

/** Profiles, by the person's name (as in Settings.autoContacts). */
object Profiles {
    private fun prefs(context: Context) = context.getSharedPreferences("profiles", Context.MODE_PRIVATE)

    fun load(context: Context, name: String): ContactProfile =
        prefs(context).getString(name, null)?.let { s ->
            runCatching {
                JSONObject(s).let { o ->
                    ContactProfile(o.optString("about"), o.optString("focus"), o.optString("remind"), o.optString("relationship"))
                }
            }.getOrNull()
        } ?: ContactProfile()

    fun save(context: Context, name: String, p: ContactProfile) {
        val e = prefs(context).edit()
        if (p.isEmpty && p.relationship.isBlank()) e.remove(name)
        else e.putString(
            name,
            JSONObject().put("about", p.about.trim()).put("focus", p.focus.trim()).put("remind", p.remind.trim())
                .put("relationship", p.relationship.trim()).toString(),
        )
        e.apply()
    }

    fun delete(context: Context, name: String) = prefs(context).edit().remove(name).apply()
}
