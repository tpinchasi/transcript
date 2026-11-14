package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.os.SystemClock
import android.util.Log
import io.github.tpinchasi.calltranscripts.llama.EngineFailure
import io.github.tpinchasi.calltranscripts.llama.LlamaLib
import java.io.File
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CancellationException

/**
 * Summarizes a transcript on the phone with a small language model (Gemma 4
 * E4B via llama.cpp).
 *
 * Model and prompt came out of a bake-off on a real Hebrew call: the 2B
 * models (Gemma E2B, DictaLM 1.7B) either retold the call turn by turn or
 * got facts wrong when asked to summarize; Gemma E4B with the summary-style
 * prompt below wrote a real, mostly accurate summary. The prompt gives the
 * call details the app knows and puts the instructions after the
 * transcript. Summarizing a normal call in small pieces one after another
 * was tested too, and was worse, so normal calls go in one pass.
 *
 * Long calls that don't fit the model's context are split into ~3,000-token
 * parts (about 7-8 minutes) at speaker turns; each part is summarized, and
 * the part summaries are combined into one, in rounds if needed.
 */
class Summarizer(
    private val context: Context,
    private val modelFile: File,
    /** At most (Device.summaryThreads); fewer while the work is gentle (Device.limit), checked at each pass. */
    private val threads: Int,
) {
    companion object {
        const val CONTEXT_TOKENS = 8192
        /** For [ask]: a sentence or two in, three lines out. */
        private const val ASK_CONTEXT_TOKENS = 2048
        private const val MAX_OUTPUT_TOKENS = 1100  // room for the "to remember" section too
        /** Inputs up to this size go in one pass (leaves room for prompt + reply). */
        private const val SINGLE_PASS_TOKENS = 5500
        private const val PART_TOKENS = 3000
        /** What the chat template adds around the system and user text (llama_jni). */
        private const val TEMPLATE_TOKENS = 64
        private const val TEMPERATURE = 0.2f
        /** One speaker talking longer than this (in characters, ~500 tokens)
         *  goes on several lines, so a long call can always be split into
         *  parts — even if everything got the same speaker. */
        private const val MAX_LINE_CHARS = 2000

        // Summary style (prompt "A" in the bake-off): an overview plus at most
        // five topic-grouped points, in the model's own words. The earlier
        // "be concrete, only what was said" prompt made the model retell the
        // call turn by turn instead of summarizing it.
        private const val SYSTEM_HE = """אתה כותב סיכומים קצרים של שיחות טלפון, בעברית.
- סיכום הוא לא שחזור של השיחה: אל תעבור על השיחה משפט אחרי משפט, ואל תכתוב "דובר א אמר" או "דובר ב ציין". אל תצטט.
- כתוב במילים שלך מה קרה ומה הוחלט, כמו שהיית מספר לחבר על השיחה.
- קבץ לפי נושאים, לא לפי הסדר שבו דיברו. דלג על שיחת חולין ועל דברים לא מובנים.
- כתוב רק דברים שעולים מהשיחה. אם משהו לא ברור, השמט אותו.
- התמלול נוצר אוטומטית ויש בו מילים שגויות; סימון הדוברים עלול להיות שגוי.
- כתוב בעברית בלבד: בלי מילים בערבית או בשפה אחרת, חוץ משמות ומונחים כפי שנאמרו."""

        private const val FORMAT_HE = """כתוב סיכום במבנה הזה, וקצר ככל האפשר:
**בקצרה:** 2 עד 4 משפטים — על מה השיחה ומה המצב.
**עיקרי הדברים:** עד 5 נקודות, אחת לכל נושא, כל אחת עד 15 מילים. כלול שמות, תאריכים ומספרים חשובים.
**להמשך:** מה צריך לעשות או מה תוכנן, ומתי. אם אין — "אין"."""

        // Long calls: each part becomes concrete notes (accurate, not yet a
        // summary); the notes are then compressed into the summary above.
        private const val PART_FORMAT_HE = """כתוב רשימה של הפרטים החשובים שעלו בחלק הזה של השיחה: 4 עד 10 נקודות קצרות, כל אחת עם פרט קונקרטי (שם, תאריך, חודש, מספר או חברה), וכן מה מישהו אמר שיעשה. כתוב רק מה שנאמר."""

        private const val SYSTEM_EN = """You write short summaries of phone calls.
- A summary is not a retelling: don't walk through the call line by line, and don't write "Speaker A said" or "Speaker B mentioned". Don't quote.
- Say in your own words what happened and what was decided, as if telling a friend about the call.
- Group by topic, not by the order things were said. Skip small talk and anything unclear.
- Only write what comes from the call. If something is unclear, leave it out.
- The transcript is automatic and has wrong words; speaker labels may be wrong."""

        private const val FORMAT_EN = """Write a summary in this structure, as short as possible:
**In short:** 2 to 4 sentences — what the call was about and where things stand.
**Main points:** up to 5 points, one per topic, each at most 15 words. Include important names, dates and numbers.
**Next steps:** what needs doing or was planned, and when. If none, "None"."""

        private const val PART_FORMAT_EN = """List the important details from this part of the call: 4 to 10 short points, each with a concrete detail (name, date, month, number or company), and what anyone said they'd do. Only what was said."""

        // WhatsApp messages (Chats.kt): the call summary's style, with the
        // next steps as reminders with a due time the app schedules
        // (Chats.parseTasks reads the "תזכורות"/"Reminders" lines back).
        // The user's own instructions for the contact (ContactProfile) go in
        // {criteria} and after the format (see withProfile).
        // A delivery got no event or reminder without its rule ("יגיע היום בין
        // 14:00-18:00": only the summary said so, 16.10.2026). A booking is an
        // event (asked for, 25.10.2026: Airbnb's confirmed stay became a task,
        // and its check-out a second event); an email's buttons ("שליחת הזמנה
        // לאורחים") and Google's "you can manage the account…", in an email
        // saying nothing needs doing, were reminders every time, tried with
        // llama.cpp. The rules are general, not about kinds of services or
        // actions (asked for).
        private const val SYSTEM_CHAT_HE = """אתה מסכם הודעות WhatsApp ו-SMS ומוציא מהן תזכורות, בעברית.
- סיכום הוא לא שחזור: אל תעבור על ההודעות אחת אחרי השנייה, ואל תצטט.
- כתוב במילים שלך מה קרה, מה הוחלט ומה מחכה למישהו, כמו שהיית מספר לחבר.
- קבץ לפי נושאים, לא לפי הסדר. דלג על ברכות, אימוג'ים ושיחת חולין.
- כתוב רק דברים שעולים מההודעות. אם משהו לא ברור, השמט אותו.
- "אני" הוא בעל הטלפון. הודעות קוליות תומללו אוטומטית ויש בהן מילים שגויות.
- בהזמנה (לחתונה, ליום הולדת): האירוע הולך ל"אירועים", ומה שהמוזמנים מתבקשים לעשות או להביא — לתזכורות.
- משלוח, שליח, חבילה או דבר דואר: אם הוא מגיע ביום מסוים — אירוע, "משלוח מ-מי ששלח מגיע | מועד", והשעה היא תחילת טווח השעות, או השעה שעד אליה יגיע ("עד 13:00" — 13:00). אם הוא ממתין לאיסוף — תזכורת שלי, "לאסוף את החבילה (או את המכתב) מ-המקום | המועד האחרון לאיסוף", לא מה שצריך להביא איתך.
- תור או הזמנה למועד מסוים הם אירוע במועד שלהם, גם בהודעה מגוף או משירות — לא תזכורת להגיע.
- בהודעה מגוף או משירות, קישורים, כפתורים ואפשרויות שההודעה מציעה אינם תזכורות.
- כתוב בעברית בלבד: בלי מילים בערבית או בשפה אחרת, חוץ משמות ומונחים כפי שנכתבו."""

        /** The reminders line, for messages and calls (replacing a call
         *  summary's "להמשך"): {in} is where it was said. "All, even small
         *  ones" because without it Gemma dropped some ("buy flowers and wine
         *  on the way", every time), tried on sample Hebrew calls and chats. */
        /** An empty section is "0", not "אין": the model wrote "אין" in words of
         *  its own ("אין תזכורות פעילות", misspelled "אין תזכירות"), each
         *  saved as a reminder until Chats.isNothing knew it. With "0", 79 of
         *  96 empty sections came back as "0" (8 calls, 3 runs each, 15.10.2026);
         *  the rest are still "אין …", which Chats.isNothing catches. */
        /** Events get their own section: listed with the reminders, Gemma
         *  left out the wedding of an invitation (nothing to "do"); on their
         *  own it listed them, with their times. "למה": a few words of reason
         *  on each line (Chats.whyOf), kept with the item for the user (asked
         *  for, 22.10.2026); Gemma wrote it without its label once in two
         *  runs, so the parser takes it either way. An event of several days
         *  is one line, start to end: an Airbnb stay's check-out was a second
         *  event (25.10.2026); Chats.parseTasks takes the start. */
        private const val EVENTS_HE = """**אירועים:** אירועים שנקבעו או שאני מוזמן אליהם (חתונה, יום הולדת, פגישה, ביקור, תור, משלוח שמגיע), שורה לכל אירוע, בצורה: "- מה ואיפה | מועד | למה: על סמך מה, עד 10 מילים". כש{in} נאמר של מי האירוע, כתוב את זה ב"מה". המועד בצורה YYYY-MM-DD HH:MM, או YYYY-MM-DD בלי שעה; אירוע של כמה ימים — שורה אחת, "מועד ההתחלה עד מועד הסיום"; ליד תאריכים בהודעות כתוב בסוגריים מרובעים התאריך המלא — העתק אותו משם; כשכתובים שם שני תאריכים, המילה יכולה להתכוון לשניהם — בחר את זה שמתאים למה שנאמר. אם אין — "0"."""
        private const val EVENTS_EN = """**Events:** events that were set or that I'm invited to (a wedding, a birthday, a meeting, a visit, an appointment, a delivery coming), one line per event, as: "- What and where | when | why: what says so, up to 10 words". When it's said whose the event is, write it in "What". "When" as YYYY-MM-DD HH:MM, or YYYY-MM-DD without a time; an event of several days is one line, "start to end"; dates in the messages have the full date after them in square brackets — copy it from there; where two dates are given, the word may mean either — pick the one that fits what was said. If none, "0"."""

        private const val REMINDERS_HE = """**תזכורות:** {criteria}, שורה לכל תזכורת — גם כמה בקשות באותו משפט, כל אחת בשורה משלה — בצורה: "- מי: מה לעשות | מועד | למה: על סמך מה, עד 10 מילים". "מי" הוא מי שיעשה את זה, "אני" או שם האדם: "אני" הוא רק בעל הטלפון, ומי שאומר על עצמו "אני אעשה" — זה הוא, בשמו; ומה שביקשתי ממישהו לעשות — שלו, בשמו, לא שלי.{who} בהזמנה, כל מה שהמוזמנים מתבקשים לעשות או להביא (למשל "נא לאשר הגעה", "להביא אוכל לפיקניק") הוא {guests}, כל דבר בשורה משלו; מה שהמארגנים יעשו הוא שלהם, בשם שלהם. בקשה בתנאי ("אם אין באפשרותך להגיע — לבטל", "מי שיש לו רכב — לעדכן"), ואפשרות לבטל או לשנות תור או אירוע, אינן תזכורות. כתוב כל תזכורת כך שתובן גם לבד, עם בשביל מה היא. המועד בצורה YYYY-MM-DD HH:MM, או YYYY-MM-DD בלי שעה, ורק אם נאמר {in}; ליד מילים כמו "מחר" או "יום שלישי" כתוב בסוגריים מרובעים התאריך שלהן — העתק אותו משם; כשכתובים שם שני תאריכים, המילה יכולה להתכוון לשניהם — בחר את זה שמתאים למה שנאמר. אם משהו צריך להיעשות לקראת אירוע (פגישה, ביקור, חתונה), המועד הוא של האירוע. אם אין מועד, השמט את "| מועד". אם נאמר שזה חוזר (כל יום, כל שבוע, כל יום שלישי, כל חודש), הוסף בסוף השורה "| חוזר: " ואיך, עם השעה אם נאמרה (למשל "| חוזר: כל יום שלישי ב-17:00"). אם אין — "0"."""

        /** Perfect Spouse: personal details worth keeping (Chats.parseNotes),
         *  after the reminders so they don't crowd them out. {where} is where
         *  it was said. Tried with llama.cpp on a sample call with a wife:
         *  without "even ones said in passing" and the examples in brackets,
         *  the scarf she saw and liked (a gift idea) and "tired of sushi" were
         *  left out; with them, kept in each run. The reminders came out the
         *  same as without this section, on the sample calls and chats. */
        private const val NOTES_HE = """**לזכור:** פרטים אישיים על האנשים {where} (לא עליי) ששווה לזכור גם בעוד חודש, גם כאלה שנאמרו בדרך אגב: מה אוהבים ומה לא (אוכל, בגדים, מקומות), דברים שראו ורצו ורעיונות למתנה, מידות ותחביבים, מה מעסיק או מדאיג, ותאריכים ואנשים חשובים בחייהם. רק מה שנאמר, כל פרט בשורה משלו, בצורה: "- פרט". אל תחזור על בקשות ואירועים שכבר כתבת. אם אין — "0"."""
        private const val NOTES_EN = """**To remember:** personal details about the people {where} (not me) worth remembering a month from now, even ones said in passing: likes and dislikes (food, clothes, places), things they saw and wanted and gift ideas, sizes and hobbies, what's on their mind or worrying them, and important dates and people in their lives. Only what was said, each detail on its own line, as: "- detail". Don't repeat requests or events already listed. If none, "0"."""
        /** With what's already saved listed (Chats.summaryInput): which of it the messages cancel or move (Chats.parseChanges). */
        /** Earlier messages with the new ones (Chats.summaryInput's `earlier`): a minute after the last
         *  message, summaries come in parts; the parts before are read with them, so a reply, a change
         *  or "never mind" is understood and nothing is made twice (the user's, 4.11.2026). */
        private const val EARLIER_CONTEXT_HE = """**הודעות קודמות:** השורות שלפני "=== הודעות חדשות ===" הן ההודעות האחרונות שלפני אלה, וכבר סוכמו: הן רק בשביל ההקשר. כתוב את הסיכום, האירועים והתזכורות רק על ההודעות החדשות, והיעזר בקודמות כדי להבין אותן (תשובה, המשך או שינוי של מה שנאמר קודם). אל תכתוב שוב אירוע או תזכורת שעולים רק מההודעות הקודמות."""
        private const val EARLIER_CONTEXT_EN = """**Earlier messages:** the lines before "=== New messages ===" are the last messages before these, already summarized: they're only context. Write the summary, events and reminders about the new messages only, using the earlier ones to understand them (a reply, a follow-up, or a change to what was said). Don't list again an event or reminder that comes only from the earlier messages."""
        /** The same conversation going on (its summary is written again, whole): the earlier part too, in the summary. */
        private const val EARLIER_ROLLING_HE = """**הודעות קודמות:** השורות שלפני "=== הודעות חדשות ===" הן תחילת אותה שיחה, וכבר סוכמו. כתוב את "בקצרה" ואת "עיקרי הדברים" על כל השיחה, הקודמות והחדשות יחד. אירועים ותזכורות — רק מההודעות החדשות, כולל מה שהן מבקשות בעקבות הקודמות: מה שעלה מהקודמות כבר נשמר, ואל תכתוב אותו שוב."""
        private const val EARLIER_ROLLING_EN = """**Earlier messages:** the lines before "=== New messages ===" are the start of the same conversation, already summarized. Write "In short" and "Key points" about the whole conversation, earlier and new together. Events and reminders only from the new messages, including what they ask following the earlier ones: what came from the earlier ones is saved already; don't list it again."""

        private const val CHANGES_HE = """**ביטולים ושינויים:** רק אם {in} נאמר שאחד מהאירועים או מהתזכורות שכבר נשמרו (הרשימה הממוספרת ב{details}) בוטל, זז, או שכבר אין בו צורך (כבר נעשה, או שביקשו לוותר עליו): שורה לכל אחד, בצורה "- בוטל: מספר" (גם למה שכבר אין בו צורך) או "- זז: מספר | מועד חדש", המועד בצורה YYYY-MM-DD HH:MM. מה שזז — אל תכתוב אותו שוב באירועים; על מה שבוטל — אל תכתוב תזכורת. אם אין — "0"."""
        private const val CHANGES_EN = """**Changes:** only if {in} says one of the events or reminders already saved (the numbered list in the {details}) was cancelled, moved, or isn't needed any more (done already, or let go): one line each, as "- Cancelled: number" (for what isn't needed too) or "- Moved: number | new time", the time as YYYY-MM-DD HH:MM. Don't list what moved again under Events, nor write a reminder about what's cancelled. If none, "0"."""
        private const val PART_NOTES_HE = " וכן פרטים אישיים ששווה לזכור (מה אוהבים, משאלות, מה מעסיק)."
        private const val PART_NOTES_EN = " Also personal details worth remembering (likes, wishes, what's on their mind)."

        private const val FORMAT_CHAT_HE = """כתוב במבנה הזה, וקצר ככל האפשר:
**בקצרה:** 1 עד 3 משפטים — על מה ההודעות ומה המצב.
**עיקרי הדברים:** עד 5 נקודות, אחת לכל נושא, כל אחת עד 15 מילים. כלול שמות, תאריכים ומספרים חשובים.
""" + EVENTS_HE + "\n" + REMINDERS_HE


        private const val CRITERIA_HE = "כל דבר שמישהו ביקש שייעשה או הבטיח לעשות"
        private const val ALL_HE = ", כל הבקשות בלי לדלג, גם קטנות (למשל לקנות משהו בדרך)"
        /** A service's: only what it asks; not "all, even small ones", which made
         *  every button and option of an email a reminder (25.10.2026). */
        private const val SERVICE_CRITERIA_HE = "רק מה שההודעה מבקשת ממני לעשות; אם כתוב בה שלא צריך לעשות דבר — אין"
        /** Messages: what I sent (a picture of tasks for my wife) isn't mine to do. */
        private const val MINE_SENT_HE = " מה שאני כתבתי או שלחתי (גם בתמונה) אינו תזכורת שלי: זה רקע לתשובות של האחרים."
        /** A call: what I say is background, as what I send is in messages (17.10.2026). */
        private const val MINE_SAID_HE = " מה ש\"אני\" אומר בשיחה — מה שביקשתי ממישהו, ודברים שאמרתי שצריך לעשות — אינו תזכורת שלי: זה רקע לשיחה. תזכורת שלי היא רק מה שהצד השני ביקש ממני."
        /** A group: only what's addressed to me is mine; the rest is everyone's. */
        private const val MINE_GROUP_HE = " בקבוצה, תזכורת היא שלי רק אם פנו אליי (בשמי, או בתשובה להודעה שלי); בקשה או שאלה לכל הקבוצה — של \"כולם\"."
        private const val MY_CRITERIA_HE = "רק דברים מהסוג שביקשתי: "
        private const val MY_FOCUS_HE = "בחלקים \"בקצרה\" ו\"עיקרי הדברים\", התמקד במה שחשוב לי: "
        private const val PART_ALSO_HE = "שים לב במיוחד ל: "

        private const val PART_FORMAT_CHAT_HE = """כתוב רשימה של הפרטים החשובים שעלו בחלק הזה של ההודעות: 4 עד 10 נקודות קצרות, כל אחת עם פרט קונקרטי (שם, תאריך, מספר, מקום או חברה), וכן כל מה שמישהו ביקש שייעשה או הבטיח לעשות, ומי. כתוב רק מה שנכתב."""

        private const val SYSTEM_CHAT_EN = """You summarize WhatsApp and SMS messages and pick out reminders from them.
- A summary is not a retelling: don't walk through the messages one by one, and don't quote.
- Say in your own words what happened, what was decided and what's waiting on someone, as if telling a friend.
- Group by topic, not by order. Skip greetings, emoji and small talk.
- Only write what comes from the messages. If something is unclear, leave it out.
- "Me" is the phone's owner. Voice messages were transcribed automatically and have wrong words.
- In an invitation (a wedding, a birthday): the event goes under "Events", and what guests are asked to do or bring goes under reminders.
- A delivery, a courier, a parcel or a registered letter: if it comes on a given day — an event, "Delivery from the sender arrives | when", at the start of the time window, or at the time it comes by ("by 13:00" — 13:00). If it's waiting to be picked up — my reminder, "Pick up the parcel (or the letter) from the place | the last day to pick it up", not what to bring along.
- An appointment or a booking for a given time is an event at that time, in a message from an organisation or a service too — not a reminder to attend.
- In a message from an organisation or a service, the links, buttons and options it offers aren't reminders."""

        private const val REMINDERS_EN = """**Reminders:** {criteria}, one line per reminder — several requests in one sentence each get their own line — as: "- Who: what to do | when | why: what says so, up to 10 words". "Who" is whoever will do it, "Me" or the person's name: "Me" is only the phone's owner, and someone who says "I'll do it" is themselves, by name; and what I asked someone to do is theirs, by name, not mine.{who} In an invitation, everything guests are asked to do or bring (e.g. "please RSVP", "bring food for the picnic") is {guests}, each on its own line; what the hosts will do is theirs, under their name. A conditional request ("if you can't make it, cancel", "anyone with a car, let us know"), and an option to cancel or change an appointment or event, aren't reminders. Write each reminder so it makes sense on its own, with what it's for. "When" as YYYY-MM-DD HH:MM, or YYYY-MM-DD without a time, and only if {in}; words like "tomorrow" or "Tuesday" have their date after them in square brackets — copy it from there; where two dates are given, the word may mean either — pick the one that fits what was said. If something is to be done for an event (a meeting, a visit, a wedding), the time is the event's. If there's no time, leave out "| when". If it's said to repeat (every day, every week, every Tuesday, every month), add "| repeats: " and how at the end of the line, with the hour if said (e.g. "| repeats: every Tuesday at 17:00"). If none, "0"."""

        private const val FORMAT_CHAT_EN = """Write in this structure, as short as possible:
**In short:** 1 to 3 sentences — what the messages are about and where things stand.
**Main points:** up to 5 points, one per topic, each at most 15 words. Include important names, dates and numbers.
""" + EVENTS_EN + "\n" + REMINDERS_EN


        private const val CRITERIA_EN = "everything someone asked to be done or promised to do"
        private const val ALL_EN = ", all of them without skipping any, even small ones (e.g. buying something on the way)"
        private const val SERVICE_CRITERIA_EN = "only what the message asks me to do; if it says nothing needs doing, none"
        private const val MINE_SENT_EN = " What I wrote or sent (a picture too) isn't a reminder of mine: it's background for the others' replies."
        private const val MINE_SAID_EN = " What \"Me\" says in the call (what I asked of someone, and things I said need doing) isn't a reminder of mine: it's background. My reminders are only what the other side asked of me."
        private const val MINE_GROUP_EN = " In a group, a reminder is mine only if it was addressed to me (by name, or in reply to a message of mine); a request or question to the whole group is \"Everyone\"'s."
        private const val MY_CRITERIA_EN = "only things of the kind I asked for: "
        private const val MY_FOCUS_EN = "In \"In short\" and \"Main points\", focus on what matters to me: "
        private const val PART_ALSO_EN = "Pay special attention to: "

        private const val PART_FORMAT_CHAT_EN = """List the important details from this part of the messages: 4 to 10 short points, each with a concrete detail (name, date, number, place or company), and everything someone asked to be done or promised to do, and who. Only what was written."""

        private val CALL_HE = Style(
            SYSTEM_HE, FORMAT_HE, PART_FORMAT_HE, "תמלול השיחה:",
            { i, n -> "זהו חלק $i מתוך $n של התמלול:" }, { "### חלק $it" },
            "להלן פרטים מחלקים עוקבים של השיחה:",
            "להלן רשימות מכל חלקי השיחה, לפי הסדר. כתוב מהן סיכום אמיתי וקצר של כל השיחה, ושמור על שמות, תאריכים ומספרים:",
        )
        private val CALL_EN = Style(
            SYSTEM_EN, FORMAT_EN, PART_FORMAT_EN, "Transcript:",
            { i, n -> "This is part $i of $n of the transcript:" }, { "### Part $it" },
            "Here are details from consecutive parts of the call:",
            "Here are notes from all parts of the call, in order. Write a real, short summary of the whole call from them, keeping names, dates and numbers:",
        )
        private val CHAT_HE = Style(
            SYSTEM_CHAT_HE, FORMAT_CHAT_HE, PART_FORMAT_CHAT_HE, "ההודעות:",
            { i, n -> "זהו חלק $i מתוך $n של ההודעות:" }, { "### חלק $it" },
            "להלן פרטים מחלקים עוקבים של ההודעות:",
            "להלן רשימות מכל חלקי ההודעות, לפי הסדר. כתוב מהן סיכום אמיתי וקצר של הכול, ושמור על שמות, תאריכים, מספרים ותזכורות:",
        )
        private val CHAT_EN = Style(
            SYSTEM_CHAT_EN, FORMAT_CHAT_EN, PART_FORMAT_CHAT_EN, "Messages:",
            { i, n -> "This is part $i of $n of the messages:" }, { "### Part $it" },
            "Here are details from consecutive parts of the messages:",
            "Here are notes from all parts of the messages, in order. Write a real, short summary of everything from them, keeping names, dates, numbers and reminders:",
        )

        /** The prompts of a chat summary done in one pass: system, user. (To
         *  try the prompt out on a computer; see ChatsTest.) */
        /** `changes`: the input lists what's saved (Chats.savedList): ask which of it is cancelled or moved. */
        private fun withEarlier(style: Style, hebrew: Boolean, earlier: Earlier): Style = when (earlier) {
            Earlier.NONE -> style
            Earlier.CONTEXT -> style.copy(format = style.format + "\n" + if (hebrew) EARLIER_CONTEXT_HE else EARLIER_CONTEXT_EN)
            Earlier.ROLLING -> style.copy(format = style.format + "\n" + if (hebrew) EARLIER_ROLLING_HE else EARLIER_ROLLING_EN)
        }

        private fun withChanges(style: Style, hebrew: Boolean, changes: Boolean, call: Boolean = false): Style {
            if (!changes) return style
            val section = (if (hebrew) CHANGES_HE else CHANGES_EN)
                .replace("{in}", if (hebrew) (if (call) "בשיחה" else "בהודעות") else (if (call) "the call" else "the messages"))
                .replace("{details}", if (hebrew) (if (call) "פרטי השיחה" else "פרטי ההודעות") else (if (call) "call details" else "message details"))
            return style.copy(format = style.format + "\n" + section)
        }

        /** A call's language: Hebrew if Whisper heard Hebrew, or the words are mostly Hebrew. */
        fun isHebrew(t: Transcript): Boolean = t.language == "he" || t.segments.joinToString(" ") { it.text }
            .let { w -> w.count { it in '֐'..'׿' } > w.count { it in 'A'..'z' } }

        /** A call's input: its header — with what's saved with the person,
         *  numbered (the call may cancel or move some of it) — and its lines,
         *  date words with their dates (as in messages, Chats.annotateDates). */
        fun callInput(
            title: String, time: java.time.LocalDateTime, transcript: Transcript, hebrew: Boolean,
            about: String, me: String, open: List<ChatTask>,
        ): Pair<String, List<String>> =
            header(title, time, transcript, hebrew, about, me) + Chats.savedList(open, hebrew) to
                turns(transcript, hebrew, me).map { Chats.annotateDates(it, time.toLocalDate()) }

        /** One line per speaker turn (long ones split, see MAX_LINE_CHARS),
         *  labelled with the speaker's name if renamed, else "דובר א/ב/…"
         *  (Hebrew labels summarized better than "Speaker 1"); the owner
         *  (`me`, MyVoice) as "אני", as in messages: by name, their "I'll
         *  do it"s became the owner's reminders (a call with a wife, 14.10.2026). */
        private fun turns(t: Transcript, hebrew: Boolean, me: String = ""): List<String> {
            if (t.speakers.isEmpty()) return t.segments.map { it.text }
            val letters = if (hebrew) "אבגדהוזחטי" else "ABCDEFGHIJ"
            fun label(i: Int): String {
                val name = t.speakers[i]
                return when {
                    me.isNotBlank() && name.trim() == me.trim() -> if (hebrew) "אני" else "Me"
                    name != "Speaker ${i + 1}" -> name
                    else -> (if (hebrew) "דובר " else "Speaker ") + letters[i % letters.length]
                }
            }
            val out = mutableListOf<String>()
            var prev: Int? = null
            for (s in t.segments) {
                if (out.isNotEmpty() && s.speaker == prev && out.last().length < MAX_LINE_CHARS) out[out.size - 1] += " " + s.text
                else out += "${label(s.speaker!!)}: ${s.text}"
                prev = s.speaker
            }
            return out
        }

        private fun header(title: String, time: java.time.LocalDateTime, t: Transcript, hebrew: Boolean, about: String, me: String): String {
            val locale = if (hebrew) Locale.forLanguageTag("he") else Locale.ENGLISH
            val date = time.format(DateTimeFormatter.ofPattern("d MMMM yyyy", locale))
            // The day as reminders' times are asked for (YYYY-MM-DD).
            val day = time.format(DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd", locale))
            val who = about.trim().replace('\n', ' ')
            // Only the start transcribed (Settings.callMinutes): said, so the
            // summary doesn't take the cut for the call's end.
            val whole = t.wholeDuration
            return if (hebrew) "פרטי השיחה: שיחת טלפון עם $title, $date ($day), משך ${formatTime(whole ?: t.duration)} דקות." +
                (if (whole != null) " כאן רק ${formatTime(t.duration)} הדקות הראשונות שלה; השיחה נמשכה אחרי זה." else "") +
                (if (me.isNotBlank()) " \"אני\" (בעל הטלפון) הוא $me." else "") +
                (if (who.isNotEmpty()) "\nמי זה $title: $who" else "")
            else "Call details: phone call with $title, $date ($day), length ${formatTime(whole ?: t.duration)}." +
                (if (whole != null) " Only its first ${formatTime(t.duration)} are here; it went on after that." else "") +
                (if (me.isNotBlank()) " \"Me\" (the phone's owner) is $me." else "") +
                (if (who.isNotEmpty()) "\nWho $title is: $who" else "")
        }

        /** The prompts of a chat's summary, for [write] (the Mac's tests). */
        internal fun chatPrompts(header: String, hebrew: Boolean, focus: String = "", remind: String = "", changes: Boolean = false, group: Boolean = false, service: Boolean = false, earlier: Earlier = Earlier.NONE) =
            Prompts(chatStyle(hebrew, focus, remind, changes, group, service, earlier), header)

        /**
         * The summary of `lines` (see [run]): in one pass if they fit, or else
         * in parts, each part's notes then merged. `chat` answers one pass
         * (its user prompt, and where it is in the progress). `atBreaks`: a
         * part ends where the conversation stopped — a new day, or a break
         * of an hour or more (Chats.summaryInput's lines) — rather than
         * wherever it's full, so a talk isn't cut in two (7.11.2026).
         */
        internal fun write(p: Prompts, lines: List<String>, tokens: (String) -> Int, atBreaks: Boolean, chat: (user: String, base: Float, span: Float) -> String): String {
            val all = lines.joinToString("\n")
            // A pass has to fit the context with the instructions and the
            // reply: a week of a parents' group, under SINGLE_PASS_TOKENS by
            // itself, came to 7264 tokens with them and failed (30.10.2026).
            val systemTokens = tokens(p.system)
            fun fits(user: String) = systemTokens + tokens(user) + TEMPLATE_TOKENS + MAX_OUTPUT_TOKENS <= CONTEXT_TOKENS
            val partTokens = minOf(PART_TOKENS, CONTEXT_TOKENS - TEMPLATE_TOKENS - MAX_OUTPUT_TOKENS - systemTokens - tokens(p.part(1, 1, "")))
            val single = p.single(all)
            if (tokens(all) <= SINGLE_PASS_TOKENS && fits(single)) return chat(single, 0f, 1f)
            // Map: summarize each ~PART_TOKENS part.
            val parts = if (atBreaks) splitAtBreaks(lines, partTokens, tokens) else split(lines, partTokens, tokens)
            var notes = parts.mapIndexed { i, part ->
                p.labelPart(i + 1, chat(p.part(i + 1, parts.size, part.joinToString("\n")), 0.8f * i / parts.size, 0.8f / parts.size))
            }
            // Reduce: merge part notes until they fit one final pass.
            while (notes.size > 1 && notes.joinToString("\n\n").let { tokens(it) > SINGLE_PASS_TOKENS || !fits(p.combine(it)) }) {
                val merged = split(notes, partTokens, tokens).map { group -> chat(p.merge(group.joinToString("\n\n")), 0.8f, 0f) }
                // Each note a group of its own: merging more wouldn't make them fewer.
                val stuck = merged.size >= notes.size
                notes = merged
                if (stuck) break
            }
            return chat(p.combine(notes.joinToString("\n\n")), 0.8f, 0.2f)
        }

        /** Groups consecutive items into chunks of at most `budget` tokens. */
        internal fun split(items: List<String>, budget: Int, tokens: (String) -> Int): List<List<String>> {
            val out = mutableListOf<MutableList<String>>()
            var used = 0
            for (item in items) {
                val n = tokens(item) + 1
                if (out.isEmpty() || (used + n > budget && out.last().isNotEmpty())) {
                    out += mutableListOf<String>()
                    used = 0
                }
                out.last() += item
                used += n
            }
            return out
        }

        /** Of a part, the last share it may end in early, at a break. */
        private const val BREAK_WINDOW = 0.4

        /**
         * As [split], but a chunk ends before a new day's line, or else before
         * a break's (Chats.summaryInput), the last one in its last
         * BREAK_WINDOW; where there's none, where it's full.
         */
        internal fun splitAtBreaks(lines: List<String>, budget: Int, tokens: (String) -> Int): List<List<String>> {
            val out = mutableListOf<List<String>>()
            var i = 0
            while (i < lines.size) {
                var used = 0
                var j = i
                var cut = -1
                var cutRank = 0
                while (j < lines.size) {
                    val n = tokens(lines[j]) + 1
                    if (used + n > budget && j > i) break
                    val rank = Chats.breakRank(lines[j])
                    if (j > i && rank > 0 && rank >= cutRank && used >= budget * (1 - BREAK_WINDOW)) {
                        cut = j
                        cutRank = rank
                    }
                    used += n
                    j++
                }
                val end = if (j >= lines.size || cut < 0) j else cut
                out += lines.subList(i, end)
                i = end
            }
            return out
        }

        fun chatPrompt(header: String, lines: List<String>, hebrew: Boolean, focus: String, remind: String, changes: Boolean = false, group: Boolean = false, service: Boolean = false, earlier: Earlier = Earlier.NONE): Pair<String, String> =
            Prompts(chatStyle(hebrew, focus, remind, changes, group, service, earlier), header)
                .let { it.system to it.single(lines.joinToString("\n")) }

        private fun chatStyle(hebrew: Boolean, focus: String, remind: String, changes: Boolean, group: Boolean, service: Boolean, earlier: Earlier) =
            withChanges(withEarlier(withProfile(if (hebrew) CHAT_HE else CHAT_EN, hebrew, call = false, focus.trim(), remind.trim(), group, service), hebrew, earlier), hebrew, changes)

        /** The same for a call, with its header (see header()). */
        fun callPrompt(header: String, lines: List<String>, hebrew: Boolean, focus: String, remind: String, open: List<ChatTask> = emptyList()): Pair<String, String> =
            Prompts(
                withChanges(withProfile(if (hebrew) CALL_HE else CALL_EN, hebrew, call = true, focus.trim(), remind.trim()), hebrew, open.isNotEmpty(), call = true),
                header + Chats.savedList(open, hebrew),
            ).let { it.system to it.single(lines.joinToString("\n")) }

        /** `base` with the user's instructions for the contact (ContactProfile)
         *  and the reminders line: a call's "next steps" become reminders too.
         *  Whose a reminder is: in messages, not mine for what I sent; in a
         *  `group`, mine only if addressed to me. */
        private fun withProfile(base: Style, hebrew: Boolean, call: Boolean, focus: String, remind: String, group: Boolean = false, service: Boolean = false): Style {
            val criteria = when {
                remind.isNotEmpty() -> (if (hebrew) MY_CRITERIA_HE else MY_CRITERIA_EN) + remind.replace('\n', ' ') + (if (hebrew) ALL_HE else ALL_EN)
                service -> if (hebrew) SERVICE_CRITERIA_HE else SERVICE_CRITERIA_EN
                else -> (if (hebrew) CRITERIA_HE + ALL_HE else CRITERIA_EN + ALL_EN)
            }
            val where = when {
                hebrew -> if (call) "בשיחה" else "בהודעות"
                else -> if (call) "the call says it" else "the messages say it"
            }
            val withReminders = if (call) {
                base.format.substringBeforeLast("\n") + "\n" + (if (hebrew) EVENTS_HE + "\n" + REMINDERS_HE else EVENTS_EN + "\n" + REMINDERS_EN)
            } else {
                base.format
            }
            val notesWhere = when {
                hebrew -> if (call) "בשיחה" else "בהודעות"
                else -> if (call) "in the call" else "in the messages"
            }
            val withNotes = withReminders + "\n" + (if (hebrew) NOTES_HE else NOTES_EN).replace("{where}", notesWhere)
            val who = when {
                call -> if (hebrew) MINE_SAID_HE else MINE_SAID_EN
                hebrew -> MINE_SENT_HE + (if (group) MINE_GROUP_HE else "")
                else -> MINE_SENT_EN + (if (group) MINE_GROUP_EN else "")
            }
            val guests = when {
                !group -> if (hebrew) "שלי" else "mine"
                hebrew -> "של \"כולם\""
                else -> "\"Everyone\"'s"
            }
            val format = withNotes.replace("{criteria}", criteria).replace("{in}", where).replace("{who}", who).replace("{guests}", guests) +
                (if (focus.isEmpty()) "" else "\n" + (if (hebrew) MY_FOCUS_HE else MY_FOCUS_EN) + focus.replace('\n', ' '))
            // Parts become notes first: keep what the user cares about in them.
            val also = listOf(focus, remind).filter { it.isNotEmpty() }.joinToString("; ") { it.replace('\n', ' ') }
            val partFormat = base.partFormat + (if (hebrew) PART_NOTES_HE else PART_NOTES_EN) +
                (if (also.isEmpty()) "" else " " + (if (hebrew) PART_ALSO_HE else PART_ALSO_EN) + also)
            return base.copy(format = format, partFormat = partFormat)
        }
    }

    /** `loadMs`: of `ms`, loading the model (0 if it was still loaded). */
    data class Result(val text: String, val model: String, val ms: Long, val passes: Int, val loadMs: Long = 0)

    @Volatile private var handle = 0L
    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
        handle.takeIf { it != 0L }?.let { LlamaLib.nativeCancel(it) }
    }

    /** `profile`: what the user said about the contact; `me`: the owner's
     *  name, as the transcript's speakers are named (MyVoice.kt), if set. */
    fun summarize(
        recording: Recording,
        transcript: Transcript,
        profile: ContactProfile,
        me: String,
        progress: (stage: String, fraction: Float) -> Unit,
        open: List<ChatTask> = emptyList(),
    ): Result {
        val hebrew = isHebrew(transcript)
        val (header, lines) = callInput(recording.title, recording.time, transcript, hebrew, profile.about, me, open)
        val style = withChanges(withProfile(if (hebrew) CALL_HE else CALL_EN, hebrew, call = true, profile.summaryFocus, ""), hebrew, open.isNotEmpty(), call = true)
        return run(style, header, lines, progress)
    }

    /** Summary and reminders of WhatsApp messages: `lines` from
     *  Chats.summaryInput; `focus` and `remind` the user's own instructions
     *  for this contact (ContactProfile), if any. */
    fun summarizeChat(
        header: String,
        lines: List<String>,
        hebrew: Boolean,
        focus: String,
        remind: String,
        progress: (stage: String, fraction: Float) -> Unit,
        changes: Boolean = false,
        group: Boolean = false,
        service: Boolean = false,
        earlier: Earlier = Earlier.NONE,
    ): Result = run(chatStyle(hebrew, focus, remind, changes, group, service, earlier), header, lines, progress)

    /** What the lines before the new messages are (Chats.summaryInput's `earlier`). */
    enum class Earlier {
        NONE,
        /** The last messages before them: context only. */
        CONTEXT,
        /** The same conversation's start: its summary is written again, whole (Chats.rolling). */
        ROLLING,
    }



    /** A short answer (VoiceReminder: a reminder read from what the user
     *  said), not a summary: one pass, a small context. */
    fun ask(system: String, user: String, maxTokens: Int = 160, contextTokens: Int = ASK_CONTEXT_TOKENS, temperature: Float = TEMPERATURE): String {
        val (h, loadMs) = SummaryModel.acquire(context, modelFile)
        handle = h
        LlamaLib.nativeSetHebrewOnly(h, true)
        try {
            val t0 = SystemClock.elapsedRealtime()
            val out = step { m ->
                LlamaLib.nativeChat(m, system.toByteArray(), user.toByteArray(), maxTokens, contextTokens, Device.limit(threads, SummaryModel.allOnNpu), temperature) { _, _, _ -> }
            } ?: throw CancellationException("cancelled")
            Log.i("Summarizer", "asked: ${SystemClock.elapsedRealtime() - t0}ms (loading ${loadMs}ms), ${Device.limit(threads, SummaryModel.allOnNpu)} threads" + if (Device.powerSaving()) " (power saving)" else "")
            return String(out, Charsets.UTF_8).trim()
        } finally {
            handle = 0L
            SummaryModel.release(context)
        }
    }

    /**
     * Gemma with tools, for the agents (agents/AgentRuntime): one turn per
     * call, in the OpenAI chat format (LlamaLib.nativeChatTools). Between an
     * agent's turns its context is kept (`keep`), so the next turn reads only
     * the tools' results.
     */
    fun toolModel(contextTokens: Int = CONTEXT_TOKENS, progress: (Float) -> Unit = {}): io.github.tpinchasi.perfectspouse.agents.ToolModel =
        object : io.github.tpinchasi.perfectspouse.agents.ToolModel {
            override fun turn(messages: org.json.JSONArray, tools: org.json.JSONArray, maxTokens: Int, keep: Boolean): io.github.tpinchasi.perfectspouse.agents.ToolModel.Reply {
                if (cancelled) throw CancellationException("cancelled")
                val (h, _) = SummaryModel.acquire(context, modelFile)
                handle = h
                LlamaLib.nativeSetHebrewOnly(h, true)
                try {
                    val out = step { m ->
                        LlamaLib.nativeChatTools(
                            m, messages.toString().toByteArray(), tools.toString().toByteArray(), maxTokens, contextTokens,
                            Device.limit(threads, SummaryModel.allOnNpu), TEMPERATURE, keep,
                        ) { phase, done, total -> progress(if (phase == 0) 0.7f * done / total.coerceAtLeast(1) else 0.7f + 0.3f * done / total.coerceAtLeast(1)) }
                    } ?: throw CancellationException("cancelled")
                    return io.github.tpinchasi.perfectspouse.agents.ToolModel.reply(org.json.JSONObject(String(out, Charsets.UTF_8)))
                } finally {
                    handle = 0L
                    SummaryModel.release(context)
                }
            }
        }

    /** Whether `system` and `user`, with `extra` tokens of tools and their
     *  results and a reply, fit one pass (as [run]'s single pass): longer
     *  ones go today's way, in parts. */
    fun fitsOnePass(system: String, user: String, extra: Int): Boolean {
        val (h, _) = SummaryModel.acquire(context, modelFile)
        handle = h
        try {
            return tokens(user) <= SINGLE_PASS_TOKENS + 800 &&
                tokens(system) + tokens(user) + TEMPLATE_TOKENS + extra + MAX_OUTPUT_TOKENS <= CONTEXT_TOKENS
        } finally {
            handle = 0L
            SummaryModel.release(context)
        }
    }

    /** How sure the model is that its answer to a yes/no question starts with
     *  `word` ("כן"): 0..1, from the prompt alone (Misheard). */
    fun yes(system: String, user: String, word: String = "כן", contextTokens: Int = ASK_CONTEXT_TOKENS): Float {
        val (h, _) = SummaryModel.acquire(context, modelFile)
        handle = h
        try {
            val p = step { m ->
                LlamaLib.nativeFirstTokenProbability(m, system.toByteArray(), user.toByteArray(), word.toByteArray(), contextTokens, Device.limit(threads, SummaryModel.allOnNpu))
            }
            if (p < 0) throw CancellationException("cancelled")
            return p
        } finally {
            handle = 0L
            SummaryModel.release(context)
        }
    }

    private fun run(
        style: Style,
        header: String,
        lines: List<String>,
        progress: (stage: String, fraction: Float) -> Unit,
    ): Result {
        val t0 = SystemClock.elapsedRealtime()
        if (!SummaryModel.loaded) progress("מתכוננים לסכם…", 0f)
        val (h, loadMs) = SummaryModel.acquire(context, modelFile)
        handle = h
        // Hebrew summaries: no Arabic words slipped in (llama_jni).
        LlamaLib.nativeSetHebrewOnly(h, true)
        try {
            val p = Prompts(style, header)
            var passes = 0
            val text = write(p, lines, ::tokens, atBreaks = true) { user, base, span ->
                if (cancelled) throw CancellationException("cancelled")
                passes++
                val out = step { m ->
                    LlamaLib.nativeChat(
                        m, p.system.toByteArray(), user.toByteArray(), MAX_OUTPUT_TOKENS, CONTEXT_TOKENS, Device.limit(threads, SummaryModel.allOnNpu), TEMPERATURE,
                    ) { phase, done, total ->
                        // Reading the prompt is most of the time on a phone; writing the rest.
                        val f = if (phase == 0) 0.7f * done / total.coerceAtLeast(1) else 0.7f + 0.3f * done / total.coerceAtLeast(1)
                        progress("מסכמים…", base + span * f)
                    }
                } ?: throw CancellationException("cancelled")
                String(out, Charsets.UTF_8).trim()
            }
            val ms = SystemClock.elapsedRealtime() - t0
            Log.i("Summarizer", "${lines.size} lines, $passes passes: ${ms}ms (loading ${loadMs}ms), ${Device.limit(threads, SummaryModel.allOnNpu)} threads" + if (Device.powerSaving()) " (power saving)" else "")
            return Result(text, modelFile.name.removeSuffix(".gguf"), ms, passes, loadMs)
        } finally {
            handle = 0L
            SummaryModel.release(context)
        }
    }

    private fun tokens(text: String) = LlamaLib.nativeCountTokens(handle, text.toByteArray())

    /**
     * `run` on the model (acquired: [handle]), a computation on the NPU where
     * it's there (Npu.computing). Where the NPU can't take it (EngineFailure:
     * "ggml-hex: fastrpc_mmap failed", an S25 Ultra, 7.11.2026 — uncaught,
     * it had stopped the app), the model is loaded afresh and `run` tried
     * again: on the NPU up to Npu.RETRIES times, then on the CPU, and the
     * model is freed after the job, so the next goes back to the NPU.
     */
    private fun <T> step(run: (Long) -> T): T {
        var tries = 0
        while (true) {
            val npu = SummaryModel.onNpu
            try {
                val r = Npu.computing(context, Npu.Engine.GEMMA, npu) { run(handle) }
                if (tries > 0) {
                    Npu.recovered(context, Npu.Engine.GEMMA, tries, if (npu) "on the NPU" else "on the CPU")
                    if (!npu) SummaryModel.freeWhenIdle()
                }
                return r
            } catch (e: EngineFailure) {
                if (!npu || cancelled) throw e
                tries++
                Npu.stepFailed(context, Npu.Engine.GEMMA, e.message, tries)
                handle = SummaryModel.reload(context, modelFile) ?: throw e
                LlamaLib.nativeSetHebrewOnly(handle, true)
            }
        }
    }

    /** The wording that differs between summarizing a call and messages. */
    internal data class Style(
        val system: String,
        val format: String,
        val partFormat: String,
        /** Heading of the input in a single pass. */
        val input: String,
        val part: (i: Int, n: Int) -> String,
        val partHeading: (i: Int) -> String,
        val merge: String,
        val combine: String,
    )

    internal class Prompts(private val s: Style, val header: String) {
        val system = s.system

        fun single(text: String) = "$header\n\n${s.input}\n$text\n\n${s.format}"

        fun part(i: Int, n: Int, text: String) = "$header\n\n" + s.part(i, n) + "\n$text\n\n${s.partFormat}"

        fun labelPart(i: Int, notes: String) = s.partHeading(i) + "\n$notes"

        fun merge(notes: String) = "$header\n\n" + s.merge + "\n$notes\n\n${s.partFormat}"

        fun combine(notes: String) = "$header\n\n" + s.combine + "\n$notes\n\n${s.format}"
    }
}
