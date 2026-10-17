package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** Other phones' call recorders (ROADMAP §9): their file names, and the call a nameless one is. */
class RecordersTest {
    private val now = LocalDateTime.of(2026, 10, 17, 12, 0)
    private fun p(name: String) = CallName.parse(name, now)

    @Test
    fun samsung() {
        assertEquals(CallName.Parsed("מיכל", null, LocalDateTime.of(2026, 10, 17, 10, 15)), p("מיכל_261017_101500.m4a"))
        assertEquals("מיכל", p("שיחה מיכל_261017_101500_1.m4a")!!.who)
        assertEquals(CallName.Parsed(null, "050-123-4567", LocalDateTime.of(2026, 10, 17, 10, 15)), p("Call ‪050-123-4567‬_261017_101500.m4a"))
    }

    @Test
    fun oppoOnePlusRealme() {
        assertEquals(CallName.Parsed("john smith", null, LocalDateTime.of(2024, 3, 1, 14, 50)), p("john smith (home)-2403011450.mp3"))
        assertEquals(CallName.Parsed(null, "10987654321", LocalDateTime.of(2022, 3, 2, 11, 49)), p("10987654321-2203021149.mp3"))
        assertEquals("מיכל", p("מיכל-2610171015 (1).m4a")!!.who)
    }

    @Test
    fun huaweiHonor() {
        assertEquals(CallName.Parsed("מיכל", "+972501234567", LocalDateTime.of(2026, 10, 17, 10, 15)), p("מיכל@+972501234567_20261017101500.amr"))
        assertEquals(CallName.Parsed(null, "0501234567", LocalDateTime.of(2026, 10, 17, 10, 15)), p("0501234567_20261017101500.amr"))
    }

    @Test
    fun othersByTheirShape() {
        assertEquals(CallName.Parsed("מיכל", "0501234567", LocalDateTime.of(2026, 10, 17, 10, 15)), p("Call@מיכל(0501234567)_20261017101500.mp3"))
        assertEquals(CallName.Parsed("מיכל", "0501234567", LocalDateTime.of(2026, 10, 17, 10, 15, 30)), p("מיכל_0501234567_20261017_101530.m4a"))
        assertEquals("Dana", p("Dana 2026-10-17 10-15-00.m4a")!!.who)
    }

    @Test
    fun noTimeNoGuess() {
        assertNull(p("Call recording 3.m4a"))
        // A number alone isn't a time: 05… would be 2005.
        assertNull(p("0541012233.amr"))
        assertNull(p("מיכל.m4a"))
    }

    @Test
    fun whichPhoneApp() {
        assertEquals(Recorders.Kind.SAMSUNG, Recorders.kind("samsung", "com.samsung.android.dialer"))
        assertEquals(Recorders.Kind.GOOGLE, Recorders.kind("Xiaomi", Recorders.GOOGLE_DIALER))
        assertEquals(Recorders.Kind.GOOGLE, Recorders.kind("Google", Recorders.GOOGLE_DIALER))
        assertEquals(Recorders.Kind.OWN, Recorders.kind("OPPO", "com.android.contacts"))
        assertEquals("שיאומי", Recorders.maker("Xiaomi"))
    }

    @Test
    fun eachMakersOwnSteps() {
        assertTrue(Recorders.howTo("Xiaomi").contains("״כל המספרים״"))
        assertEquals(Recorders.howTo("Redmi"), Recorders.howTo("POCO"))
        assertTrue(Recorders.howTo("OnePlus").contains("״אפליקציות מערכת״"))
        assertEquals(Recorders.howTo("OPPO"), Recorders.howTo("realme"))
        assertTrue(Recorders.howTo("HUAWEI").contains("תחת ״כללי״"))
        assertEquals(Recorders.howTo("HUAWEI"), Recorders.howTo("HONOR"))
        assertTrue(Recorders.howTo("vivo").contains("״הגדרות הקלטה״"))
        // Any other: the usual place, and searching settings.
        assertTrue(Recorders.howTo("asus").contains("לחפש ״הקלטה״"))
    }

    private val min = 60_000L
    private val t0 = 1_800_000_000_000L
    private val calls = listOf(
        PhoneCalls.Call(t0, t0 + 10_000, t0 + 10_000 + 5 * min, "מיכל"),  // 5 minutes
        PhoneCalls.Call(t0 + 60 * min, 0, t0 + 61 * min, null),  // rang, not answered
        PhoneCalls.Call(t0 + 120 * min, t0 + 120 * min, t0 + 121 * min, null),  // a minute, with someone else
    )

    @Test
    fun aNamelessRecordingIsTheCallBeforeIt() {
        // Listed a little after the call ended, about as long.
        assertEquals("מיכל", PhoneCalls.match(calls, t0 + 10_000 + 5 * min + 20_000, 5 * min - 2_000)!!.who)
        // Or as it began.
        assertEquals("מיכל", PhoneCalls.match(calls, t0 + 12_000, 5 * min)!!.who)
        // Someone else's call: matched, but no one followed.
        assertNull(PhoneCalls.match(calls, t0 + 121 * min + 5_000, min)!!.who)
        // Not as long as any.
        assertNull(PhoneCalls.match(calls, t0 + 10_000 + 5 * min + 20_000, 20 * min))
        // Long after.
        assertNull(PhoneCalls.match(calls, t0 + 400 * min, 5 * min))
    }

    @Test
    fun aSharedRecordingIsARecentCallAsLong() {
        assertEquals(listOf(calls[0]), PhoneCalls.likely(calls, 5 * min, now = t0 + 300 * min))
        assertEquals(emptyList<PhoneCalls.Call>(), PhoneCalls.likely(calls, 5 * min, now = t0 + 4 * 24 * 60 * min))
    }

    @Test
    fun whoTheCallNotificationNames() {
        val s = Settings().withContact("אשתי", true, phone = "+972 52-555-1234")
        assertEquals("אשתי", PhoneCalls.whoIn(s, listOf("Ongoing call", "‪אשתי‬")))
        assertEquals("אשתי", PhoneCalls.whoIn(s, listOf("שיחה פעילה", "נייד 052-555-1234")))
        assertNull(PhoneCalls.whoIn(s, listOf("דנה", "שיחה נכנסת")))
    }
}
