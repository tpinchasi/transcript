package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A summary that says nothing gets no notification (TranscribeService.notifySummary). */
class SummariesTest {
    @Test
    fun saysNothing() {
        for (s in listOf(
            "אין",
            "\"אין\".",
            "**בקצרה:** אין\n**עיקרי הדברים:**\n- אין",
            // As it came on the phone, for a chat with only a picture.
            "**בקצרה:** לא התקבלו הודעות טקסט או קוליות משמעותיות מהאשתי בתקופה שצוינה.",
            "**בקצרה:** לא נאמר דבר חשוב.\n**עיקרי הדברים:** אין",
            "אין הודעות חדשות. אין מה לסכם.",
            "**In short:** No meaningful messages were received.",
            "",
        )) assertTrue(s, Summaries.saysNothing(s))
    }

    @Test
    fun saysSomething() {
        for (s in listOf(
            "**בקצרה:** דנה ביקשה לקנות חלב בדרך.",
            "**בקצרה:** לא התקבלו הודעות משמעותיות. דנה שלחה תמונה של הצעיף שראתה.",
            "**בקצרה:** לא היו בעיות בפגישה עם הבנק.",
            "**בקצרה:** לא ברור מה דנה רצתה לגבי שישי.",
            "**בקצרה:** אין חלב בבית, ודנה מבקשת לקנות.",
            "**בקצרה:** קצר.\n**עיקרי הדברים:**\n- נפגשים בשישי בשמונה",
        )) assertFalse(s, Summaries.saysNothing(s))
    }
}
