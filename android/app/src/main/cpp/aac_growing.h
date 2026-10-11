// Incremental decoder for a call recording that's still being written
// (see aac_growing.c).
#pragma once

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct GrowingAac GrowingAac;

// asc: the AAC AudioSpecificConfig (the recorder's fixed settings).
GrowingAac *growing_aac_open(const uint8_t *asc, int asc_len);
void growing_aac_free(GrowingAac *g);

// Decodes the complete frames written since the last call (all of them if
// `final`, i.e. the recording is finished), up to about a minute of audio
// per call: call again until it returns none. Returns mono float PCM at the
// stream's sample rate in *out (free() it), *n_out samples. Returns -1 if
// the file can't be opened.
int growing_aac_decode(GrowingAac *g, const char *path, int final, float **out, int64_t *n_out);

// File offset of the next undecoded frame (0 until the audio is located),
// for saving progress; growing_aac_resume_at() continues from a saved one.
int64_t growing_aac_offset(const GrowingAac *g);
void growing_aac_resume_at(GrowingAac *g, int64_t offset);

#ifdef __cplusplus
}
#endif
