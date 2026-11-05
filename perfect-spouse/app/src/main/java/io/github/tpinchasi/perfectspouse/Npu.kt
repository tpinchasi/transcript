package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.os.Build

/**
 * The Snapdragon NPU (Hexagon): Gemma (SummaryModel, ImageReader),
 * Whisper's encoder (Models.openWhisper) and the speakers' voiceprints
 * (Diarization) run on it where they can. On the S25
 * Ultra (4.11.2026, ARCHITECTURE.md §2): Gemma reads a prompt 13–20x faster
 * (a yes/no check 0.3s instead of 2.2s, a picture 24s instead of 101s),
 * writes as fast, with the same answers; a call is transcribed 3x faster
 * with the same words; a screen-off run used 2.6–5x less battery, and the
 * chip stayed under 48°C where the CPU reached 61°C.
 *
 * Used when the setting is on (Settings.npu, under "מתקדם"), the chip is
 * one it's built and allowed for ([CHIPS]), the phone lets the app reach it
 * (the engine finds the device), and it hasn't failed in this version of the
 * app. Failing: loading on it gave nothing (then the CPU, at once), or the
 * app died during a step on it ([guarded]) twice in a row — a native abort
 * can't be caught, so a mark is left before each step and looked for at the
 * next. Once is forgiven: Android may have stopped the app for memory.
 * Turning the setting off and on clears it; so does a new version.
 */
object Npu {
    enum class Engine(val key: String) { GEMMA("gemma"), WHISPER("whisper"), SPEAKERS("speakers") }

    enum class State {
        /** It's used. */
        ON,
        /** The setting is off. */
        OFF,
        /** Not a chip it's built for. */
        UNSUPPORTED,
        /** The phone didn't let the app reach it. */
        REFUSED,
        /** It failed in this version of the app (see [why]). */
        FAILED,
    }

    /**
     * Snapdragon chips (Build.SOC_MODEL) → their NPU's generation, as the
     * NPU-side libraries are built (android/npu/build-kit.sh): 8 Gen 3 (S24
     * Ultra), 8 Elite (S25), 8 Elite Gen 5 (S26 with Snapdragon). Tried on
     * the 8 Elite. 8 Gen 2 (v73) waits for an open llama.cpp issue with it
     * (garbage output, 4.11.2026); 8 Gen 1 isn't supported by its backend.
     */
    val CHIPS = mapOf("SM8650" to "v75", "SM8750" to "v79", "SM8850" to "v81")

    /** This phone's chip, if it's a Snapdragon (Android 12+ says which). */
    fun chip(): String? =
        if (Build.VERSION.SDK_INT >= 31 && Build.SOC_MANUFACTURER == "QTI") Build.SOC_MODEL else null

    /** Times in a row the app may die during a step on it before it's given up. */
    private const val CRASHES = 2

    private fun prefs(context: Context) = context.getSharedPreferences("npu", Context.MODE_PRIVATE)

    private val version: Int get() = BuildConfig.VERSION_CODE

    /** Where `engine` stands; finds a step that never finished (the app died during it). */
    @Synchronized
    fun state(context: Context, engine: Engine): State {
        val p = prefs(context)
        val k = engine.key
        if (p.getInt("$k.trying", 0) == version) {
            val crashes = p.getInt("$k.crashes", 0) + 1
            // Died computing: the job it was doing is done again, on the CPU (forLoad).
            val computing = p.getBoolean("$k.computing", false)
            p.edit().remove("$k.trying").remove("$k.computing").putInt("$k.crashes", crashes).putBoolean("$k.cpuOnce", computing).commit()
            Trail.note(context, "NPU (${engine.key}): the app stopped during a step on it" + if (computing) "; the next one on the CPU" else "")
            if (crashes >= CRASHES) failed(context, engine, "the app stopped during a step on the NPU, $crashes times in a row")
        }
        return decide(Settings.load(context).npu, chip(), p.getInt("$k.refused", 0) == version, p.getInt("$k.failed", 0) == version)
    }

    internal fun decide(setting: Boolean, chip: String?, refused: Boolean, failed: Boolean): State = when {
        !setting -> State.OFF
        chip !in CHIPS -> State.UNSUPPORTED
        refused -> State.REFUSED
        failed -> State.FAILED
        else -> State.ON
    }

    /** Why it failed, for the trail and "מתקדם"; null if it hasn't. */
    fun why(context: Context, engine: Engine): String? =
        prefs(context).takeIf { it.getInt("${engine.key}.failed", 0) == version }?.getString("${engine.key}.why", null)

    /** As [state] is ON, without looking for a step that never finished:
     *  safe while a step on the NPU goes on elsewhere (the voice button). */
    fun usable(context: Context, engine: Engine): Boolean {
        val p = prefs(context)
        val k = engine.key
        return decide(Settings.load(context).npu, chip(), p.getInt("$k.refused", 0) == version, p.getInt("$k.failed", 0) == version) == State.ON
    }

    /** Whether `engine` goes on the NPU now. */
    fun wanted(context: Context, engine: Engine): Boolean = state(context, engine) == State.ON

    /** Whether `engine`, loading now, goes on the NPU: as [wanted], but not once after the app died
     *  computing on it — the job it was doing is done again on the CPU, not crashed on twice. */
    @Synchronized
    fun forLoad(context: Context, engine: Engine): Boolean {
        if (!wanted(context, engine)) return false
        val p = prefs(context)
        if (!p.getBoolean("${engine.key}.cpuOnce", false)) return true
        p.edit().remove("${engine.key}.cpuOnce").commit()
        Trail.note(context, "NPU (${engine.key}): this time on the CPU")
        return false
    }

    /** Whether the engine found the NPU; if not, the phone didn't let the app reach it. */
    fun found(context: Context, engine: Engine, there: Boolean) {
        if (!there) {
            prefs(context).edit().putInt("${engine.key}.refused", version).commit()
            Trail.note(context, "NPU (${engine.key}): the phone didn't let the app reach it — on the CPU")
        }
    }

    /** A step on the NPU, marked meanwhile ([state] finds it if the app dies during it). */
    fun <T> guarded(context: Context, engine: Engine, step: () -> T): T = marked(context, engine, false, step)

    /**
     * A computation (`onNpu`: its model is there), marked as [guarded]. The
     * NPU fails now and then: an S25 Ultra's summary of a call, right after
     * the call was transcribed (5.11.2026), "dspqueue_read failed", and
     * llama.cpp's NPU backend aborts the app; the same summary, done again
     * a minute later, went through, and so did the same steps on the phone
     * since (a whole call, then the summary, twice). So a crash there counts
     * as a load's does (two in a row: on the CPU from then on), and the job
     * that was going on is done again on the CPU ([forLoad]).
     */
    fun <T> computing(context: Context, engine: Engine, onNpu: Boolean, step: () -> T): T =
        if (onNpu) marked(context, engine, true, step) else step()

    private fun <T> marked(context: Context, engine: Engine, compute: Boolean, step: () -> T): T {
        val k = engine.key
        prefs(context).edit().putInt("$k.trying", version).putBoolean("$k.computing", compute).commit()
        val r = step()
        prefs(context).edit().remove("$k.trying").remove("$k.computing").putInt("$k.crashes", 0).commit()
        return r
    }

    fun failed(context: Context, engine: Engine, why: String) {
        prefs(context).edit().putInt("${engine.key}.failed", version).putString("${engine.key}.why", why).commit()
        Trail.note(context, "NPU (${engine.key}): $why — on the CPU from now on, in this version")
    }

    /** The setting turned on again: tried afresh. */
    fun reset(context: Context) {
        prefs(context).edit().clear().commit()
    }
}
