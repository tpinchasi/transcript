package io.github.tpinchasi.perfectspouse

import android.content.Context
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Listening for the owner's name at home (ListenService), with ivrit.ai's
 * Hebrew streaming model (zipformer2-66m-streaming-he, Yakov Kolani,
 * CC BY 4.0), downloaded when the user turns it on.
 *
 * Tried on the S25 Ultra (29.10.2026, 2 recordings of the owner from across
 * the room, 50 phrases and decoys; the test app in the scratchpad):
 *  - English keyword models heard the Israeli "היי תומר" as "THEY DON'T";
 *    only a Hebrew one hears it;
 *  - its keyword spotter caught "היי תומר" said naturally 5 of 10, its
 *    transcription 4 (most came out "הייתי אומר": the greeting runs into
 *    the name), the two together 7; "שלום/אהלן תומר" transcribed 5 of 5;
 *    no false alarm on "תומר" alone, "היי עומר", "שלום עומר", "הייתי אומר",
 *    "היי לידור" or talk that names him;
 *  - with a sound gate, 0.57–0.67% of the battery an hour (28–33 mA, most of
 *    it the microphone itself; the model 1–2.5 mA).
 * So both run, on the gated sound only, and a sentence opening with the name
 * is handed to VoiceRequests, which decides what's a request.
 */
object Listen {
    /** Pinned: the revision tried (the files' SHA-256: 6c6febcb…ffcd, feb03e7c…a906, 1d2c6d8e…cae, e4ebb5e7…f4a, 80e625d3…29f0). */
    private const val REPO = "https://huggingface.co/ivrit-ai/zipformer2-66m-streaming-he/resolve/ee769a2a13b887f91572eec349458bfb0fe79e7a"

    val encoder = ModelInfo("he-stream-encoder.int8.onnx", 70_478_964, "$REPO/sherpa-onnx/encoder.int8.onnx")
    val decoder = ModelInfo("he-stream-decoder.int8.onnx", 1_049_105, "$REPO/sherpa-onnx/decoder.int8.onnx")
    val joiner = ModelInfo("he-stream-joiner.int8.onnx", 771_805, "$REPO/sherpa-onnx/joiner.int8.onnx")
    val tokens = ModelInfo("he-stream-tokens.txt", 17_086, "$REPO/sherpa-onnx/tokens.txt")
    /** Its word pieces' scores, to write the name as the spotter wants it (Pieces). */
    val pieces = ModelInfo("he-stream-bpe.model", 262_382, "$REPO/bpe.model")

    val files = listOf(encoder, decoder, joiner, tokens, pieces)

    fun file(context: Context, m: ModelInfo): File = File(Models.dir(context), m.file)

    /** All of it downloaded. */
    fun ready(context: Context): Boolean = files.all { file(context, it).length() == it.bytes }

    /** The owner's name as it's listened for: their first name. */
    fun name(context: Context): String = MyVoice.load(context).name.trim().substringBefore(' ')

    /** Greetings said before the name, for the spotter ("היי תומר"); the name alone is the transcription's. */
    private val GREETINGS = listOf("היי", "הי", "שלום", "אהלן")

    /** Up to this many words before the name, in a sentence that opens with it ("טוב אז תומר, …"). */
    private const val BEFORE = 2

    /**
     * Whether `text` (the transcription) opens a sentence with `name`: within
     * its first words ("היי תומר, …", "תומר, …", "אז תומר …"), with "ו"
     * before it too (heard so: "ותומר"). Not further on ("אמרתי לתומר ש…").
     */
    fun addressed(text: String, name: String): Boolean {
        val n = norm(name)
        if (n.isEmpty()) return false
        return text.split(Regex("""[,.?!;:\n]+""")).any { clause ->
            val words = clause.split(Regex("""\s+""")).map(::norm).filter { it.isNotEmpty() }
            words.take(BEFORE + 1).any { it == n || it == "ו$n" }
        }
    }

    private fun norm(w: String) = w.filter { it.isLetterOrDigit() }

    /** The spotter's keywords for `name`, written for it (filesDir/listen-keywords.txt). */
    fun keywordsFile(context: Context, name: String): File {
        val p = Pieces.read(file(context, pieces).readBytes())
        return File(context.filesDir, "listen-keywords.txt").apply { writeText(keywords(name, p)) }
    }

    /**
     * Whether `clip` (16 kHz, said once at enrollment) would wake it, and what
     * was heard: as ListenService hears, all of it fed, then 1.5 s of quiet.
     */
    fun check(context: Context, clip: ShortArray, name: String): Pair<Boolean, String> {
        Hearing(context, keywordsFile(context, name)).use { h ->
            val audio = clip + ShortArray(24_000)
            val heard = mutableListOf<Hearing.Sentence>()
            var i = 0L
            var at = 0
            while (at + FRAME <= audio.size) {
                h.feed(audio, at, i++)?.let { heard += it }
                at += FRAME
            }
            val text = heard.joinToString(" ") { it.text }.trim()
            return heard.any { it.spotted || addressed(it.text, name) } to text
        }
    }

    /** The spotter's keywords for `name`, a line each: each greeting before it, in word pieces. */
    fun keywords(name: String, p: Pieces): String =
        GREETINGS.joinToString("") { g -> p.encode("$g $name").joinToString(" ") + " @" + g + "_" + name + "\n" }

    /**
     * Sentencepiece's unigram split of a text into the model's word pieces (as
     * its own text2token does): the best-scoring split by the pieces' log
     * probabilities, read from bpe.model. Tried on the English model's own
     * keyword examples: the same pieces as theirs.
     */
    class Pieces(private val scores: Map<String, Float>) {
        private val longest = scores.keys.maxOfOrNull { it.length } ?: 1

        fun encode(text: String): List<String> {
            val s = text.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }.joinToString("") { "▁$it" }
            val best = DoubleArray(s.length + 1) { Double.NEGATIVE_INFINITY }
            val from = IntArray(s.length + 1) { -1 }
            best[0] = 0.0
            for (i in 1..s.length) for (j in maxOf(0, i - longest) until i) {
                val score = scores[s.substring(j, i)] ?: continue
                if (best[j] == Double.NEGATIVE_INFINITY) continue
                if (best[j] + score > best[i]) { best[i] = best[j] + score; from[i] = j }
            }
            if (s.isNotEmpty() && from[s.length] < 0) return emptyList()
            val out = mutableListOf<String>()
            var i = s.length
            while (i > 0) { out += s.substring(from[i], i); i = from[i] }
            return out.reversed()
        }

        companion object {
            /** The pieces of a sentencepiece model (its protobuf: pieces = 1 {piece = 1, score = 2}), but the special ones. */
            fun read(bytes: ByteArray): Pieces {
                val out = HashMap<String, Float>()
                val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                fun varint(): Long { var v = 0L; var shift = 0; while (true) { val c = b.get().toInt() and 0xFF; v = v or ((c and 0x7F).toLong() shl shift); shift += 7; if (c < 0x80) return v } }
                fun skip(wire: Int) = when (wire) { 0 -> { varint(); Unit }; 1 -> { b.position(b.position() + 8); Unit }; 2 -> { val n = varint().toInt(); b.position(b.position() + n); Unit }; 5 -> { b.position(b.position() + 4); Unit }; else -> error("wire type $wire") }
                while (b.hasRemaining()) {
                    val key = varint().toInt()
                    if (key shr 3 == 1 && key and 7 == 2) {
                        val end = varint().toInt() + b.position()
                        var piece = ""; var score = 0f; var type = 1
                        while (b.position() < end) {
                            val k = varint().toInt()
                            when {
                                k shr 3 == 1 && k and 7 == 2 -> { val n = varint().toInt(); piece = String(bytes, b.position(), n, Charsets.UTF_8); b.position(b.position() + n) }
                                k shr 3 == 2 && k and 7 == 5 -> score = b.float
                                k shr 3 == 3 && k and 7 == 0 -> type = varint().toInt()
                                else -> skip(k and 7)
                            }
                        }
                        // 1: a normal piece (2 unknown, 3 control, 4 user-defined, 6 byte).
                        if (type == 1) out[piece] = score
                    } else skip(key and 7)
                }
                return Pieces(out)
            }
        }
    }

    /**
     * The model listening: its keyword spotter and its transcription, fed the
     * same 80-ms frames. `heard` gets each sentence as it ends (the model's
     * endpoint: 0.8 s of quiet after speech, or 20 s), with whether the spotter
     * caught a greeting and the name in it, and the frames it took.
     */
    class Hearing(context: Context, keywords: File) : AutoCloseable {
        data class Sentence(val text: String, val spotted: Boolean, val firstFrame: Long, val lastFrame: Long)

        private val model = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(file(context, encoder).path, file(context, decoder).path, file(context, joiner).path),
            tokens = file(context, tokens).path,
            numThreads = 1,
            provider = "cpu",
        )
        private val features = FeatureConfig(sampleRate = 16000, featureDim = 80)
        private val spotter = KeywordSpotter(
            null,
            KeywordSpotterConfig(featConfig = features, modelConfig = model, keywordsFile = keywords.path, keywordsThreshold = 0.25f, keywordsScore = 1.0f, maxActivePaths = 4, numTrailingBlanks = 1),
        )
        private val recognizer = OnlineRecognizer(
            null,
            OnlineRecognizerConfig(
                featConfig = features, modelConfig = model,
                endpointConfig = EndpointConfig(EndpointRule(false, 2.4f, 0f), EndpointRule(true, 0.8f, 0f), EndpointRule(false, 0f, 20f)),
                enableEndpoint = true, decodingMethod = "modified_beam_search", maxActivePaths = 4,
            ),
        )
        private var spotting: OnlineStream = spotter.createStream("")
        private var writing: OnlineStream = recognizer.createStream("")
        private val f = FloatArray(FRAME)
        private var spotted = false
        private var first = -1L

        /** The last sentence, a little while: the spotter may catch its greeting and name only after it ended. */
        private var last: Sentence? = null

        /**
         * Frame `index` (FRAME samples from `samples` at `offset`, 16 kHz); a
         * sentence if one ended with it, or the one just before, if the
         * spotter caught it late (up to [LATE] frames after it ended, with
         * nothing said since).
         */
        fun feed(samples: ShortArray, offset: Int, index: Long): Sentence? {
            for (i in 0 until FRAME) f[i] = samples[offset + i] / 32768f
            return step(index)
        }

        /**
         * The sound stopped (the gate shut): the sentence said is finished, quiet
         * fed after it for its end to come ([FLUSH] frames: the model's last
         * chunk, and the spotter's), else what was written so far; then the
         * streams start afresh. Until then (30.10.2026, the emulator), a sentence
         * whose end came after the gate shut was dropped with the next sound.
         */
        fun finish(index: Long): List<Sentence> {
            val out = mutableListOf<Sentence>()
            java.util.Arrays.fill(f, 0f)
            repeat(FLUSH) { step(index)?.let { out += it } }
            if (first >= 0) {
                writing.inputFinished()
                while (recognizer.isReady(writing)) recognizer.decode(writing)
                val text = recognizer.getResult(writing).text.trim()
                if (text.isNotEmpty() || spotted) out += Sentence(text, spotted, first, index)
            }
            restart()
            return out
        }

        /** The frame in `f`, as frame `index`. */
        private fun step(index: Long): Sentence? {
            if (first < 0) first = index
            var late: Sentence? = null
            spotting.acceptWaveform(f, 16000)
            while (spotter.isReady(spotting)) {
                spotter.decode(spotting)
                if (spotter.getResult(spotting).keyword.isEmpty()) continue
                spotter.reset(spotting)
                val prev = last
                if (prev != null && !prev.spotted && index - prev.lastFrame <= LATE && recognizer.getResult(writing).text.isBlank()) {
                    late = prev.copy(spotted = true).also { last = it }
                } else spotted = true
            }
            writing.acceptWaveform(f, 16000)
            var decoded = false
            while (recognizer.isReady(writing)) { recognizer.decode(writing); decoded = true }
            if (!decoded || !recognizer.isEndpoint(writing)) return late
            val text = recognizer.getResult(writing).text.trim()
            recognizer.reset(writing)
            val s = Sentence(text, spotted, first, index).takeIf { text.isNotEmpty() || spotted }
            spotted = false
            first = -1
            last = s
            return s ?: late
        }

        /** Sound was skipped (the gate was shut): what came before is dropped. */
        fun restart() {
            spotting.release(); spotting = spotter.createStream("")
            writing.release(); writing = recognizer.createStream("")
            spotted = false
            first = -1
            last = null
        }

        override fun close() {
            spotting.release(); writing.release()
            spotter.release(); recognizer.release()
        }
    }

    /** 80 ms at 16 kHz. */
    const val FRAME = 1280
    /** How late the spotter may catch a sentence's greeting and name, in frames (2 s: the transcription's 1.28-s chunks). */
    const val LATE = 25
    /** Quiet fed when the sound stops, for the sentence's end to come (1.6 s: more than a chunk). */
    const val FLUSH = 20
}
