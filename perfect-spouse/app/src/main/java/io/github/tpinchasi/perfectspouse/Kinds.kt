package io.github.tpinchasi.perfectspouse

import io.github.tpinchasi.perfectspouse.ContactProfile.Show

/**
 * What someone is to the user ("אשתי", "הורי הכיתה"), chosen when they're
 * added or in their settings, and what that sets by default: what to show,
 * what the summaries focus on, what becomes a reminder, the shopping list.
 * All of it is shown, with what it will do (outcome), and can be changed;
 * choosing another kind changes only what wasn't changed by hand
 * (17.10.2026).
 */
data class Kind(
    val label: String,
    /** Into "who are they" (ContactProfile.about), for the summary model. */
    val about: String,
    val group: Boolean = false,
    val show: Show = Show.ALL,
    /** "אילו אירועים לשמור?" by default (ContactProfile.events). */
    val events: String = Kinds.ALL,
    /** "אילו משימות לשמור?" by default (ContactProfile.tasks). */
    val tasks: String = Kinds.ALL,
    val shopping: Boolean = false,
    /** Family (Family): what a group says of them comes to the user, and a
     *  sheet's row with their name is the user's (21.10.2026: no list of its own). */
    val family: Boolean = false,
    /** What "על מה להזכיר לך" was by default, before it went: a profile saved with it isn't the user's words. */
    val remind: String = "",
)

object Kinds {
    /** Every one of a kind: none asked about (Wanted). */
    const val ALL = "הכול"
    private const val FAMILY = "אירועים משפחתיים, ביקורים ותוכניות"
    private const val MEET = "מפגשים ותוכניות"
    private const val WORK = "פגישות ודדליינים"

    val PEOPLE = listOf(
        Kind("אשתי", "אשתי", shopping = true, family = true),
        Kind("בעלי", "בעלי", shopping = true, family = true),
        Kind("בת הזוג שלי", "בת הזוג שלי", shopping = true, family = true),
        Kind("בן הזוג שלי", "בן הזוג שלי", shopping = true, family = true),
        Kind("אמא", "אמא שלי", events = "ביקורים, תורים לרופא ואירועים משפחתיים", tasks = "במה צריך לעזור, בריאות וסידורים", family = true),
        Kind("אבא", "אבא שלי", events = "ביקורים, תורים לרופא ואירועים משפחתיים", tasks = "במה צריך לעזור, בריאות וסידורים", family = true),
        Kind("הבת שלי", "הבת שלי", events = "בית ספר, חוגים, הסעות ואירועים", tasks = "מה שצריך לקנות, לשלם, לחתום, להביא או להסיע", family = true),
        Kind("הבן שלי", "הבן שלי", events = "בית ספר, חוגים, הסעות ואירועים", tasks = "מה שצריך לקנות, לשלם, לחתום, להביא או להסיע", family = true),
        Kind("אח", "אח שלי", events = FAMILY, family = true),
        Kind("אחות", "אחותי", events = FAMILY, family = true),
        Kind("חבר", "חבר קרוב", events = MEET),
        Kind("חברה", "חברה קרובה", events = MEET),
        Kind("עמית/ה לעבודה", "מישהו מהעבודה", events = WORK, tasks = "משימות שביקשו ממני ודדליינים", remind = "משימות שביקשו ממני, פגישות ודדליינים"),
        Kind("מנהל/ת", "המנהל/ת שלי בעבודה", events = WORK, tasks = "משימות ועדיפויות שביקשו ממני"),
    )

    val GROUPS = listOf(
        Kind(
            "הורי הכיתה", "קבוצת ההורים של הכיתה", true, events = "אירועים, טיולים ושינויים במערכת",
            tasks = "תשלומים, טפסים לחתום וציוד להביא", remind = "אירועים, תשלומים, טפסים לחתום וציוד להביא",
        ),
        Kind("ילדי הכיתה", "קבוצת הילדים של הכיתה", true, events = "מבחנים ואירועים", tasks = "שיעורי בית וציוד להביא", remind = "מבחנים, ציוד להביא ואירועים"),
        Kind("חוג", "קבוצה של חוג", true, events = "שינויים בזמנים, ביטולים ואירועים", tasks = "תשלומים וציוד"),
        Kind("עבודה", "קבוצה מהעבודה", true, events = WORK, tasks = "משימות שהוטלו עליי"),
        Kind("משפחה", "קבוצה של המשפחה", true, events = FAMILY),
        Kind("חברים", "קבוצת חברים", true, events = MEET),
        Kind("הבניין", "קבוצת השכנים בבניין", true, events = "עבודות, תקלות ואסיפות בבניין", tasks = "תשלומים ומה שמבקשים מכל דייר"),
    )

    fun of(label: String): Kind? = (PEOPLE + GROUPS).firstOrNull { it.label == label }

    /** None chosen yet: what a profile starts with (blank: all). */
    private val NONE = Kind("", "", events = "", tasks = "")

    /** `k`'s defaults over the kind chosen until now: what was changed by hand stays. */
    fun apply(p: ContactProfile, k: Kind): ContactProfile {
        val before = of(p.relationship) ?: NONE
        fun <T> keep(now: T, was: T, then: T) = if (now == was) then else now
        return p.copy(
            relationship = k.label,
            about = if (p.about.isBlank() || p.about.trim() == before.about) k.about else p.about,
            events = keep(p.events.trim(), before.events, k.events),
            tasks = keep(p.tasks.trim(), before.tasks, k.tasks),
            show = keep(p.show, before.show, k.show),
            shopping = keep(p.shopping, before.shopping, k.shopping),
        )
    }

    /** All of `k`'s defaults ("להחזיר את ברירות המחדל"), the user's "who are they" kept. */
    fun reset(p: ContactProfile, k: Kind): ContactProfile =
        p.copy(relationship = k.label, about = p.about.ifBlank { k.about }, events = k.events, tasks = k.tasks, noEvents = false, noTasks = false, show = k.show, shopping = k.shopping)

    /** Whether `p` differs from its kind's defaults (what "להחזיר" would change). */
    fun changed(p: ContactProfile, k: Kind): Boolean =
        p.events.trim() != k.events || p.tasks.trim() != k.tasks || p.noEvents || p.noTasks || p.show != k.show || (!k.group && p.shopping != k.shopping)

    enum class Line { SUMMARY, REMINDERS, NOTIFY, CALENDAR }

    /**
     * What will come of someone's messages and calls, as TranscribeService
     * does it, in three lines: summaries, reminders, notifications. Shown
     * under the choices, so what's chosen and written is seen to do what it
     * does. `notifySummaries`: Settings' switch for all summaries.
     */
    fun outcome(p: ContactProfile, group: Boolean, notifySummaries: Boolean): List<Pair<Line, String>> {
        val what = if (group) "סיכום של ההודעות" else "סיכום של כל שיחה והודעות"
        val focus = p.summaryFocus
        fun kept(off: Boolean, words: String, all: String, some: String) = when {
            off -> null
            words.isBlank() || words.trim() == ALL -> all
            else -> "$some: ״${words.trim().replace('\n', ' ')}״"
        }
        val events = kept(p.noEvents, p.events, "כל האירועים", "אירועים")
        val tasks = kept(p.noTasks, p.tasks, "כל המשימות", "משימות")
        val new = when {
            !notifySummaries -> "בלי התראות על משימות ואירועים חדשים (כבוי בהגדרות)"
            events == null && tasks == null -> null
            events == null -> "התראה על משימות חדשות"
            tasks == null -> "התראה על אירועים חדשים"
            else -> "התראה על משימות ואירועים חדשים"
        }
        return listOf(
            Line.SUMMARY to if (focus.isEmpty()) what else "$what, בעיקר על: ״$focus״",
            Line.REMINDERS to (listOfNotNull(events, tasks).joinToString("; ").ifEmpty { "בלי משימות ואירועים" }),
            Line.NOTIFY to listOfNotNull(new, if (p.alertsOn) "התראה קופצת כשמדברים על: ״${p.alertAbout.trim()}״" else null)
                .joinToString("; ").ifEmpty { "בלי התראות" },
        ) + calendar(p)
    }

    /** Their events in the user's calendar, if they go there. */
    private fun calendar(p: ContactProfile): List<Pair<Line, String>> =
        if (p.calendar == null) emptyList() else listOf(Line.CALENDAR to "אירועים נכנסים גם ליומן שבחרת")
}
