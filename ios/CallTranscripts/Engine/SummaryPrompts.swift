import Foundation

// The summary prompts — the same text as the Android app's Summarizer.kt
// (copied, so the two apps summarize the same way). See the comments there
// for how the prompt and the model were chosen.
enum SummaryPrompts {
    static let systemHe = """
אתה כותב סיכומים קצרים של שיחות טלפון, בעברית.
- סיכום הוא לא שחזור של השיחה: אל תעבור על השיחה משפט אחרי משפט, ואל תכתוב "דובר א אמר" או "דובר ב ציין". אל תצטט.
- כתוב במילים שלך מה קרה ומה הוחלט, כמו שהיית מספר לחבר על השיחה.
- קבץ לפי נושאים, לא לפי הסדר שבו דיברו. דלג על שיחת חולין ועל דברים לא מובנים.
- כתוב רק דברים שעולים מהשיחה. אם משהו לא ברור, השמט אותו.
- התמלול נוצר אוטומטית ויש בו מילים שגויות; סימון הדוברים עלול להיות שגוי.
"""
    static let formatHe = """
כתוב סיכום במבנה הזה, וקצר ככל האפשר:
**בקצרה:** 2 עד 4 משפטים — על מה השיחה ומה המצב.
**עיקרי הדברים:** עד 5 נקודות, אחת לכל נושא, כל אחת עד 15 מילים. כלול שמות, תאריכים ומספרים חשובים.
**להמשך:** מה צריך לעשות או מה תוכנן, ומתי. אם אין — "אין".
"""
    static let partFormatHe = """
כתוב רשימה של הפרטים החשובים שעלו בחלק הזה של השיחה: 4 עד 10 נקודות קצרות, כל אחת עם פרט קונקרטי (שם, תאריך, חודש, מספר או חברה), וכן מה מישהו אמר שיעשה. כתוב רק מה שנאמר.
"""
    static let systemEn = """
You write short summaries of phone calls.
- A summary is not a retelling: don't walk through the call line by line, and don't write "Speaker A said" or "Speaker B mentioned". Don't quote.
- Say in your own words what happened and what was decided, as if telling a friend about the call.
- Group by topic, not by the order things were said. Skip small talk and anything unclear.
- Only write what comes from the call. If something is unclear, leave it out.
- The transcript is automatic and has wrong words; speaker labels may be wrong.
"""
    static let formatEn = """
Write a summary in this structure, as short as possible:
**In short:** 2 to 4 sentences — what the call was about and where things stand.
**Main points:** up to 5 points, one per topic, each at most 15 words. Include important names, dates and numbers.
**Next steps:** what needs doing or was planned, and when. If none, "None".
"""
    static let partFormatEn = """
List the important details from this part of the call: 4 to 10 short points, each with a concrete detail (name, date, month, number or company), and what anyone said they'd do. Only what was said.
"""
}
