package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MisheardTest {
    private val words = Words(
        mapOf(
            "להחליף" to 9000, "את" to 500000, "השואב" to 900, "הידני" to 300, "האלחוטי" to 167, "הארוטי" to 40,
            "לקנות" to 20000, "חלב" to 4000, "לחם" to 4464, "ולחם" to 156, "לכם" to 91457, "אננס" to 462, "אננה" to 75,
            "לשים" to 30000, "העוף" to 2000, "בתנור" to 900, "תנור" to 1200, "טנור" to 74, "בשש" to 2500,
        ),
        setOf("נועה"),
    )

    /** A model that answers by rules: yes(…) by what the sentence has, ask(…) by the question. */
    private class Fake(
        val sensible: (String) -> Boolean,
        val names: Set<String> = emptySet(),
        val wrong: Set<String> = emptySet(),
        val spelled: (String) -> String = { it },
    ) : Misheard.Asker {
        var asked = 0
        override fun ask(system: String, user: String, maxTokens: Int): String {
            asked++
            return when {
                user.startsWith("השורה הזאת") -> wrong.firstOrNull { it in user }?.let { "שגוי — $it" } ?: "תקין"
                user.startsWith("משפט מתמלול") -> if (wrong.any { "\"$it\" היא" in user }) "לא" else "כן"
                user.startsWith("כתוב את המשפט") -> spelled(user.substringAfter("\n").trim('"'))
                user.startsWith("בתמלול אוטומטי") -> "1"
                else -> ""
            }
        }

        override fun yes(system: String, user: String): Float = when {
            user.contains("הוא שם של") -> if (names.any { "\"$it\" הוא" in user }) 0.9f else 0.02f
            else -> if (sensible(user.substringAfter("\n\n"))) 0.92f else 0.1f
        }
    }

    @Test
    fun nothingSuspectIsOneQuestion() {
        val f = Fake({ true })
        val r = Misheard.check(f, words, "לקנות חלב")
        assertEquals("לקנות חלב", r.text)
        assertTrue(r.suspects.isEmpty())
        assertEquals(1, f.asked)
    }

    @Test
    fun aWordThatIsntOneIsRepaired() {
        // "הארחוטי" isn't a word; with "האלחוטי" the sentence makes sense.
        val r = Misheard.check(Fake({ "האלחוטי" in it }), words, "להחליף את השואב הידני הארחוטי")
        assertEquals("להחליף את השואב הידני האלחוטי", r.text)
        assertEquals(mapOf("הארחוטי" to "האלחוטי"), r.fixed)
    }

    @Test
    fun garbleThatCantBeMadeSenseOfIsLeftOut() {
        val r = Misheard.check(Fake({ false }, wrong = setOf("הגליטרות")), words, "לקנות את הגליטרות")
        assertNull(r.text)
        assertEquals(listOf("הגליטרות"), r.wrong)
    }

    @Test
    fun aNameTheListLacksIsLeftAlone() {
        val f = Fake({ false }, names = setOf("מטרנה"), wrong = setOf("מטרנה"))
        val r = Misheard.check(f, words, "לקנות חלב ומטרנה".replace("ומטרנה", "מטרנה"))
        assertEquals("לקנות חלב מטרנה", r.text)
        assertFalse(r.changed)
    }

    @Test
    fun aCommonerWordALetterAway() {
        assertEquals(listOf("אננס"), words.commoner("אננה"))
        assertTrue(words.doubtful("אננה"))
        // As written in the list: not split into a prefix ("לחם" isn't "ל" + "חם").
        assertFalse(words.doubtful("לחם"))
    }

    @Test
    fun soundAlikeLettersFirst() {
        // ט and ת sound alike: "בתנור" before anything else a letter from "בטנור".
        assertEquals("בתנור", words.near("בטנור").first())
        // A word only as ב + "טנור", a sound-alike letter from "בתנור": doubtful.
        assertTrue(words.doubtful("בטנור"))
        assertFalse(words.known("בחמסינים"))
        assertTrue(words.known("ונועה"))
    }

    @Test
    fun aCallSentencesAndWhereAnItemCameFrom() {
        val t = Transcript(
            language = "he", model = "", duration = 10.0, speakers = listOf("חיים שלי", "תומר"), warning = null, timings = null,
            segments = listOf(
                Segment(0.0, 3.0, "אנחנו תכף בקניון איילון.", 0),
                Segment(3.0, 6.0, "אתה יכול לחסוך את מה שנותר מהאננה, בבקשה? שיהיה לנו מה לנשנש.", 0),
                Segment(6.0, 8.0, "טוב.", 1),
            ),
        )
        val said = Misheard.sentences(t, "תומר")
        assertEquals(listOf("אנחנו תכף בקניון איילון.", "אתה יכול לחסוך את מה שנותר מהאננה, בבקשה?", "שיהיה לנו מה לנשנש.", "טוב."), said.map { it.sentence })
        assertEquals("אני", said.last().who)
        // Judged with the sentence after it.
        assertEquals("אתה יכול לחסוך את מה שנותר מהאננה, בבקשה? שיהיה לנו מה לנשנש.", said[1].turn)
        val (from, none) = Misheard.traced("להספיק מה שנשאר מהאננה לקניון איילון", said)
        assertEquals(listOf(said[1], said[0]), from)
        assertEquals(listOf("להספיק", "שנשאר"), none)
    }
}
