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
/** The three tabs (the designer's, 17.10.2026): what has a day and a time,
 *  by day; the people followed; what has none, with the fixed lists. All
 *  reminders, and the shopping list, open from them. */
/** "בקרוב" is called "אירועים" (UX review, 21.10.2026). */
enum class Tab(val label: String) { SOON("אירועים"), PEOPLE("אנשי קשר"), TASKS("משימות") }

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
    /** A task to ask when to remind of, as RemindersScreen shows it (from
     *  "להזכיר לי" on the notification that told of it). */
    val ask: MutableState<Long?> = androidx.compose.runtime.mutableStateOf(null)
    /** A sign-up sheet's message (its time) whose sheet the person's page opens on arrival (a notification's "להירשם"). */
    val signUp: MutableState<Long?> = androidx.compose.runtime.mutableStateOf(null)

    /** The short tour, at its step (Tour); null when it's not on. */
    val tour: MutableState<Int?> = androidx.compose.runtime.mutableStateOf(null)

    /** Starts the short tour, from בקרוב. */
    fun startTour() {
        home(Tab.SOON)
        tour.value = 0
    }

    /** A guide over the screens, under way (Guide.kt): "קח אותי לשם", a tour. */
    val guide: MutableState<Guide?> = androidx.compose.runtime.mutableStateOf(null)

    private fun push(kind: String, vararg args: String) {
        stack += (listOf(kind) + args).joinToString(SEP)
    }

    /** That screen, unless it's the one shown already (a guide's steps go
     *  where they light, and most are on the same screen). */
    fun show(kind: String, vararg args: String) {
        val key = (listOf(kind) + args).joinToString(SEP)
        if (stack.lastOrNull() != key) stack += key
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
    /** A sharing group (SharingGroupScreen). */
    fun sharingGroup(id: String) = push("sharingGroup", id)
    /** The help: questions, answers, tours (HelpScreen). */
    fun help() = push("help")
    /** A person's settings as a screen of their own (the sheet's, for the guides). */
    fun personSettings(name: String) = push("personSettings", name)
    fun fix(step: SetupStep) = push("fix", step.name)
    /** "מה קורה עכשיו": the job being done and the queue (WorkScreen). */
    fun work() = push("work")
    /** Every event (RemindersScreen); `all`, tasks too, with others' (to point one out, from its notification). */
    fun reminders(all: Boolean = false) = push("reminders", if (all) "all" else "events")
    /** Finding a task or an event, by words or a question (SearchScreen). */
    fun search() = push("search")
    /** The shopping list (ShoppingScreen). */
    fun shopping() = push("shopping")
    /** A fixed list of the user's own (Lists). */
    fun list(id: Long) = push("list", id.toString())
    /** Tasks ticked off. */
    fun doneTasks() = push("done")
    /** Choosing the people to follow (from first start's "להגדיר עכשיו"). */
    fun choosePeople() = push("choose")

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
