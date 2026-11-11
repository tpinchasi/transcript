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
    val focus: String = "",
    val remind: String = "",
    val shopping: Boolean = false,
    /** Family (Family): what a group says of them comes to the user, and a
     *  sheet's row with their name is the user's (21.10.2026: no list of its own). */
    val family: Boolean = false,
)

object Kinds {
    private const val HOME = "הבית, הילדים, קניות ותוכניות משותפות"
    private const val PARENT = "בריאות, ביקורים, אירועים משפחתיים ובמה צריך לעזור"
    private const val CHILD = "בית ספר, חוגים, הסעות, ומה שצריך לקנות, לשלם או לחתום"
    private const val FAMILY = "אירועים משפחתיים, ביקורים ותוכניות"
    private const val FRIEND = "תוכניות, מפגשים ומה שחשוב להם"
    private const val WORK = "משימות, פגישות ודדליינים"

    val PEOPLE = listOf(
        Kind("אשתי", "אשתי", focus = HOME, shopping = true, family = true),
        Kind("בעלי", "בעלי", focus = HOME, shopping = true, family = true),
        Kind("בת הזוג שלי", "בת הזוג שלי", focus = HOME, shopping = true, family = true),
        Kind("בן הזוג שלי", "בן הזוג שלי", focus = HOME, shopping = true, family = true),
        Kind("אמא", "אמא שלי", focus = PARENT, family = true),
        Kind("אבא", "אבא שלי", focus = PARENT, family = true),
        Kind("הבת שלי", "הבת שלי", focus = CHILD, family = true),
        Kind("הבן שלי", "הבן שלי", focus = CHILD, family = true),
        Kind("אח", "אח שלי", focus = FAMILY, family = true),
        Kind("אחות", "אחותי", focus = FAMILY, family = true),
        Kind("חבר", "חבר קרוב", focus = FRIEND),
        Kind("חברה", "חברה קרובה", focus = FRIEND),
        Kind("עמית/ה לעבודה", "מישהו מהעבודה", focus = WORK, remind = "משימות שביקשו ממני, פגישות ודדליינים"),
        Kind("מנהל/ת", "המנהל/ת שלי בעבודה", focus = "משימות, עדיפויות, פגישות ודדליינים"),
    )

    val GROUPS = listOf(
        Kind(
            "הורי הכיתה", "קבוצת ההורים של הכיתה", true, Show.ALL,
            "אירועים, תשלומים, טפסים, ציוד ושינויים במערכת", "אירועים, תשלומים, טפסים לחתום וציוד להביא",
        ),
        Kind("ילדי הכיתה", "קבוצת הילדים של הכיתה", true, Show.ALL, "שיעורי בית, מבחנים, ציוד ואירועים", "מבחנים, ציוד להביא ואירועים"),
        Kind("חוג", "קבוצה של חוג", true, Show.ALL, "שינויים בזמנים, ביטולים, תשלומים וציוד"),
        Kind("עבודה", "קבוצה מהעבודה", true, Show.ALL, "החלטות, משימות ודדליינים"),
        Kind("משפחה", "קבוצה של המשפחה", true, Show.ALL, FAMILY),
        Kind("חברים", "קבוצת חברים", true, Show.ALL, "מפגשים ותוכניות"),
        Kind("הבניין", "קבוצת השכנים בבניין", true, Show.ALL, "תקלות, תשלומים והחלטות"),
    )

    fun of(label: String): Kind? = (PEOPLE + GROUPS).firstOrNull { it.label == label }

    /** None chosen yet: what a profile starts with. */
    private val NONE = Kind("", "")

    /** `k`'s defaults over the kind chosen until now: what was changed by hand stays. */
    fun apply(p: ContactProfile, k: Kind): ContactProfile {
        val before = of(p.relationship) ?: NONE
        fun <T> keep(now: T, was: T, then: T) = if (now == was) then else now
        return p.copy(
            relationship = k.label,
            about = if (p.about.isBlank() || p.about.trim() == before.about) k.about else p.about,
            focus = keep(p.focus.trim(), before.focus, k.focus),
            remind = keep(p.remind.trim(), before.remind, k.remind),
            show = keep(p.show, before.show, k.show),
            shopping = keep(p.shopping, before.shopping, k.shopping),
        )
    }

    /** All of `k`'s defaults ("להחזיר את ברירות המחדל"), the user's "who are they" kept. */
    fun reset(p: ContactProfile, k: Kind): ContactProfile =
        p.copy(relationship = k.label, about = p.about.ifBlank { k.about }, focus = k.focus, remind = k.remind, show = k.show, shopping = k.shopping)

    /** Whether `p` differs from its kind's defaults (what "להחזיר" would change). */
    fun changed(p: ContactProfile, k: Kind): Boolean =
        p.focus.trim() != k.focus || p.remind.trim() != k.remind || p.show != k.show || (!k.group && p.shopping != k.shopping)

    enum class Line { SUMMARY, REMINDERS, NOTIFY, CALENDAR }

    /**
     * What will come of someone's messages and calls, as TranscribeService
     * does it, in three lines: summaries, reminders, notifications. Shown
     * under the choices, so what's chosen and written is seen to do what it
     * does. `notifySummaries`: Settings' switch for all summaries.
     */
    fun outcome(p: ContactProfile, group: Boolean, notifySummaries: Boolean): List<Pair<Line, String>> {
        val focus = p.focus.trim().replace('\n', ' ')
        val remind = p.remind.trim().replace('\n', ' ')
        // Something kept, notified or alerted of not as for everyone (ContactProfile.custom): each said.
        if (p.custom) {
            val topics = if (p.alertsOn) "התראה קופצת כשמדברים על: " + p.topics.joinToString(", ") { "״$it״" } else null
            val what = if (group) "סיכום של ההודעות" else "סיכום של כל שיחה והודעות"
            val tasks = when {
                p.onlyMine -> "תזכורת רק על מה שעליך לעשות"
                group -> "תזכורת על מה שביקשו ממך בקבוצה"
                else -> "תזכורת על כל מה שביקשו ממך או שהבטחת לעשות"
            }
            val new = when {
                p.noNewAlerts || !notifySummaries || p.noTasks && p.noEvents -> null
                p.noEvents -> "התראה על משימות חדשות"
                p.noTasks -> "התראה על אירועים חדשים"
                else -> "התראה על משימות ואירועים חדשים"
            }
            return listOf(
                // As anyone's (UX capture of 0.9.52: "סיכומים, בדף הזה" for a contact with tasks on).
                Line.SUMMARY to if (focus.isEmpty()) what else "$what, בעיקר על: ״$focus״",
                Line.REMINDERS to when {
                    p.noTasks && p.noEvents -> "בלי משימות ואירועים"
                    p.noTasks -> "רק אירועים, בלי משימות"
                    p.noEvents -> "$tasks; בלי אירועים"
                    else -> tasks
                },
                Line.NOTIFY to listOfNotNull(new, topics).joinToString("; ").ifEmpty { "בלי התראות" },
            ) + calendar(p)
        }
        // "רק מה שביקשתי לדעת": on their page, never notified (22.10.2026).
        if (p.show == Show.ALERT) return listOf(
            Line.SUMMARY to if (focus.isEmpty()) "סיכומים, בדף הזה" else "רק מה שנאמר על ״$focus״, בדף הזה",
            Line.REMINDERS to "בלי משימות ואירועים",
            Line.NOTIFY to "בלי התראות",
        ) + calendar(p)
        val what = if (group) "סיכום של ההודעות" else "סיכום של כל שיחה והודעות"
        val reminders = when {
            p.show == Show.SUMMARIES -> "בלי תזכורות"
            Watch.saysNone(remind) -> "בלי תזכורות, כמו שהוגדר"
            remind.isEmpty() -> if (group) "תזכורת על מה שביקשו ממך בקבוצה" else "תזכורת על כל מה שביקשו ממך או שהבטחת לעשות"
            else -> "תזכורת רק על: ״$remind״"
        }
        val notify = when {
            Watch.saysNoNotifications(remind) -> "בלי התראות, כמו שהוגדר"
            !notifySummaries -> "בלי התראות על משימות ואירועים חדשים (כבוי בהגדרות)"
            // A summary alone isn't notified (TranscribeService.notifyChatDone, notifyDone).
            p.show == Show.SUMMARIES -> "בלי התראות: הסיכומים מחכים בדף הזה"
            // The designer's words (UX review round 3, 27.10.2026: H8).
            else -> "נשלח לך התראות רק על משימות ואירועים חדשים שנוספו"
        }
        return listOf(
            Line.SUMMARY to (if (focus.isEmpty()) what else "$what, בעיקר על: ״$focus״"),
            Line.REMINDERS to reminders,
            Line.NOTIFY to notify,
        ) + calendar(p)
    }

    /** Their events in the user's calendar, if they go there. */
    private fun calendar(p: ContactProfile): List<Pair<Line, String>> =
        if (p.calendar == null) emptyList() else listOf(Line.CALENDAR to "אירועים נכנסים גם ליומן שבחרת")
}
