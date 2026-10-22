// JNI bridge to sherpa-onnx's speaker diarization (Diarizer.kt) and speaker
// embeddings — "voiceprints" — (Voice.kt).
//
// Uses sherpa's C API instead of its Kotlin one because the Kotlin one takes
// the whole call as a Java float array: ~350MB for a 90-minute call, more
// than Android lets an app's Java heap grow. Here the audio is read from the
// 16kHz 16-bit PCM file the call was decoded into (PcmFile.kt) into native
// memory, which isn't capped that way.

#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <vector>

#include "sherpa-onnx/c-api/c-api.h"

#define LOG_TAG "diarizejni"

extern "C" {

// Returns [start, end, speaker] (seconds, seconds, speaker index) per turn,
// in order; null on failure.
JNIEXPORT jfloatArray JNICALL
Java_io_github_tpinchasi_calltranscripts_Diarizer_nativeDiarize(
        JNIEnv *env, jclass, jstring jpcm, jstring jsegmentation, jstring jembedding,
        jint num_speakers, jfloat threshold, jint threads) {
    const char *pcm_path = env->GetStringUTFChars(jpcm, nullptr);
    FILE *f = fopen(pcm_path, "rb");
    env->ReleaseStringUTFChars(jpcm, pcm_path);
    if (!f) return nullptr;
    fseeko(f, 0, SEEK_END);
    const int64_t n = ftello(f) / 2;
    fseeko(f, 0, SEEK_SET);
    std::vector<float> samples(n);
    {
        std::vector<int16_t> block(1 << 16);
        int64_t done = 0;
        while (done < n) {
            const size_t got = fread(block.data(), 2, std::min<int64_t>(n - done, int64_t(block.size())), f);
            if (got == 0) break;
            for (size_t i = 0; i < got; ++i) samples[done + i] = block[i] / 32768.0f;
            done += int64_t(got);
        }
        samples.resize(done);
    }
    fclose(f);

    const char *segmentation = env->GetStringUTFChars(jsegmentation, nullptr);
    const char *embedding = env->GetStringUTFChars(jembedding, nullptr);
    SherpaOnnxOfflineSpeakerDiarizationConfig config{};
    config.segmentation.pyannote.model = segmentation;
    // sherpa's default (as the desktop app): 0.25 was 2.4x faster, with 96%
    // of a test call's frames given the same speaker, but on a call of short
    // turns it heard one: a 42-second call's other side came out as two
    // overlaps, and the whole call as one speaker (22.10.2026). At 0.1 its
    // turns alternate (0.15 too).
    config.segmentation.pyannote.window_shift_ratio = 0.1f;
    config.segmentation.num_threads = threads;
    config.segmentation.provider = "cpu";
    config.embedding.model = embedding;
    config.embedding.num_threads = threads;
    config.embedding.provider = "cpu";
    config.clustering.num_clusters = num_speakers;
    config.clustering.threshold = threshold;
    config.min_duration_on = 0.3f;
    config.min_duration_off = 0.5f;
    const SherpaOnnxOfflineSpeakerDiarization *sd = SherpaOnnxCreateOfflineSpeakerDiarization(&config);
    env->ReleaseStringUTFChars(jsegmentation, segmentation);
    env->ReleaseStringUTFChars(jembedding, embedding);
    if (!sd) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "couldn't load the diarization models");
        return nullptr;
    }

    const SherpaOnnxOfflineSpeakerDiarizationResult *r =
            SherpaOnnxOfflineSpeakerDiarizationProcess(sd, samples.data(), int32_t(samples.size()));
    jfloatArray result = nullptr;
    if (r) {
        const int32_t count = SherpaOnnxOfflineSpeakerDiarizationResultGetNumSegments(r);
        const SherpaOnnxOfflineSpeakerDiarizationSegment *segs =
                SherpaOnnxOfflineSpeakerDiarizationResultSortByStartTime(r);
        std::vector<float> out;
        out.reserve(size_t(count) * 3);
        for (int32_t i = 0; i < count; ++i) {
            out.push_back(segs[i].start);
            out.push_back(segs[i].end);
            out.push_back(float(segs[i].speaker));
        }
        if (segs) SherpaOnnxOfflineSpeakerDiarizationDestroySegment(segs);
        SherpaOnnxOfflineSpeakerDiarizationDestroyResult(r);
        result = env->NewFloatArray(jsize(out.size()));
        if (result && !out.empty()) env->SetFloatArrayRegion(result, 0, jsize(out.size()), out.data());
    }
    SherpaOnnxDestroyOfflineSpeakerDiarization(sd);
    return result;
}

// A voiceprint of the speech in `ranges` ([start, end] pairs, in seconds)
// of a PcmFile: the speaker embedding of those stretches put together.
// Null if there's too little speech.
JNIEXPORT jfloatArray JNICALL
Java_io_github_tpinchasi_calltranscripts_Voice_nativeEmbedding(
        JNIEnv *env, jclass, jstring jpcm, jstring jmodel, jfloatArray jranges, jint threads) {
    const char *model = env->GetStringUTFChars(jmodel, nullptr);
    SherpaOnnxSpeakerEmbeddingExtractorConfig config{};
    config.model = model;
    config.num_threads = threads;
    config.provider = "cpu";
    const SherpaOnnxSpeakerEmbeddingExtractor *ex = SherpaOnnxCreateSpeakerEmbeddingExtractor(&config);
    env->ReleaseStringUTFChars(jmodel, model);
    if (!ex) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "couldn't load the embedding model");
        return nullptr;
    }
    const char *pcm_path = env->GetStringUTFChars(jpcm, nullptr);
    FILE *f = fopen(pcm_path, "rb");
    env->ReleaseStringUTFChars(jpcm, pcm_path);
    jfloatArray result = nullptr;
    if (f) {
        const SherpaOnnxOnlineStream *stream = SherpaOnnxSpeakerEmbeddingExtractorCreateStream(ex);
        std::vector<float> ranges(env->GetArrayLength(jranges));
        env->GetFloatArrayRegion(jranges, 0, jsize(ranges.size()), ranges.data());
        std::vector<int16_t> block;
        std::vector<float> samples;
        for (size_t i = 0; i + 1 < ranges.size(); i += 2) {
            const int64_t from = int64_t(ranges[i] * 16000), to = int64_t(ranges[i + 1] * 16000);
            if (to <= from || fseeko(f, from * 2, SEEK_SET) != 0) continue;
            block.resize(to - from);
            const size_t got = fread(block.data(), 2, block.size(), f);
            samples.resize(got);
            for (size_t k = 0; k < got; ++k) samples[k] = block[k] / 32768.0f;
            if (got) SherpaOnnxOnlineStreamAcceptWaveform(stream, 16000, samples.data(), int32_t(got));
        }
        fclose(f);
        SherpaOnnxOnlineStreamInputFinished(stream);
        if (SherpaOnnxSpeakerEmbeddingExtractorIsReady(ex, stream)) {
            const float *v = SherpaOnnxSpeakerEmbeddingExtractorComputeEmbedding(ex, stream);
            const int32_t dim = SherpaOnnxSpeakerEmbeddingExtractorDim(ex);
            result = env->NewFloatArray(dim);
            if (result) env->SetFloatArrayRegion(result, 0, dim, v);
            SherpaOnnxSpeakerEmbeddingExtractorDestroyEmbedding(v);
        }
        SherpaOnnxDestroyOnlineStream(stream);
    }
    SherpaOnnxDestroySpeakerEmbeddingExtractor(ex);
    return result;
}

}  // extern "C"
