package io.github.tpinchasi.calltranscripts

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig

/** "Who spoke when", via sherpa-onnx — same models and settings as the
 *  desktop app's diarize.py. Models are bundled in assets/diarization/. */
object Diarizer {
    // See AUTO_THRESHOLD in diarize.py: sherpa's default over-splits phone audio.
    private const val AUTO_THRESHOLD = 1.15f

    fun run(assets: AssetManager, samples: FloatArray, numSpeakers: Int, threads: Int): List<Turn> {
        val config = OfflineSpeakerDiarizationConfig(
            segmentation = OfflineSpeakerSegmentationModelConfig(
                // 0.25 instead of the default 0.1: 2.4x faster, and 96% of
                // frames got the same speaker on a test call.
                pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(
                    model = "diarization/segmentation.onnx",
                    windowShiftRatio = 0.25f,
                ),
                numThreads = threads,
            ),
            embedding = SpeakerEmbeddingExtractorConfig(model = "diarization/embedding.onnx", numThreads = threads),
            clustering = FastClusteringConfig(
                numClusters = if (numSpeakers > 0) numSpeakers else -1,
                threshold = AUTO_THRESHOLD,
            ),
            minDurationOn = 0.3f,
            minDurationOff = 0.5f,
        )
        val sd = OfflineSpeakerDiarization(assets, config)
        try {
            return sd.process(samples)
                .map { Turn(it.start.toDouble(), it.end.toDouble(), it.speaker) }
                .sortedBy { it.start }
        } finally {
            sd.release()
        }
    }
}
