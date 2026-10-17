package io.github.tpinchasi.perfectspouse

import io.github.tpinchasi.perfectspouse.ContactProfile.Show
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KindsTest {
    private fun kind(label: String) = Kinds.of(label)!!

    @Test
    fun aKindSetsItsDefaults() {
        val p = Kinds.apply(ContactProfile(), kind("עמית/ה לעבודה"))
        assertEquals("עמית/ה לעבודה", p.relationship)
        assertEquals("מישהו מהעבודה", p.about)
        assertEquals(Show.MINE, p.show)
        assertEquals("משימות, פגישות ודדליינים", p.focus)
        assertEquals("משימות שביקשו ממני, פגישות ודדליינים", p.remind)
        assertFalse(Kinds.changed(p, kind("עמית/ה לעבודה")))
    }

    /** Another kind changes what was the last one's, not what the user changed. */
    @Test
    fun whatWasChangedByHandStays() {
        val work = Kinds.apply(ContactProfile(), kind("עמית/ה לעבודה")).copy(focus = "רק הפרויקט החדש")
        val boss = Kinds.apply(work, kind("מנהל/ת"))
        assertEquals("רק הפרויקט החדש", boss.focus)
        assertEquals("המנהל/ת שלי בעבודה", boss.about)
        assertEquals(Show.ALL, boss.show)
        assertEquals("", boss.remind)
        assertTrue(Kinds.changed(boss, kind("מנהל/ת")))
        // "להחזיר את ההגדרות": all of them.
        assertEquals("משימות, עדיפויות, פגישות ודדליינים", Kinds.reset(boss, kind("מנהל/ת")).focus)
        // Their own words for who they are stay.
        val own = ContactProfile(about = "דנה, ראש הצוות")
        assertEquals("דנה, ראש הצוות", Kinds.apply(own, kind("מנהל/ת")).about)
    }

    @Test
    fun theyAreLabelledOnce() {
        val labels = (Kinds.PEOPLE + Kinds.GROUPS).map { it.label }
        assertEquals(labels.size, labels.toSet().size)
        assertTrue(Kinds.GROUPS.all { it.group } && Kinds.PEOPLE.none { it.group })
    }

    /** What will come of it, as TranscribeService does it. */
    @Test
    fun theOutcome() {
        fun lines(p: ContactProfile, group: Boolean = false, notify: Boolean = true) = Kinds.outcome(p, group, notify).map { it.second }
        assertEquals(
            listOf("סיכום של כל שיחה והודעות", "תזכורת על כל מה שביקשו ממך או שהבטחת לעשות", "התראה על כל סיכום של הודעות; על שיחה, רק כשיש בה תזכורת או אירוע בשבילך"),
            lines(ContactProfile()),
        )
        val parents = Kinds.apply(ContactProfile(), kind("הורי הכיתה"))
        assertEquals(
            listOf(
                "סיכום של ההודעות, בעיקר על: ״אירועים, תשלומים, טפסים, ציוד ושינויים במערכת״",
                "תזכורת רק על: ״אירועים, תשלומים, טפסים לחתום וציוד להביא״",
                "התראה רק כשיש תזכורת או אירוע בשבילך",
            ),
            lines(parents, group = true),
        )
        assertEquals(listOf("בלי סיכומים", "בלי תזכורות", "התראה רק כשעולה: ״שיח אלים״"), lines(ContactProfile(focus = "שיח אלים", show = Show.ALERT)))
        assertEquals("בלי התראות, עד שיהיה כתוב על מה להתריע", lines(ContactProfile(show = Show.ALERT))[2])
        assertEquals(listOf("בלי תזכורות", "התראה על כל סיכום"), lines(ContactProfile(show = Show.SUMMARIES)).drop(1))
        assertEquals("בלי התראות, כמו שכתוב ב״על מה להזכיר לך״", lines(ContactProfile(remind = "בלי התראות"))[2])
        assertEquals("בלי התראות על סיכומים (כבוי בהגדרות)", lines(ContactProfile(), notify = false)[2])
    }
}
