@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package io.github.tpinchasi.perfectspouse.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.Help
import io.github.tpinchasi.perfectspouse.People
import io.github.tpinchasi.perfectspouse.Settings
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Guides over the real screens, for the help (asked for, 19.10.2026):
 * "קח אותי לשם" (one step: the screen, the place in it lit) and the tours of
 * Settings and of a person's settings (a step each). Unlike the first tour
 * (Tour.kt), they go to any screen, pushed ones too, and bring what they
 * light into view first: Settings is longer than the screen.
 */

/** Where each spot is on screen, and how to bring it into view ([spot]). */
private val bounds = mutableStateMapOf<String, Rect>()
private val bringers = mutableMapOf<String, BringIntoViewRequester>()

/** Marks this as `key`, for a guide to light up (Help.Go.spot). */
fun Modifier.spot(key: String): Modifier = composed {
    val bring = remember { BringIntoViewRequester() }
    DisposableEffect(key) {
        bringers[key] = bring
        onDispose {
            if (bringers[key] === bring) {
                bringers.remove(key)
                bounds.remove(key)
            }
        }
    }
    bringIntoViewRequester(bring).onGloballyPositioned { bounds[key] = it.boundsInRoot() }
}

/** One step: where to go first (null: stay), what to light (null: nothing), what to say. */
class GuideStep(val title: String, val body: String, val spot: String? = null, val go: ((Nav) -> Unit)? = null)

/** A guide under way: its steps, and the one shown. */
data class Guide(val steps: List<GuideStep>, val at: Int = 0)

/** Goes to `place` (Help.Place): a tab, a screen, or an example person's settings. */
fun Nav.goTo(context: android.content.Context, place: Help.Place) {
    when (place) {
        Help.Place.SOON -> home(Tab.SOON)
        Help.Place.EVENTS -> home(Tab.EVENTS)
        Help.Place.PEOPLE -> home(Tab.PEOPLE)
        Help.Place.TASKS -> home(Tab.TASKS)
        Help.Place.SETTINGS -> show("settings")
        // No screen of tasks and events together any more (round 3, I3): a task's tab.
        Help.Place.REMINDERS -> home(Tab.TASKS)
        Help.Place.SHOPPING -> show("shopping")
        Help.Place.WORK -> show("work")
        Help.Place.PERSON -> examplePerson(context)?.let { show("personSettings", it) } ?: home(Tab.PEOPLE)
    }
}

/** Whose settings to show as an example: the first person followed (a
 *  group, if `group`), not a service. */
fun examplePerson(context: android.content.Context, group: Boolean = false): String? {
    val services = People.services(context).map { it.name }.toSet()
    val all = Settings.load(context).autoContacts.keys.filter { it !in services }.sorted()
    return all.firstOrNull { io.github.tpinchasi.perfectspouse.Chats.isGroup(context, it) == group } ?: all.firstOrNull()
}

/** "קח אותי לשם": the topic's place, and what in it lit. */
fun Nav.take(context: android.content.Context, topic: Help.Topic) {
    val go = topic.go ?: return
    guide.value = Guide(listOf(GuideStep(topic.title, topic.body, go.spot) { it.goTo(context, go.place) }))
}

/** The tour of Settings: each section, what it's for. */
val SETTINGS_TOUR = listOf(
    GuideStep("הרשאות", "מה האפליקציה צריכה כדי לעבוד: התראות, הקלטות שיחות, עבודה ברקע ועוד. מה שחסר — ״לאפשר״.", "settings:permissions") { it.show("settings") },
    GuideStep("עליי", "השם שלך והקול שלך: כך בשיחות יופיע השם שלך במקום ״דובר 1״, ונדע אילו תזכורות שלך.", "settings:me"),
    GuideStep("שיחות", "כמה מכל שיחה לתמלל: 5 הדקות הראשונות כברירת מחדל. את השאר אפשר לבקש אחר כך.", "settings:calls"),
    GuideStep("וואטסאפ", "גישה להודעות וואטסאפ: התראות בלבד, או חיבור לוואטסאפ, כמכשיר מקושר.", "settings:whatsapp"),
    GuideStep("SMS ומיילים", "משירותים שלא בחרת נקראים רק תורים, תשלומים ומועדים, עד שחוסמים. כאן גם רשימת השולחים החסומים.", "settings:sms"),
    GuideStep("שיתוף משימות ואירועים", "קבוצות שיתוף, עד ארבע: משימות, אירועים ורשימות משותפים עם בן הזוג או המשפחה, ומתעדכנים אצל כולם.", "settings:sharing"),
    GuideStep("יומן", "חיבור ל-Google Calendar: לאיזה יומן נכנסים אירועים. לכל אדם אפשר יומן אחר, בהגדרות שלו.", "settings:calendar"),
    GuideStep("תזכורות והתראות", "מתי להזכיר לך לפני אירוע ולפני משימה עם שעה, והאם לקבל התראות על משימות ואירועים חדשים.", "settings:notifications"),
    GuideStep("פרטיות", "קישורים למסמכים, חשבון Google, ומחיקת היסטוריית המידע.", "settings:privacy"),
)

/** The tour of a person's settings, on `name`'s. */
fun personTour(name: String, group: Boolean): List<GuideStep> = listOfNotNull(
    GuideStep(
        "ההגדרות של איש קשר", "לכל אדם וקבוצה יש הגדרות משלהם. כך הן נראות, למשל אצל ״$name״. מגיעים אליהן מכפתור ההגדרות בדף שלהם.",
        "person:kind",
    ) { it.show("personSettings", name) },
    GuideStep(if (group) "איזו קבוצה זו?" else "איך נגדיר אותם?", "כך נבין מי אומר מה ולמי כל בקשה, ונציע את ההגדרות שמתאימות.", "person:kind"),
    GuideStep(if (group) "על מה הקבוצה" else "מי איש הקשר עבורך", "כמה מילים, למשל ״הבת שלי, בכיתה ג׳״. עוזר להבין שמות ובקשות.", "person:about"),
    // A group's choice of what to show went too (UX review round 3, 27.10.2026: E9b).
    GuideStep("אילו אירועים לשמור?", "במילים שלך, לפי מי הם עבורך; אפשר גם לכבות. הסיכום ישים את מה שכתבת בראש.", "person:events"),
    GuideStep("אילו משימות לשמור?", "כך גם המשימות: במילים שלך, או לכבות.", "person:tasks"),
    GuideStep("על מה להתריע לך?", "כבוי בהתחלה. מדליקים וכותבים על מה, ותקפוץ התראה כשמדברים על זה.", "person:alerts"),
    if (!group) GuideStep("איש קשר רלוונטי לרשימת קניות", "מה שאיש הקשר הזה יבקש ממך לקנות ייכנס לרשימת הקניות", "person:shopping") else null,
    GuideStep("לסנכרן עם יומן Google", "האירועים שלהם ייכנסו ליומן שתבחר, ויתעדכנו איתנו.", "person:calendar"),
    if (!group) GuideStep("כתובת Gmail של איש הקשר", "כדי להזמין אותם לקבוצת שיתוף.", "person:email") else null,
    if (group) GuideStep("אנשי קשר רלוונטיים לקבוצה", "לקשר לילד או לבן משפחה: כך נדע שמה שנאמר שם נוגע אליו.", "person:family") else null,
    GuideStep("לסכם שיחות והודעות קודמות", "שיחות והודעות מלפני שהוספת אותם, כדי לסכם גם אותן.", "person:catchup"),
    GuideStep("לסכם מחדש הודעות", "את היום או את השבוע, אם משהו השתנה או לא סוכם טוב.", "person:redo"),
    GuideStep("להפסיק את ניטור התקשורת", "מכאן מפסיקים, או מוחקים את היסטוריית השיחות וההתכתבויות.", "person:stop"),
)

/** The guide under way (Nav.guide), over whatever screen is shown. */
@Composable
fun GuideOverlay() {
    val nav = LocalNav.current
    val g = nav.guide.value ?: return
    val step = g.steps[g.at]
    var ready by remember(g) { mutableStateOf(false) }
    val screenPx = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    LaunchedEffect(g) {
        step.go?.invoke(nav)
        // The screen comes up, then what to light is brought into view —
        // with half a screen under it, so it ends up high, the card below.
        step.spot?.let { key ->
            for (i in 0 until 30) {
                if (bringers[key] != null && bounds[key] != null) break
                delay(100)
            }
            val r = bounds[key]
            runCatching { bringers[key]?.bringIntoView(r?.let { Rect(0f, 0f, it.width, it.height + screenPx * 0.5f) }) }
            delay(350)
        }
        ready = true
    }
    BackHandler { nav.guide.value = null }
    val rect = if (ready) step.spot?.let { bounds[it] } else null
    val last = g.at == g.steps.size - 1
    val dim = Color(0x991E1C1A)
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }) {
        Canvas(Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) {
            drawRect(dim)
            rect?.let { r ->
                val pad = 6.dp.toPx()
                val radius = CornerRadius(14.dp.toPx())
                val tl = Offset(r.left - pad, r.top - pad)
                val sz = Size(r.width + 2 * pad, r.height + 2 * pad)
                drawRoundRect(Color.Transparent, tl, sz, radius, blendMode = BlendMode.Clear)
                drawRoundRect(Color.White, tl, sz, radius, style = Stroke(2.dp.toPx()))
            }
        }
        if (!ready) return@BoxWithConstraints
        val heightPx = with(density) { maxHeight.toPx() }
        val below = rect == null || rect.bottom < heightPx * 0.55f
        val y = when {
            rect == null -> heightPx * 0.3f
            below -> rect.bottom + with(density) { 18.dp.toPx() }
            else -> rect.top - with(density) { 240.dp.toPx() }
        }
        Surface(
            shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest, shadowElevation = 8.dp,
            modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth()
                .offset { IntOffset(0, y.roundToInt().coerceIn(0, (heightPx * 0.75f).roundToInt())) }
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Column(Modifier.padding(18.dp)) {
                if (g.steps.size > 1) Text("${g.at + 1} מתוך ${g.steps.size}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(step.title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), modifier = Modifier.padding(top = 4.dp))
                Text(step.body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (g.steps.size > 1) g.steps.indices.forEach { i ->
                            Box(
                                Modifier.height(6.dp).width(if (i == g.at) 16.dp else 6.dp)
                                    .background(if (i == g.at) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(3.dp)),
                            )
                        }
                    }
                    if (!last) TextButton(onClick = { nav.guide.value = null }) { Text("לדלג", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Spacer(Modifier.size(4.dp))
                    Button(onClick = { nav.guide.value = if (last) null else g.copy(at = g.at + 1) }, shape = RoundedCornerShape(12.dp)) {
                        Text(if (last) (if (g.steps.size == 1) "הבנתי" else "סיימתי") else "הבא")
                    }
                }
            }
        }
    }
}

/** The help's tours: the first one (Tour.kt), Settings, a person's settings. */
@Composable
fun rememberTours(): Triple<() -> Unit, () -> Unit, (() -> Unit)?> {
    val nav = LocalNav.current
    val context = LocalContext.current
    val person = remember { examplePerson(context) }
    val group = remember(person) { person?.let { io.github.tpinchasi.perfectspouse.Chats.isGroup(context, it) } == true }
    return Triple(
        { nav.startTour() },
        { nav.guide.value = Guide(SETTINGS_TOUR) },
        person?.let { p -> { nav.guide.value = Guide(personTour(p, group)) } },
    )
}
