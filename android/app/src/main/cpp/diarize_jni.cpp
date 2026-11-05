// JNI bridge to sherpa-onnx's speaker diarization (Diarizer.kt) and speaker
// embeddings — "voiceprints" — (Voice.kt).
//
// Uses sherpa's C API instead of its Kotlin one because the Kotlin one takes
// the whole call as a Java float array: ~350MB for a 90-minute call, more
// than Android lets an app's Java heap grow. Here the audio is read from the
// 16kHz 16-bit PCM file the call was decoded into (PcmFile.kt) into native
// memory, which isn't capped that way.
//
// With the NPU kit's speakers part (NPU_SPEAKERS, CMakeLists.txt), the
// voiceprints diarization makes can go to the Snapdragon NPU
// (nativeDiarizeOnNpu): on the S25 Ultra 7 ms each instead of ~200 ms on
// four CPU cores, the same voiceprints (5.11.2026).

#include <jni.h>
#include <android/asset_manager_jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

#include "sherpa-onnx/c-api/c-api.h"
#ifdef NPU_SPEAKERS
#include "qnn_voice.h"
#endif

#define LOG_TAG "diarizejni"

// [start, end, speaker] (seconds, seconds, speaker index) per turn, in order,
// into `out`; false on failure.
static bool diarize(JNIEnv *env, jstring jpcm, jstring jsegmentation, jstring jembedding,
                    jint num_speakers, jfloat threshold, jint threads, std::vector<float> *out) {
    const char *pcm_path = env->GetStringUTFChars(jpcm, nullptr);
    FILE *f = fopen(pcm_path, "rb");
    env->ReleaseStringUTFChars(jpcm, pcm_path);
    if (!f) return false;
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
        return false;
    }

    const SherpaOnnxOfflineSpeakerDiarizationResult *r =
            SherpaOnnxOfflineSpeakerDiarizationProcess(sd, samples.data(), int32_t(samples.size()));
    const bool ok = r != nullptr;
    if (r) {
        const int32_t count = SherpaOnnxOfflineSpeakerDiarizationResultGetNumSegments(r);
        const SherpaOnnxOfflineSpeakerDiarizationSegment *segs =
                SherpaOnnxOfflineSpeakerDiarizationResultSortByStartTime(r);
        out->reserve(size_t(count) * 3 + 2);
        for (int32_t i = 0; i < count; ++i) {
            out->push_back(segs[i].start);
            out->push_back(segs[i].end);
            out->push_back(float(segs[i].speaker));
        }
        if (segs) SherpaOnnxOfflineSpeakerDiarizationDestroySegment(segs);
        SherpaOnnxOfflineSpeakerDiarizationDestroyResult(r);
    }
    SherpaOnnxDestroyOfflineSpeakerDiarization(sd);
    return ok;
}

static jfloatArray toJava(JNIEnv *env, const std::vector<float> &v) {
    jfloatArray a = env->NewFloatArray(jsize(v.size()));
    if (a && !v.empty()) env->SetFloatArrayRegion(a, 0, jsize(v.size()), v.data());
    return a;
}

// Why nativeDiarizeOnNpu last couldn't use the NPU.
static std::string npu_why;

#ifdef NPU_SPEAKERS
static std::atomic<int> on_npu{0}, on_cpu{0};

// sherpa's hook (sherpa-embedding-hook.patch): a voiceprint on the NPU, or
// on the CPU as before if it can't be (more than the model's 10 seconds).
static int32_t voiceprint_on_npu(const float *features, int32_t frames, int32_t feat_dim,
                                 float *embedding, int32_t dim, void *arg) {
    auto *npu = static_cast<qnn_voice::Npu *>(arg);
    if (feat_dim == 80 && dim == qnn_voice::dim(npu) && qnn_voice::embed(npu, features, frames, embedding)) {
        ++on_npu;
        return 1;
    }
    ++on_cpu;
    return 0;
}
#endif

extern "C" {

// Returns [start, end, speaker] (seconds, seconds, speaker index) per turn,
// in order; null on failure.
JNIEXPORT jfloatArray JNICALL
Java_io_github_tpinchasi_calltranscripts_Diarizer_nativeDiarize(
        JNIEnv *env, jclass, jstring jpcm, jstring jsegmentation, jstring jembedding,
        jint num_speakers, jfloat threshold, jint threads) {
    std::vector<float> out;
    return diarize(env, jpcm, jsegmentation, jembedding, num_speakers, threshold, threads, &out) ? toJava(env, out) : nullptr;
}

// As nativeDiarize, with the voiceprints on the NPU: Qualcomm's QNN libraries
// in lib_dir (where the app's native libraries are), the voiceprint model
// prepared for this phone's chip in the app's assets at `model`. The turns,
// then how many voiceprints were made on the NPU and on the CPU. Null on
// failure, as nativeDiarize; empty if the NPU couldn't be used (nothing was
// done; nativeNpuWhy says why).
JNIEXPORT jfloatArray JNICALL
Java_io_github_tpinchasi_calltranscripts_Diarizer_nativeDiarizeOnNpu(
        JNIEnv *env, jclass, jstring jpcm, jstring jsegmentation, jstring jembedding,
        jint num_speakers, jfloat threshold, jint threads, jstring jlib_dir, jobject jassets, jstring jmodel) {
#ifdef NPU_SPEAKERS
    const char *d = env->GetStringUTFChars(jlib_dir, nullptr);
    const std::string lib_dir = d;
    env->ReleaseStringUTFChars(jlib_dir, d);
    // Where the NPU finds its side of Qualcomm's runtime (as nativeLoadNpu).
    setenv("ADSP_LIBRARY_PATH", lib_dir.c_str(), 0);
    std::vector<char> model;
    const char *m = env->GetStringUTFChars(jmodel, nullptr);
    if (AAsset *a = AAssetManager_open(AAssetManager_fromJava(env, jassets), m, AASSET_MODE_BUFFER)) {
        model.resize(size_t(AAsset_getLength64(a)));
        if (AAsset_read(a, model.data(), model.size()) != int(model.size())) model.clear();
        AAsset_close(a);
    }
    env->ReleaseStringUTFChars(jmodel, m);
    if (model.empty()) {
        npu_why = "no voiceprint model for this chip";
        return env->NewFloatArray(0);
    }
    qnn_voice::Npu *npu = qnn_voice::open(lib_dir, model.data(), model.size(), &npu_why);
    if (!npu) return env->NewFloatArray(0);
    on_npu = 0;
    on_cpu = 0;
    SherpaOnnxSetSpeakerEmbeddingHook(voiceprint_on_npu, npu);
    std::vector<float> out;
    const bool ok = diarize(env, jpcm, jsegmentation, jembedding, num_speakers, threshold, threads, &out);
    SherpaOnnxSetSpeakerEmbeddingHook(nullptr, nullptr);
    qnn_voice::close(npu);
    if (!ok) return nullptr;
    out.push_back(float(on_npu.load()));
    out.push_back(float(on_cpu.load()));
    return toJava(env, out);
#else
    npu_why = "not built with the NPU kit's speakers part";
    return env->NewFloatArray(0);
#endif
}

// Why nativeDiarizeOnNpu couldn't use the NPU.
JNIEXPORT jstring JNICALL
Java_io_github_tpinchasi_calltranscripts_Diarizer_nativeNpuWhy(JNIEnv *env, jclass) {
    return env->NewStringUTF(npu_why.c_str());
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


// The speech in `ranges` ([start, end] pairs, in seconds) of a PcmFile, put together.
static std::vector<float> speech(FILE *f, const std::vector<float> &ranges) {
    std::vector<float> out;
    std::vector<int16_t> block;
    for (size_t i = 0; i + 1 < ranges.size(); i += 2) {
        const int64_t from = int64_t(ranges[i] * 16000), to = int64_t(ranges[i + 1] * 16000);
        if (to <= from || fseeko(f, from * 2, SEEK_SET) != 0) continue;
        block.resize(to - from);
        const size_t got = fread(block.data(), 2, block.size(), f);
        for (size_t k = 0; k < got; ++k) out.push_back(block[k] / 32768.0f);
    }
    return out;
}

// The voiceprint of `samples` in one stream, unit length, into `out`; false if too little.
static bool embed_whole(const SherpaOnnxSpeakerEmbeddingExtractor *ex, const float *samples, size_t n, int dim, float *out) {
    const SherpaOnnxOnlineStream *stream = SherpaOnnxSpeakerEmbeddingExtractorCreateStream(ex);
    SherpaOnnxOnlineStreamAcceptWaveform(stream, 16000, samples, int32_t(n));
    SherpaOnnxOnlineStreamInputFinished(stream);
    bool ok = false;
    if (SherpaOnnxSpeakerEmbeddingExtractorIsReady(ex, stream)) {
        const float *v = SherpaOnnxSpeakerEmbeddingExtractorComputeEmbedding(ex, stream);
        double norm = 0;
        for (int d = 0; d < dim; ++d) norm += double(v[d]) * v[d];
        norm = norm > 0 ? std::sqrt(norm) : 1;
        for (int d = 0; d < dim; ++d) out[d] = float(v[d] / norm);
        SherpaOnnxSpeakerEmbeddingExtractorDestroyEmbedding(v);
        ok = true;
    }
    SherpaOnnxDestroyOnlineStream(stream);
    return ok;
}

// The NPU model's one shape is 10 seconds (1000 frames): a piece just under it.
static constexpr size_t NPU_PIECE = 9 * 16000 + 12800;  // 9.8 s

// Voiceprints of several groups' speech at once (Diarization.join), the
// model loaded once: `groups`, each [start, end] pairs in seconds. On the
// NPU (`npu_model` not null, as nativeDiarizeOnNpu), each group's speech
// in equal pieces of at most the model's 10 seconds, their voiceprints
// averaged by length (on 16 calls on the Mac, the same speakers as one
// voiceprint of it all, 6.11.2026); on the CPU, of it all at once. Returns
// groups × dim values (a group with too little speech: NaN), then 1 if the
// NPU was used, else 0. Null on failure.
JNIEXPORT jfloatArray JNICALL
Java_io_github_tpinchasi_calltranscripts_Voice_nativeEmbeddings(
        JNIEnv *env, jclass, jstring jpcm, jstring jmodel, jobjectArray jgroups, jint threads,
        jstring jlib_dir, jobject jassets, jstring jnpu_model) {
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
    const int dim = SherpaOnnxSpeakerEmbeddingExtractorDim(ex);
    const char *pcm_path = env->GetStringUTFChars(jpcm, nullptr);
    FILE *f = fopen(pcm_path, "rb");
    env->ReleaseStringUTFChars(jpcm, pcm_path);
    if (!f) {
        SherpaOnnxDestroySpeakerEmbeddingExtractor(ex);
        return nullptr;
    }
    bool npu_on = false;
#ifdef NPU_SPEAKERS
    qnn_voice::Npu *npu = nullptr;
    if (jnpu_model && jlib_dir && jassets) {
        const char *d = env->GetStringUTFChars(jlib_dir, nullptr);
        const std::string lib_dir = d;
        env->ReleaseStringUTFChars(jlib_dir, d);
        setenv("ADSP_LIBRARY_PATH", lib_dir.c_str(), 0);
        std::vector<char> bin;
        const char *m = env->GetStringUTFChars(jnpu_model, nullptr);
        if (AAsset *a = AAssetManager_open(AAssetManager_fromJava(env, jassets), m, AASSET_MODE_BUFFER)) {
            bin.resize(size_t(AAsset_getLength64(a)));
            if (AAsset_read(a, bin.data(), bin.size()) != int(bin.size())) bin.clear();
            AAsset_close(a);
        }
        env->ReleaseStringUTFChars(jnpu_model, m);
        if (!bin.empty()) npu = qnn_voice::open(lib_dir, bin.data(), bin.size(), &npu_why);
        if (npu) {
            on_npu = 0;
            on_cpu = 0;
            SherpaOnnxSetSpeakerEmbeddingHook(voiceprint_on_npu, npu);
            npu_on = true;
        }
    }
#endif
    const jsize n = env->GetArrayLength(jgroups);
    std::vector<float> out(size_t(n) * dim + 1, NAN);
    std::vector<float> piece(dim);
    for (jsize g = 0; g < n; ++g) {
        auto jr = static_cast<jfloatArray>(env->GetObjectArrayElement(jgroups, g));
        std::vector<float> ranges(env->GetArrayLength(jr));
        env->GetFloatArrayRegion(jr, 0, jsize(ranges.size()), ranges.data());
        env->DeleteLocalRef(jr);
        const std::vector<float> s = speech(f, ranges);
        float *v = out.data() + size_t(g) * dim;
        if (!npu_on) {
            embed_whole(ex, s.data(), s.size(), dim, v);
            continue;
        }
        const size_t pieces = (s.size() + NPU_PIECE - 1) / NPU_PIECE;
        if (pieces == 0) continue;
        const size_t per = s.size() / pieces;
        std::vector<double> sum(dim, 0.0);
        size_t used = 0;
        for (size_t p = 0; p < pieces; ++p) {
            const size_t from = p * per, to = p + 1 == pieces ? s.size() : from + per;
            if (!embed_whole(ex, s.data() + from, to - from, dim, piece.data())) continue;
            for (int d = 0; d < dim; ++d) sum[d] += double(to - from) * piece[d];
            used += to - from;
        }
        if (used == 0) continue;
        double norm = 0;
        for (int d = 0; d < dim; ++d) norm += sum[d] * sum[d];
        norm = norm > 0 ? std::sqrt(norm) : 1;
        for (int d = 0; d < dim; ++d) v[d] = float(sum[d] / norm);
    }
    fclose(f);
#ifdef NPU_SPEAKERS
    if (npu) {
        SherpaOnnxSetSpeakerEmbeddingHook(nullptr, nullptr);
        qnn_voice::close(npu);
    }
#endif
    SherpaOnnxDestroySpeakerEmbeddingExtractor(ex);
    out.back() = npu_on ? 1.0f : 0.0f;
    return toJava(env, out);
}

}  // extern "C"
