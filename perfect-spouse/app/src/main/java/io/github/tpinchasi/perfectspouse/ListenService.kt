package io.github.tpinchasi.perfectspouse

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalTime
import java.util.concurrent.Executors
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.sqrt

/**
 * Listens, while the user has it on (Settings.listen), for a sentence that
 * opens with their name (Listen), and hands it to VoiceRequests if it's in
 * one of the voices they chose (Voices).
 *
 * The microphone is open all the time (Android's notice and its green dot
 * show it); the model runs only on sound: a sound gate (RMS 300) opens for
 * it, with the 2.5 s before replayed so a sentence's start isn't lost, and
 * shuts 2 s after the sound. Nothing heard is kept: the last 25 s are held
 * in memory, for a sentence's voice to be checked, and dropped.
 *
 * It pauses — the microphone closed — outside the hours chosen, during a
 * call, while the app records the user itself (Mic), and with no one's voice
 * chosen yet. Android lets the microphone be opened in the background only
 * by a service started from the app on screen: after a restart, or if Android
 * stopped it, the user is asked to open the app (notifyStopped), which starts
 * it again (MainActivity).
 */
class ListenService : Service() {
    companion object {
        private const val TAG = "ListenService"
        const val CHANNEL = "listen"
        private const val NOTIF = 4_100
        private const val NOTIF_STOPPED = 4_101
        private const val ACTION_OFF = "io.github.tpinchasi.perfectspouse.LISTEN_OFF"
        /** RMS (16-bit) that opens the gate. */
        private const val GATE = 300
        /** Frames replayed when it opens (2.56 s), and kept open after the sound (2 s). */
        private const val PRE = 32
        private const val HANG = 25
        /** Frames of sound held (25 s); a sentence longer than 20 s is cut to its last 20. */
        private const val RING = 312
        private const val MAX_FRAMES = 250

        /** Where it stands, for Settings: "" off. */
        val state = MutableStateFlow("")

        /** Starts it if it's on (from the app on screen: Android allows no other). */
        fun start(context: Context) {
            if (!Settings.load(context).listen) return
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            context.getSystemService(NotificationManager::class.java).cancel(NOTIF_STOPPED)
            runCatching { context.startForegroundService(Intent(context, ListenService::class.java)) }
                .onFailure { Log.w(TAG, "couldn't start", it) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ListenService::class.java))
        }

        private fun createChannel(context: Context) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "האזנה לבקשות בקול", NotificationManager.IMPORTANCE_LOW),
            )
        }

        /** It's on, but stopped (a restart, an update, or Android): open the app to listen again. */
        fun notifyStopped(context: Context) {
            if (!Settings.load(context).listen) return
            TranscribeService.createChannels(context)
            val open = PendingIntent.getActivity(
                context, NOTIF_STOPPED, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = Notification.Builder(context, TranscribeService.CHANNEL_HEALTH)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(context.getColor(R.color.launcher_bg))
                .setContentTitle("ההאזנה לבקשות בקול נעצרה")
                .setContentText("כדי להמשיך להקשיב, פותחים את האפליקציה")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            context.getSystemService(NotificationManager::class.java).notify(NOTIF_STOPPED, n)
        }

        /** A task asked for out loud: "משימה חדשה: להוריד את הזבל", from whom; opens it. */
        fun notifyTask(context: Context, person: String, t: ChatTask) {
            if (!Settings.notifies(context)) return
            TranscribeService.createChannels(context)
            val open = PendingIntent.getActivity(
                context, 4_200 + (t.id.hashCode() and 0xFFF),
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra(MainActivity.EXTRA_REMINDER, t.id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val due = t.due?.let { " · עד " + if (t.timed) Dates.dayAndTime(it) else Dates.day(it) }.orEmpty()
            val n = Notification.Builder(context, TranscribeService.CHANNEL_DONE)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(context.getColor(R.color.launcher_bg))
                .setContentTitle("משימה חדשה: " + t.what + due)
                .setContentText(Dates.bidi(person) + " · בקשה בקול")
                .setStyle(Notification.BigTextStyle().bigText(t.sources.firstOrNull()?.substringAfter(": ")?.let { "״$it״\n" }.orEmpty() + Dates.bidi(person) + " · בקשה בקול"))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            context.getSystemService(NotificationManager::class.java).notify(4_200 + (t.id.hashCode() and 0xFFF), n)
        }

        /** Within the hours chosen (none chosen: always). */
        fun withinHours(s: Settings, now: LocalTime = LocalTime.now()): Boolean {
            val from = s.listenFrom
            val to = s.listenTo
            if (from < 0 || to < 0 || from == to) return true
            val m = now.hour * 60 + now.minute
            return if (from < to) m in from until to else m >= from || m < to
        }

        /** "18:00". */
        fun hhmm(minutes: Int): String = "%02d:%02d".format(minutes / 60, minutes % 60)
    }

    @Volatile private var running = false
    private var thread: Thread? = null
    /** One sentence at a time, two waiting at most: the rest dropped. */
    private val requests = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, LinkedBlockingQueue(2), ThreadPoolExecutor.DiscardPolicy())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_OFF) {
            Settings.update(this) { it.copy(listen = false) }
            Jobs.changes.value++
            stopSelf()
            return START_NOT_STICKY
        }
        createChannel(this)
        try {
            startForeground(NOTIF, notification("מקשיב"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            // Started from the background (Android restarting it): the microphone isn't allowed.
            Log.w(TAG, "can't listen in the foreground", e)
            notifyStopped(this)
            stopSelf()
            return START_NOT_STICKY
        }
        if (thread == null) {
            running = true
            thread = Thread(::listen, "listen").apply { priority = Thread.MAX_PRIORITY; start() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        thread?.join(3000)
        thread = null
        requests.shutdownNow()
        state.value = ""
        super.onDestroy()
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, NOTIF, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(MainActivity.EXTRA_SETTINGS, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val off = PendingIntent.getService(this, NOTIF, Intent(this, ListenService::class.java).setAction(ACTION_OFF), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(getColor(R.color.launcher_bg))
            .setContentTitle("בקשות בקול")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "להפסיק להקשיב", off).build())
            .build()
    }

    private fun show(text: String) {
        if (state.value == text) return
        state.value = text
        getSystemService(NotificationManager::class.java).notify(NOTIF, notification(text))
    }

    /** Why not to listen now, in words; null: listen. */
    private fun pause(s: Settings, name: String, voices: Boolean): String? {
        val audio = getSystemService(AudioManager::class.java)
        return when {
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> "אין גישה למיקרופון"
            name.isEmpty() -> "כדי להקשיב צריך את השם שלך בהגדרות"
            !Listen.ready(this) -> "מוריד את מודל ההאזנה…"
            !voices -> "עוד לא נבחר מי יכול לבקש"
            !withinHours(s) -> "מושהה עד ${hhmm(s.listenFrom)}"
            audio.mode != AudioManager.MODE_NORMAL -> "מושהה בזמן שיחה"
            Mic.busy -> "מושהה בזמן הקלטה"
            else -> null
        }
    }

    /** Where the sound comes from: the microphone. */
    private interface Sound {
        /** Up to `n` samples into `into` at `at`; how many, or < 0 on an error. */
        fun read(into: ShortArray, at: Int, n: Int): Int
        fun release()
    }

    @SuppressLint("MissingPermission")  // checked in pause()
    private fun openMic(): Sound? {
        val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, Listen.FRAME * 2 * 8))
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return null }
        r.startRecording()
        return object : Sound {
            override fun read(into: ShortArray, at: Int, n: Int) = r.read(into, at, n)
            override fun release() = r.release()
        }
    }

    private fun listen() {
        val ring = ShortArray(RING * Listen.FRAME)
        var mic: Sound? = null
        var hearing: Listen.Hearing? = null
        var heardFor = ""
        var index = -1L
        var lastFed = -1L
        var hang = 0
        var checked = 0L
        var voicesChecked = 0L
        var voices = false
        var sent = -1L
        try {
            while (running) {
                val now = System.currentTimeMillis()
                if (now - checked >= 1000 || mic == null) {
                    checked = now
                    val s = Settings.load(this)
                    if (!s.listen) { stopSelf(); break }
                    if (now - voicesChecked >= 10_000) { voicesChecked = now; voices = Voices.all(this).isNotEmpty() }
                    val name = Listen.name(this)
                    val why = pause(s, name, voices)
                    if (why != null) {
                        show(why)
                        mic?.release(); mic = null
                        if (why.startsWith("מוריד")) runCatching { Models.ensureDownloads(this) }
                        Thread.sleep(1000)
                        continue
                    }
                    // The name may have changed: the spotter's keywords with it.
                    if (hearing == null || heardFor != name) {
                        hearing?.close()
                        hearing = runCatching { Listen.Hearing(this, Listen.keywordsFile(this, name)) }.onFailure { Log.e(TAG, "the model didn't load", it) }.getOrNull()
                        heardFor = name
                        if (hearing == null) { show("מודל ההאזנה לא נטען"); Thread.sleep(30_000); continue }
                    }
                    if (mic == null) {
                        mic = openMic()
                        if (mic == null) { show("המיקרופון לא זמין"); Thread.sleep(5000); continue }
                        lastFed = index  // what was before is gone: start afresh
                        hearing.restart()
                    }
                    show("מקשיב")
                }
                val m = mic ?: continue
                val h = hearing ?: continue
                index++
                val at = ((index % RING) * Listen.FRAME).toInt()
                var off = 0
                while (off < Listen.FRAME && running) {
                    val n = m.read(ring, at + off, Listen.FRAME - off)
                    if (n < 0) { Log.w(TAG, "read: $n"); mic?.release(); mic = null; break }
                    off += n
                }
                if (off < Listen.FRAME) continue
                var sq = 0.0
                for (i in at until at + Listen.FRAME) sq += ring[i].toDouble() * ring[i]
                val rms = sqrt(sq / Listen.FRAME)
                /** A sentence heard: to VoiceRequests if it opens with the name (or the spotter caught it), with its sound. */
                fun take(sentence: Listen.Hearing.Sentence) {
                    if (sentence.lastFrame == sent) return  // caught again, late: handled already
                    if (!sentence.spotted && !Listen.addressed(sentence.text, heardFor)) return
                    sent = sentence.lastFrame
                    val first = maxOf(sentence.firstFrame, sentence.lastFrame - MAX_FRAMES + 1, index - RING + 1)
                    val audio = ShortArray(((sentence.lastFrame - first + 1) * Listen.FRAME).toInt())
                    for (k in first..sentence.lastFrame) {
                        System.arraycopy(ring, ((k % RING) * Listen.FRAME).toInt(), audio, ((k - first) * Listen.FRAME).toInt(), Listen.FRAME)
                    }
                    requests.execute { heard(sentence, audio) }
                }
                if (rms >= GATE) hang = HANG else if (hang > 0) hang--
                if (rms < GATE && hang == 0) {
                    // The sound stopped: what was said is finished now, not dropped by the next sound.
                    if (lastFed == index - 1) h.finish(lastFed).forEach(::take)
                    continue
                }
                val from = maxOf(lastFed + 1, index - PRE + 1)
                if (from > lastFed + 1) h.restart()
                for (j in from..index) h.feed(ring, ((j % RING) * Listen.FRAME).toInt(), j)?.let(::take)
                lastFed = index
            }
        } catch (e: InterruptedException) {
            // stopping
        } catch (e: Throwable) {
            // Not the app with it: an error here (the model's native code) stops the listening only.
            Log.e(TAG, "listening stopped", e)
            Trail.note(this, "listening stopped: $e")
            show("ההאזנה נעצרה בגלל תקלה")
        } finally {
            mic?.release()
            hearing?.close()
        }
    }

    /** A sentence that opened with the name: whose voice, then VoiceRequests. */
    private fun heard(s: Listen.Hearing.Sentence, audio: ShortArray) {
        try {
            val notes = mutableListOf<String>()
            val print = Voices.voiceprint(this, audio)
            val who = print?.let { p -> Voices.whose(this, p) { notes += it } }
            if (who == null) {
                // Not one of the voices chosen: nothing of what was said is kept.
                Trail.note(this, "a sentence opening with the name, not a chosen voice" + (if (s.spotted) " (spotted)" else "") + "\n  " + notes.joinToString("\n  "))
                return
            }
            // The words of the sentence; if only the spotter caught it, as written all the same.
            VoiceRequests.handle(this, who.first, s.text.ifBlank { return }, who.second)
        } catch (e: Throwable) {
            Log.w(TAG, "a request failed", e)
        }
    }
}
