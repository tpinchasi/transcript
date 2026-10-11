package io.github.tpinchasi.calltranscripts

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder

/** Decodes any audio file Android can read into 16kHz mono PCM — the input
 *  whisper and the diarizer expect (ffmpeg's job on desktop) — streaming it
 *  into a [PcmFile] so a long call never has to be in memory at once. */
object AudioDecoder {
    const val SAMPLE_RATE = 16000

    fun decode(context: Context, uri: Uri, out: PcmFile) {
        val extractor = MediaExtractor()
        extractor.setDataSource(context, uri, null)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: error("no audio track")
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, 0)
        codec.start()

        var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var encoding = AudioFormat.ENCODING_PCM_16BIT
        var sink: PcmSink? = null
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        try {
            while (true) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                } else if (o >= 0) {
                    val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                    buf.position(info.offset).limit(info.offset + info.size)
                    val s = sink ?: PcmSink(out, rate).also { sink = it }
                    if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
                        val a = FloatArray(buf.remaining() / 4)
                        buf.asFloatBuffer().get(a)
                        s.write(downmix(a.size / channels, channels) { a[it] })
                    } else {
                        val a = ShortArray(buf.remaining() / 2)
                        buf.asShortBuffer().get(a)
                        s.write(downmix(a.size / channels, channels) { a[it] / 32768f })
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            sink?.flush()
        } finally {
            sink?.close()
            codec.stop()
            codec.release()
            extractor.release()
        }
    }

    /** `frames` frames of `channels` interleaved samples, averaged to mono. */
    private inline fun downmix(frames: Int, channels: Int, sample: (Int) -> Float) = FloatArray(frames) { f ->
        var sum = 0f
        for (c in 0 until channels) sum += sample(f * channels + c)
        sum / channels
    }
}
