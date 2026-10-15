package io.github.tpinchasi.perfectspouse.ui

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The tabs, right to left: היום · תזכורות · קניות · אנשים. */
enum class Tab(val label: String) { TODAY("היום"), REMINDERS("תזכורות"), SHOPPING("קניות"), PEOPLE("אנשים") }

/**
 * Where the user is: a tab, and screens opened on top of it (a person, a
 * call…), as strings so they survive the activity being recreated.
 */
class Nav(
    val stack: SnapshotStateList<String>,
    val tab: MutableState<Tab>,
    /** A reminder to point out (opened from its notification). */
    val highlight: MutableState<Long?>,
    private val snackbar: SnackbarHostState,
    private val scope: CoroutineScope,
) {
    private fun push(kind: String, vararg args: String) {
        stack += (listOf(kind) + args).joinToString(SEP)
    }

    fun person(name: String) = push("person", name)
    /** A call, by its recording's file name (which outlives the recording). */
    fun call(fileName: String) = push("call", fileName)
    /** A WhatsApp summary of `name`'s, by its end time (0: the newest). */
    fun messages(name: String, to: Long) = push("messages", name, to.toString())
    fun about(name: String) = push("about", name)
    /** A family member's page (Family). */
    fun family(name: String) = push("family", name)
    fun settings() = push("settings")
    fun fix(step: SetupStep) = push("fix", step.name)

    fun back(): Boolean {
        if (stack.isEmpty()) return false
        stack.removeAt(stack.size - 1)
        return true
    }

    fun home(tab: Tab) {
        stack.clear()
        this.tab.value = tab
    }

    /** A message at the bottom of the screen, with "לבטל" if `undo` is given. */
    fun tell(message: String, undo: (() -> Unit)? = null) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val r = snackbar.showSnackbar(message, actionLabel = undo?.let { "לבטל" }, duration = SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) undo?.invoke()
        }
    }

    companion object {
        const val SEP = "\u0001"
    }
}

val LocalNav = staticCompositionLocalOf<Nav> { error("no Nav") }
