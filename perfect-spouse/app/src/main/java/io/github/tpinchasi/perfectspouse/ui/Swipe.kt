package io.github.tpinchasi.perfectspouse.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.ChatTask
import io.github.tpinchasi.perfectspouse.Chats
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.People

/**
 * A task's or an event's row, swiped: from the start edge, a task is done;
 * from the end edge, either is deleted — each with "ביטול". Asked for by a
 * beta tester (4.11.2026): deleting took the item's sheet, and they took
 * "done" for the only way to be rid of one. A registration in a sign-up
 * sheet isn't swiped away: deleting it clears its cell too, from its sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeItem(item: People.Item, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val t = item.task
    if (t.signUp != null) {
        content()
        return
    }
    val canDone = !t.event && !t.done
    val state = rememberSwipeToDismissBoxState()
    // Acted on once the swipe has settled (the check while dragging can be
    // called more than once).
    LaunchedEffect(state.currentValue) {
        val swiped = state.currentValue
        if (swiped == SwipeToDismissBoxValue.Settled) return@LaunchedEffect
        // Back in place before acting: a row that leaves the list still
        // swiped away keeps that as its saved state, and "ביטול", bringing it
        // back, would act on it again (the shopping list's, 4.11.2026).
        state.snapTo(SwipeToDismissBoxValue.Settled)
        if (swiped == SwipeToDismissBoxValue.StartToEnd) markDone(context, nav, item.person, t, true)
        else deleteItem(context, nav, item.person, t)
    }
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = canDone,
        backgroundContent = {
            // Only while swiped: at rest the row shows through (it has no
            // background of its own: on a card, or on the page).
            if (state.dismissDirection != SwipeToDismissBoxValue.Settled) {
                // From the start edge (the right, in Hebrew): done.
                val toDone = canDone && moved(state) == (if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1)
                Box(
                    Modifier.fillMaxSize()
                        .background(if (toDone) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.errorContainer)
                        .padding(horizontal = 20.dp),
                    contentAlignment = revealed(state),
                ) {
                    Icon(
                        if (toDone) Icons.Default.Check else Icons.Default.Delete, if (toDone) "בוצע" else "מחיקה",
                        tint = if (toDone) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        },
    ) {
        val moving = state.dismissDirection != SwipeToDismissBoxValue.Settled
        Box(if (moving) Modifier.background(MaterialTheme.colorScheme.background) else Modifier) { content() }
    }
}

/** Which way a row is swiped: 1 to the right, -1 to the left, 0 not. (Material's dismissDirection
 *  is by the screen's left and right, not by the layout's start and end: the other way in Hebrew.) */
@OptIn(ExperimentalMaterial3Api::class)
internal fun moved(state: SwipeToDismissBoxState): Int = runCatching { state.requireOffset() }.getOrDefault(0f).let { if (it > 0f) 1 else if (it < 0f) -1 else 0 }

/** The side a swiped row uncovers, for what's behind it. */
@OptIn(ExperimentalMaterial3Api::class)
internal fun revealed(state: SwipeToDismissBoxState): Alignment =
    if (moved(state) > 0) AbsoluteAlignment.CenterLeft else AbsoluteAlignment.CenterRight

/** Deletes a task or an event (all its times, a repeating one; an event with what's for it), with "ביטול". */
fun deleteItem(context: Context, nav: Nav, person: String, task: ChatTask) {
    val parts = Chats.load(context, person)?.tasks?.let { Chats.parts(task, it) }.orEmpty()
    Chats.setTask(context, person, task, null)
    Jobs.changes.value++
    nav.tell(if (task.event) "האירוע נמחק" else "המשימה נמחקה") {
        (listOf(task) + parts).forEach { Chats.restoreTask(context, person, it) }
        Jobs.changes.value++
    }
}
