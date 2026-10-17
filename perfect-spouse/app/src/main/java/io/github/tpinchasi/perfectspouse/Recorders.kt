package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.os.Build
import android.telecom.TelecomManager

/**
 * Which Phone app records the calls on this phone, and so what the app can
 * do with them (ROADMAP §9):
 *  - SAMSUNG: Samsung's own, into a folder the app reads as the call goes
 *    (LiveSession), with a switch the app can read (Health.autoRecord);
 *  - OWN: another maker's own Phone app (Xiaomi, OPPO, Huawei, vivo… mostly
 *    on models sold in China and India), into a folder the app reads once
 *    the call is over (Recordings);
 *  - GOOGLE: Google's Phone app (Pixels, and most other phones sold
 *    elsewhere), which keeps its recordings where no other app can read
 *    them: one can be shared into the app by hand (SharedCalls).
 */
object Recorders {
    enum class Kind { SAMSUNG, OWN, GOOGLE }

    const val GOOGLE_DIALER = "com.google.android.dialer"

    fun kind(manufacturer: String, dialer: String?): Kind = when {
        dialer == GOOGLE_DIALER -> Kind.GOOGLE
        manufacturer.equals("samsung", ignoreCase = true) -> Kind.SAMSUNG
        else -> Kind.OWN
    }

    fun kind(context: Context): Kind = kind(Build.MANUFACTURER, dialer(context))

    /** The phone's Phone app (no permission needed to ask). */
    fun dialer(context: Context): String? = runCatching { context.getSystemService(TelecomManager::class.java).defaultDialerPackage }.getOrNull()

    /** Calls are transcribed as they go only from Samsung's recorder: it
     *  writes AAC as the call goes, which the app can read half-written. */
    fun live(context: Context) = kind(context) == Kind.SAMSUNG

    /**
     * Where each maker's own Phone app keeps auto-record, for setup (as
     * Samsung's steps): from guides on the web (17.10.2026: OPPO's support
     * site; Xiaomi, Huawei and vivo from third-party guides). Menu names
     * differ between versions and regions, so each ends with searching the
     * phone's settings; and some regions have no call recording at all.
     */
    fun howTo(manufacturer: String = Build.MANUFACTURER): String {
        val open = "1. לפתוח את הגדרות השיחות (בכפתור כאן למטה), או באפליקציית הטלפון: ⋮ ← ״הגדרות״\n"
        val steps = when (manufacturer.lowercase()) {
            "xiaomi", "redmi", "poco" ->
                open + "2. ״הקלטת שיחות״\n3. להפעיל ״הקלטה אוטומטית של שיחות״ ולבחור ״כל המספרים״"
            "oppo", "realme", "oneplus" ->
                open + "2. ״הקלטת שיחות״\n3. להפעיל הקלטה אוטומטית ולבחור ״כל השיחות״\n" +
                    "(בגרסאות ישנות: הגדרות הטלפון ← ״אפליקציות מערכת״ ← ״שיחות״ ← ״הקלטת שיחות״)"
            "huawei", "honor" ->
                open + "2. תחת ״כללי״: ״הקלטה אוטומטית של שיחות״\n3. להפעיל ולבחור ״כל השיחות״"
            "vivo", "iqoo" ->
                open + "2. ״הקלטת שיחות״ (או ״הגדרות הקלטה״)\n3. לבחור ״להקליט אוטומטית את כל השיחות״\n" +
                    "(בגרסאות ישנות: הגדרות הטלפון ← ״טלפון״ ← ״הגדרות הקלטה״)"
            else ->
                open + "2. ״הקלטת שיחות״ (לפעמים בתוך ״הגדרות נוספות״)\n3. להפעיל הקלטה אוטומטית של כל השיחות"
        }
        return steps + "\n\nלא מוצאים? לחפש ״הקלטה״ בהגדרות של הטלפון. אין שם הקלטת שיחות? הטלפון הזה לא מקליט שיחות, ואפשר לסכם רק הודעות."
    }

    /** The maker, as people here call it, for setup's words. */
    fun maker(manufacturer: String = Build.MANUFACTURER): String = when (manufacturer.lowercase()) {
        "samsung" -> "סמסונג"
        "xiaomi", "redmi", "poco" -> "שיאומי"
        "huawei" -> "וואווי"
        "asus" -> "אסוס"
        "motorola" -> "מוטורולה"
        "oneplus" -> "OnePlus"
        "oppo" -> "OPPO"
        "realme" -> "realme"
        "honor" -> "Honor"
        "vivo", "iqoo" -> "vivo"
        "hmd global", "nokia" -> "נוקיה"
        else -> manufacturer.replaceFirstChar { it.uppercase() }
    }
}
