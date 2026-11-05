// Speaker voiceprints on the Snapdragon NPU, through Qualcomm's QNN runtime
// (libQnnHtp.so and libQnnSystem.so, loaded at run time from where the app's
// native libraries are). The voiceprint model (3D-Speaker's ERes2Net, as
// sherpa-onnx runs it on the CPU) comes prepared ahead of time for the
// phone's NPU generation (android/npu/build-kit.sh), at one shape only:
// 1000 frames of 80 log-mel features, 10 seconds. Shorter speech is repeated
// to fill them: its voiceprint stays within 1-2% of the one of the speech
// itself from a second and a half of it (5.11.2026), well inside how far one
// voice's own voiceprints differ.

#pragma once

#include <cstddef>
#include <string>

namespace qnn_voice {

struct Npu;

// The NPU with the prepared model loaded; null, with why, if anything fails
// (no Snapdragon NPU, another generation's model, Qualcomm's files missing).
Npu *open(const std::string &lib_dir, const void *model, size_t size, std::string *why);

// Frames the model takes, and the voiceprint's length.
int frames(const Npu *npu);
int dim(const Npu *npu);

// The voiceprint of `count` frames of 80 features (1 to frames()), as
// sherpa-onnx hands them to the model (the mean taken off). False on failure.
bool embed(Npu *npu, const float *features, int count, float *out);

void close(Npu *npu);

}  // namespace qnn_voice
