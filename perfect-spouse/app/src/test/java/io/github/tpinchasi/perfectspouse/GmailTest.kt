package io.github.tpinchasi.perfectspouse

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whole emails from Gmail (Gmail): a message as the API gives it, read; which are read; the account a notification is for. */
class GmailTest {
    private fun b64(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
    private fun header(name: String, value: String) = JSONObject().put("name", name).put("value", value)
    private fun part(mime: String, data: String? = null, filename: String = "", attachmentId: String? = null, size: Long = 0, disposition: String? = null) =
        JSONObject().put("mimeType", mime).put("filename", filename)
            .put("headers", JSONArray().apply { disposition?.let { put(header("Content-Disposition", it)) } })
            .put("body", JSONObject().put("size", size).apply { data?.let { put("data", b64(it)) }; attachmentId?.let { put("attachmentId", it) } })

    private fun message(payload: JSONObject, labels: List<String> = listOf("INBOX", "CATEGORY_UPDATES"), from: String = "\"דנה כהן\" <dana@example.com>") =
        JSONObject().put("id", "18c2").put("internalDate", "1793700000000").put("labelIds", JSONArray(labels))
            .put("payload", payload.put("headers", JSONArray().put(header("From", from)).put(header("Subject", "אסיפת הורים")).put(header("To", "me@gmail.com"))))

    /** A reply with a PDF and a logo: the plain text, the quoted reply cut, the PDF kept and the logo left. */
    @Test
    fun aWholeEmail() {
        val plain = "היי,\nאסיפת הורים ביום חמישי ב-19:00 בכיתה.\nמצורפת ההזמנה.\n\nבתאריך יום ג׳, 3 בנוב׳ 2026 ב-10:12 מאת יונתן <me@gmail.com>:\n> מתי האסיפה?"
        val payload = JSONObject().put("mimeType", "multipart/mixed").put(
            "parts",
            JSONArray()
                .put(JSONObject().put("mimeType", "multipart/alternative").put("parts", JSONArray().put(part("text/plain", plain)).put(part("text/html", "<p>other</p>"))))
                .put(part("application/pdf", filename = "הזמנה.pdf", attachmentId = "a1", size = 120_000, disposition = "attachment; filename=\"הזמנה.pdf\""))
                .put(part("image/png", filename = "logo.png", attachmentId = "a2", size = 4_000, disposition = "inline; filename=\"logo.png\"")),
        )
        val m = Gmail.parse(message(payload))
        assertEquals("דנה כהן", m.sender)
        assertEquals("dana@example.com", m.address)
        assertEquals("אסיפת הורים", m.subject)
        assertEquals("היי,\nאסיפת הורים ביום חמישי ב-19:00 בכיתה.\nמצורפת ההזמנה.", m.text)
        assertEquals(1_793_700_000_000L, m.time)
        assertEquals(listOf("הזמנה.pdf", "logo.png"), m.attachments.map { it.name })
        assertEquals(listOf(true, false), m.attachments.map(Gmail::wantedFile))
        assertTrue(Gmail.wanted(m, "me@gmail.com"))
    }

    /** An HTML-only email: its text, line by line, without styles or entities. */
    @Test
    fun htmlOnly() {
        val html = "<html><head><style>p{color:red}</style></head><body><p>התור שלך ל&quot;ד״ר לוי&quot;</p><div>יום ראשון,&nbsp;10:30</div>שורה<br>אחרת &amp; עוד</body></html>"
        val m = Gmail.parse(message(part("text/html", html)))
        assertEquals("התור שלך ל\"ד״ר לוי\"\nיום ראשון, 10:30\nשורה\nאחרת & עוד", m.text)
        assertTrue(m.attachments.isEmpty())
    }

    @Test
    fun whoItsFrom() {
        assertEquals("Dana Cohen" to "dana@example.com", Gmail.from("Dana Cohen <dana@example.com>"))
        assertEquals("Cohen, Dana" to "d@example.com", Gmail.from("\"Cohen, Dana\" <d@example.com>"))
        assertEquals("d@example.com" to "d@example.com", Gmail.from("<d@example.com>"))
        assertEquals("d@example.com" to "d@example.com", Gmail.from("d@example.com"))
        assertEquals("" to null, Gmail.from(""))
    }

    /** Only the inbox, not promotions, social, spam or the user's own. */
    @Test
    fun whichAreRead() {
        fun m(labels: List<String>, from: String = "a@b.com") = Gmail.parse(message(part("text/plain", "x"), labels, from))
        assertTrue(Gmail.wanted(m(listOf("INBOX", "CATEGORY_PERSONAL")), "me@gmail.com"))
        assertFalse(Gmail.wanted(m(listOf("INBOX", "CATEGORY_PROMOTIONS")), "me@gmail.com"))
        assertFalse(Gmail.wanted(m(listOf("INBOX", "CATEGORY_SOCIAL")), "me@gmail.com"))
        assertFalse(Gmail.wanted(m(listOf("SPAM")), "me@gmail.com"))
        assertFalse(Gmail.wanted(m(listOf("CATEGORY_UPDATES")), "me@gmail.com"))
        assertFalse(Gmail.wanted(m(listOf("INBOX", "SENT"), "Me@Gmail.com"), "me@gmail.com"))
        // Files: a document or a picture someone sent; not too big, not a signature's logo.
        fun a(name: String, mime: String, size: Long, inline: Boolean = false) = Gmail.Attachment(name, mime, "x", size, inline)
        assertTrue(Gmail.wantedFile(a("חשבון.PDF", "application/pdf", 300_000)))
        assertTrue(Gmail.wantedFile(a("רשימה.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", 40_000)))
        assertTrue(Gmail.wantedFile(a("IMG_1234.jpg", "image/jpeg", 2_000_000)))
        assertFalse(Gmail.wantedFile(a("image001.png", "image/png", 2_000_000, inline = true)))
        assertFalse(Gmail.wantedFile(a("סרטון.mp4", "video/mp4", 5_000_000)))
        assertFalse(Gmail.wantedFile(a("גדול.pdf", "application/pdf", 50_000_000)))
    }

    /** History pages: the ids of what was added, in order, once. */
    @Test
    fun whatWasAdded() {
        val json = JSONObject("""{"history":[{"id":"1","messagesAdded":[{"message":{"id":"m1","labelIds":["INBOX"]}}]},
            {"id":"2","labelsAdded":[{"message":{"id":"m0"}}]},
            {"id":"3","messagesAdded":[{"message":{"id":"m2"}},{"message":{"id":"m3"}}]}],"historyId":"9"}""")
        assertEquals(listOf("m1", "m2", "m3"), Gmail.added(json))
        assertEquals(emptyList<String>(), Gmail.added(JSONObject("""{"historyId":"9"}""")))
    }

    /** A notification is read from Gmail when Gmail is connected for its account, or it doesn't say which. */
    @Test
    fun whichNotificationsGmailCovers() {
        assertFalse(Gmail.covers(null, "me@gmail.com"))
        assertFalse(Gmail.covers(null, null))
        assertTrue(Gmail.covers("me@gmail.com", null))
        assertTrue(Gmail.covers("me@gmail.com", " Me@Gmail.com"))
        assertFalse(Gmail.covers("me@gmail.com", "work@company.com"))
        assertNull(Gmail.from("x").second)
    }
}
