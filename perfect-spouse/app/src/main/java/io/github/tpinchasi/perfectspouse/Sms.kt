package io.github.tpinchasi.perfectspouse

/**
 * SMS, read from the phone's messaging app's notifications (MessageListener),
 * with the same notification access WhatsApp needs. (Earlier SMS, from before
 * someone was added, are read from the phone's SMS: SmsInbox.)
 *
 * From the people the user follows: every message, into their timeline.
 * From services — a clinic, a bank, the city, a courier — only what's worth
 * a reminder: an appointment, a deadline or a delivery, with a date or a time
 * ("נקבע לך תור לד״ר כהן ביום שלישי 20/10 בשעה 10:30", "המשלוח יגיע היום"),
 * or a parcel waiting to be picked up; never one-time codes.
 *
 * A service is a sender that isn't in the phone's contacts: a sender name
 * ("Maccabi", "מכבי"), a short code, or a number. The messaging app says
 * which: a saved contact's message carries a link to the contact
 * (content://com.android.contacts/…); a sender name or a stranger's number,
 * none (seen on Google Messages). People in the contacts aren't read unless
 * followed.
 *
 * Android 15 hides "sensitive" notifications from apps like this one (to
 * protect one-time codes): the text becomes "Sensitive notification content
 * hidden" and the sender is blanked. Those are skipped; on the emulator it
 * happened to a short code's SMS ("3555"), not to a sender name's.
 */
object Sms {
    /** Samsung Messages, Google Messages, AOSP. */
    val PACKAGES = setOf("com.samsung.android.messaging", "com.google.android.apps.messaging", "com.android.mms", "com.android.messaging")

    private const val MARKS = "‎‏‪‫‬‭‮⁦⁧⁨⁩"
    private val HEBREW = '֐'..'׿'

    /** Whether a sender is a service rather than a person: `contactUri` is
     *  what the notification links the sender to (null: no link); `known`
     *  false when the notification doesn't say at all (then it's guessed
     *  from the name: see [looksLikeService]). */
    fun isService(sender: String, contactUri: String?, known: Boolean): Boolean {
        if (!known) return looksLikeService(sender)
        val uri = contactUri ?: return true
        if (uri.startsWith("content://com.android.contacts")) return false
        // "tel:<the address>": a contact if it's shown under a name that
        // isn't the address itself ("tel:+972…" as "דנה"), not "tel:Maccabi"
        // as "Maccabi" or a number as itself.
        if (uri.startsWith("tel:")) {
            val address = java.net.URLDecoder.decode(uri.removePrefix("tel:"), "UTF-8").filterNot { it in MARKS }.trim()
            val digits = sender.filter { it.isDigit() }
            return address.equals(sender.filterNot { it in MARKS }.trim(), ignoreCase = true) || sender.none { it.isLetter() } ||
                digits.length >= 7 && address.filter { it.isDigit() }.takeLast(7) == digits.takeLast(7)
        }
        return true
    }

    /** No word from the messaging app: a short code or a number, or a sender
     *  name in Latin letters ("Maccabi"), is taken for a service; a Hebrew
     *  name, for a person. */
    fun looksLikeService(sender: String): Boolean {
        val s = sender.filterNot { it in MARKS }.trim()
        if (s.isEmpty()) return false
        val digits = s.count { it.isDigit() }
        if (s.none { it.isLetter() }) return digits >= 3  // a short code, or a number not in the contacts
        // Sender names are at most 11 characters, in Latin letters.
        return s.none { it in HEBREW } && s.length <= 11 && ' ' !in s.trim()
    }

    private val CODE = Regex(
        """(?i)קוד\s*(?:ה?אימות|ה?כניסה|חד[\s-]*פעמי|ה?זיהוי)|סיסמה\s*(?:חד|זמנית)|verification|one[\s-]*time|\bOTP\b|\b(?:your|the)\s+code\b|\bcode\s*(?:is|:)""",
    )
    // "מועד", not "מועדון" (a store's club: "הוט מועדון צרכנות", an ad, 14.10.2026).
    private val CUE = Regex(
        """(?i)תור|פגישה|ביקור|בדיקה|חיסון|זימון|מועד(?!ון)|תזכורת|נקבע|לאשר|אישור\s+הגעה|לתשלום|יש\s+לשלם|לשלם\s+עד|תשלום|הגשה|להגיש|אסיפה|appointment|reminder|meeting|visit|scheduled|due\s+date|payment""",
    )
    private val TIME = Regex("""(?<!\d)\d{1,2}:\d{2}(?!\d)""")
    /** "התור בוטל", "ביטול הפגישה": no date needed, it's about one already saved (Chats.parseChanges). */
    private val CANCEL = Regex("""(?i)בוטל|מבוטל|ביטול|לבטל|נדחה|נדחתה|שונה\s+ה?מועד|cancel|postpone|reschedul""")
    private val DATE = Regex("""(?<![\d/.])\d{1,2}[/.]\d{1,2}(?:[/.]\d{2,4})?(?![\d])|(?<!\p{L})[ובלמה]?(?:מחר|היום|מחרתיים|יום\s+(?:ראשון|שני|שלישי|רביעי|חמישי|שישי|[אבגדהו]['׳])|שבת)(?!\p{L})|(?i)\b(?:today|tomorrow|monday|tuesday|wednesday|thursday|friday|saturday|sunday)\b""")

    /** A delivery: "המשלוח שלך יגיע היום בין 14:00-18:00", a parcel at a
     *  pickup point. One due that day was left out (15.10.2026). */
    private val DELIVERY = Regex("""(?i)משלוח|חביל[הות]|שליח|דבר\s+דואר|לוקר|נקודת\s+ה?איסוף|delivery|deliver|package|parcel|courier|shipment""")
    /** Waiting to be picked up: something to do, even with no date. */
    private val PICKUP = Regex("""(?i)ממתי(?:ן|נה|נים|נות)|מחכ(?:ה|ים|ות)\s+לך|לאיסוף|ready\s+for\s+pickup|awaiting\s+(?:pickup|collection)""")

    /** Whether a service's SMS is worth a reminder: it speaks of an
     *  appointment, a payment, a deadline or a delivery, and says when — or
     *  that one is cancelled or moved — or of a parcel waiting to be picked
     *  up; and isn't an ad. */
    fun worthReading(text: String): Boolean {
        if (CODE.containsMatchIn(text) || isAd(text)) return false
        val delivery = DELIVERY.containsMatchIn(text)
        return (CUE.containsMatchIn(text) || delivery) &&
            (DATE.containsMatchIn(text) || TIME.containsMatchIn(text) || CANCEL.containsMatchIn(text)) ||
            delivery && PICKUP.containsMatchIn(text)
    }

    private val AD_MARK = Regex("""(?i)(?<!\p{L})פרסומת(?!\p{L})|\badvertisement\b""")
    private val UNSUBSCRIBE = Regex("""(?i)להסרה|להסרת|(?<!\p{L})הסר(?!\p{L})|unsubscribe|\bstop\b""")
    private val SALE = Regex("""(?i)מבצע|הנח[הות]|\d+\s*%|קופון|הטב[הות]|במחיר|חינם|sale|discount|coupon|\boffer\b|\bdeals?\b""")

    /**
     * An ad: marked "פרסומת", as the law asks of ads by SMS; or with a way to
     * unsubscribe and a sales pitch ("הנחה", "10%", "מבצע"). A way to
     * unsubscribe alone isn't one: a clinic's appointments come with
     * "להסרה" too. Never summarized (a store's sale became "reply הסר to
     * unsubscribe", a reminder, 14.10.2026).
     */
    fun isAd(text: String): Boolean = AD_MARK.containsMatchIn(text) || UNSUBSCRIBE.containsMatchIn(text) && SALE.containsMatchIn(text)
}
