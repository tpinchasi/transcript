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
        // Everything, whatever the kind (28.10.2026: no "what to show" choice left).
        assertEquals(Show.ALL, p.show)
        // The three questions' words (the user, 11.11.2026): events and tasks by the kind, alerts off.
        assertEquals("פגישות ודדליינים", p.events)
        assertEquals("משימות שביקשו ממני ודדליינים", p.tasks)
        assertFalse(p.alertOn)
        assertFalse(Kinds.changed(p, kind("עמית/ה לעבודה")))
        // A spouse's: everything.
        assertEquals(Kinds.ALL, Kinds.apply(ContactProfile(), kind("אשתי")).tasks)
    }

    /** Another kind changes what was the last one's, not what the user changed. */
    @Test
    fun whatWasChangedByHandStays() {
        val work = Kinds.apply(ContactProfile(), kind("עמית/ה לעבודה")).copy(events = "רק הפרויקט החדש")
        val boss = Kinds.apply(work, kind("מנהל/ת"))
        assertEquals("רק הפרויקט החדש", boss.events)
        assertEquals("משימות ועדיפויות שביקשו ממני", boss.tasks)
        assertEquals("המנהל/ת שלי בעבודה", boss.about)
        assertEquals(Show.ALL, boss.show)
        assertTrue(Kinds.changed(boss, kind("מנהל/ת")))
        assertTrue(Kinds.changed(Kinds.apply(ContactProfile(), kind("מנהל/ת")).copy(noTasks = true), kind("מנהל/ת")))
        // "להחזיר את ההגדרות": all of them.
        assertEquals("פגישות ודדליינים", Kinds.reset(boss, kind("מנהל/ת")).events)
        // Their own words for who they are stay.
        val own = ContactProfile(about = "דנה, ראש הצוות")
        assertEquals("דנה, ראש הצוות", Kinds.apply(own, kind("מנהל/ת")).about)
    }

    /** Saved before the questions: what they are says them, and an old "על מה להזכיר לך" of their own is the tasks'. */
    @Test
    fun savedBeforeTheQuestions() {
        val old = """{"about":"קבוצת ההורים של הכיתה","focus":"אירועים, תשלומים, טפסים, ציוד ושינויים במערכת","remind":"אירועים, תשלומים, טפסים לחתום וציוד להביא","relationship":"הורי הכיתה","show":"ALL","chosen":true}"""
        val p = Profiles.parse(old)!!
        assertEquals("אירועים, טיולים ושינויים במערכת", p.events)
        assertEquals("תשלומים, טפסים לחתום וציוד להביא", p.tasks)
        assertEquals("", p.focus)
        assertEquals("", p.remind)
        val own = Profiles.parse("""{"relationship":"חבר","remind":"רק כסף שאני חייב","show":"ALL","chosen":true}""")!!
        assertEquals("רק כסף שאני חייב", own.tasks)
        assertEquals("מפגשים ותוכניות", own.events)
        // Cleared by hand: kept cleared.
        assertEquals("", Profiles.parse(Profiles.json(p.copy(events = "")))!!.events)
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
            listOf("סיכום של כל שיחה והודעות", "כל האירועים; כל המשימות", "התראה על משימות ואירועים חדשים"),
            lines(ContactProfile()),
        )
        val parents = Kinds.apply(ContactProfile(), kind("הורי הכיתה"))
        assertEquals(
            listOf(
                "סיכום של ההודעות, בעיקר על: ״אירועים, טיולים ושינויים במערכת; תשלומים, טפסים לחתום וציוד להביא״",
                "אירועים: ״אירועים, טיולים ושינויים במערכת״; משימות: ״תשלומים, טפסים לחתום וציוד להביא״",
                "התראה על משימות ואירועים חדשים",
            ),
            lines(parents, group = true),
        )
        assertEquals(listOf("כל המשימות", "התראה על משימות חדשות"), lines(ContactProfile(noEvents = true)).drop(1))
        assertEquals(listOf("בלי משימות ואירועים", "בלי התראות"), lines(ContactProfile(noEvents = true, noTasks = true)).drop(1))
        assertEquals("בלי התראות על משימות ואירועים חדשים (כבוי בהגדרות)", lines(ContactProfile(), notify = false)[2])
        // Alerts: only on and written.
        assertEquals("התראה על משימות ואירועים חדשים", lines(ContactProfile(alertOn = true))[2])
        assertEquals(
            "התראה על משימות ואירועים חדשים; התראה קופצת כשמדברים על: ״מניות, SanDisk״",
            lines(ContactProfile(alertOn = true, alertAbout = "מניות, SanDisk"))[2],
        )
    }
}
