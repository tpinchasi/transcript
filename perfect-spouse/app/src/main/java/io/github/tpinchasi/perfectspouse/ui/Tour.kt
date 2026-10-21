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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** What the tour points at. */
enum class TourSpot { NONE, SOON_LIST, OPEN_TASKS, VOICE, PEOPLE_LIST, TASKS_LIST }

/** Where each spot is on screen, as last laid out. */
private val spots = mutableStateMapOf<TourSpot, Rect>()

/** Marks this as what the tour lights up at `spot`. */
fun Modifier.tourTarget(spot: TourSpot): Modifier =
    if (spot == TourSpot.NONE) this else onGloballyPositioned { spots[spot] = it.boundsInRoot() }

class TourStep(val spot: TourSpot, val tab: Tab, val title: String, val body: String)

/** The designer's five steps (Tour1–5). */
val TOUR = listOf(
    TourStep(TourSpot.SOON_LIST, Tab.SOON, "אירועים", "אירועים, ומשימות עם תזכורת, יופיעו כאן לפי ימים."),
    TourStep(TourSpot.OPEN_TASKS, Tab.SOON, "משימות פתוחות", "משימות בלי תזכורת מחכות לך בטאב משימות. לוחצים כאן כדי לראות את כולן."),
    TourStep(TourSpot.VOICE, Tab.SOON, "משימה או אירוע בקול", "פשוט מדברים: משימה או אירוע. אם תגידו יום ושעה, נגדיר גם תזכורת."),
    TourStep(TourSpot.PEOPLE_LIST, Tab.PEOPLE, "אנשי קשר", "אנשים, קבוצות וואטסאפ ומיילים שבחרת לעקוב אחריהם יופיעו כאן. להגדרת אנשי קשר נוספים, לוחצים על ׳להוסיף׳ ומגדירים."),
    TourStep(TourSpot.TASKS_LIST, Tab.TASKS, "משימות", "כאן נכנסות המשימות שהגדרת. משימות מועדפות יופיעו בראש המסך, ואפשר גם להגדיר קבוצת משימות לפי נושא (למשל משימות לשיפוץ)"),
)

/**
 * The short tour (the designer's, 17.10.2026): over the real screens, one
 * area lit and one card; 5 steps, "לדלג" at any point. From "מי ומה" on
 * בקרוב, and from Settings, so it can be seen again. `onStep(null)` ends it.
 */
@Composable
fun Tour(step: Int, onStep: (Int?) -> Unit) {
    val s = TOUR[step]
    BackHandler { onStep(null) }
    val rect = spots[s.spot]
    val dim = Color(0x991E1C1A)
    val density = LocalDensity.current
    BoxWithConstraints(
        Modifier.fillMaxSize()
            // Nothing under it can be pressed meanwhile.
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        Canvas(Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) {
            drawRect(dim)
            rect?.let { r ->
                val pad = 6.dp.toPx()
                val radius = CornerRadius(16.dp.toPx())
                val tl = Offset(r.left - pad, r.top - pad)
                val sz = Size(r.width + 2 * pad, r.height + 2 * pad)
                drawRoundRect(Color.Transparent, tl, sz, radius, blendMode = BlendMode.Clear)
                drawRoundRect(Color.White, tl, sz, radius, style = Stroke(2.dp.toPx()))
            }
        }
        // The card below what's lit, or above it if that's low on the screen.
        val heightPx = with(density) { maxHeight.toPx() }
        val below = rect == null || rect.bottom < heightPx * 0.55f
        val y = when {
            rect == null -> heightPx * 0.3f
            below -> rect.bottom + with(density) { 18.dp.toPx() }
            else -> rect.top - with(density) { 230.dp.toPx() }
        }
        Surface(
            shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest, shadowElevation = 8.dp,
            modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth()
                .offset { IntOffset(0, y.roundToInt().coerceAtLeast(0)) }
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Column(Modifier.padding(18.dp)) {
                Text("${step + 1} מתוך ${TOUR.size}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(s.title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), modifier = Modifier.padding(top = 4.dp))
                Text(s.body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TOUR.indices.forEach { i ->
                            Box(
                                Modifier.height(6.dp).width(if (i == step) 16.dp else 6.dp)
                                    .background(if (i == step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(3.dp)),
                            )
                        }
                    }
                    if (step < TOUR.size - 1) TextButton(onClick = { onStep(null) }) {
                        Text("לדלג", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.size(4.dp))
                    Button(onClick = { onStep(if (step < TOUR.size - 1) step + 1 else null) }, shape = RoundedCornerShape(12.dp)) {
                        Text(if (step < TOUR.size - 1) "הבא" else "סיום")
                    }
                }
            }
        }
    }
}
