// Incremental decoding of an MP4/M4A recording that's still being written.
//
// Samsung's call recorder streams AAC frames into the file's "mdat" box
// during the call and only writes the MP4 index at hang-up, so normal
// decoders refuse the file until then. FFmpeg's AAC decoder can find each
// raw frame's end by itself — and its decode callback reports exactly how
// many bytes a frame used. That lets this keep the decoder alive and
// remember the byte where the last complete frame ended, so each call only
// decodes audio written since the previous one (instead of re-decoding a
// long call from the start every few seconds).
//
// Uses FFmpeg's internal FFCodec interface (pinned FFmpeg version, see
// CMakeLists.txt), so it's in C and compiled with FFmpeg's own headers.

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "libavcodec/avcodec.h"
#include "libavcodec/codec_internal.h"

#include "aac_growing.h"

struct GrowingAac {
    AVCodecContext *ctx;
    AVFrame *frame;
    AVPacket *pkt;
    int64_t offset;      // file offset of the next undecoded frame; 0 = not located yet
    int64_t mdat_end;    // end of the audio data, or -1 while the file is still being written
};

// The largest AAC-LC frame is 6144 bits per channel. While the file is still
// growing, a frame is only decoded if at least this much data follows its
// start, so a half-written frame is never mistaken for a complete one.
#define SAFETY_BYTES (2 * 768 + 64)

// Most file data read per call (~1 minute of call audio), so a long
// recording seen for the first time is decoded a piece at a time rather
// than into one huge buffer.
#define MAX_READ (1 << 20)

GrowingAac *growing_aac_open(const uint8_t *asc, int asc_len) {
    const AVCodec *codec = avcodec_find_decoder(AV_CODEC_ID_AAC);
    if (!codec) return NULL;
    GrowingAac *g = calloc(1, sizeof *g);
    g->ctx = avcodec_alloc_context3(codec);
    g->ctx->extradata = av_mallocz(asc_len + AV_INPUT_BUFFER_PADDING_SIZE);
    memcpy(g->ctx->extradata, asc, asc_len);
    g->ctx->extradata_size = asc_len;
    if (avcodec_open2(g->ctx, codec, NULL) < 0) {
        growing_aac_free(g);
        return NULL;
    }
    g->frame = av_frame_alloc();
    g->pkt = av_packet_alloc();
    g->mdat_end = -1;
    return g;
}

void growing_aac_free(GrowingAac *g) {
    if (!g) return;
    av_frame_free(&g->frame);
    av_packet_free(&g->pkt);
    avcodec_free_context(&g->ctx);
    free(g);
}

int64_t growing_aac_offset(const GrowingAac *g) { return g->offset; }

void growing_aac_resume_at(GrowingAac *g, int64_t offset) { g->offset = offset; }

static uint32_t be32(const uint8_t *p) { return (uint32_t) p[0] << 24 | p[1] << 16 | p[2] << 8 | p[3]; }

// Finds the mdat box: sets *start to its payload and *end to its end, or
// -1 while its size is still unset (Samsung writes size 1 = "64-bit size
// follows" with the 64-bit size left blank until hang-up).
static int locate_mdat(FILE *f, int64_t *start, int64_t *end) {
    uint8_t h[16];
    int64_t pos = 0;
    for (int i = 0; i < 64; ++i) {
        if (fseeko(f, pos, SEEK_SET) != 0 || fread(h, 1, 16, f) < 8) return -1;
        uint64_t size = be32(h);
        int header = 8;
        if (size == 1) {
            size = (uint64_t) be32(h + 8) << 32 | be32(h + 12);
            header = 16;
        }
        if (memcmp(h + 4, "mdat", 4) == 0) {
            *start = pos + header;
            *end = size > (uint64_t) header ? pos + (int64_t) size : -1;
            return 0;
        }
        if (size < 8) return -1;
        pos += (int64_t) size;
    }
    return -1;
}

int growing_aac_decode(GrowingAac *g, const char *path, int final, float **out, int64_t *n_out) {
    *out = NULL;
    *n_out = 0;
    FILE *f = fopen(path, "rb");
    if (!f) return -1;
    if (g->offset == 0 || g->mdat_end < 0) {
        int64_t start, end;
        if (locate_mdat(f, &start, &end) == 0) {
            if (g->offset == 0) g->offset = start;
            g->mdat_end = end;
        } else if (g->offset == 0) {
            fclose(f);
            return 0;  // no audio written yet
        }
    }
    fseeko(f, 0, SEEK_END);
    int64_t file_end = ftello(f);
    int64_t data_end = g->mdat_end >= 0 && g->mdat_end < file_end ? g->mdat_end : file_end;
    if (data_end <= g->offset) {
        fclose(f);
        return 0;
    }
    int64_t len = data_end - g->offset;
    if (len > MAX_READ) len = MAX_READ;
    // Only the very end of a complete recording can't hold a half-written frame.
    int finished = (final || (g->mdat_end >= 0 && g->mdat_end <= file_end)) && g->offset + len == data_end;
    uint8_t *buf = av_malloc(len + AV_INPUT_BUFFER_PADDING_SIZE);
    fseeko(f, g->offset, SEEK_SET);
    len = (int64_t) fread(buf, 1, len, f);
    fclose(f);
    memset(buf + len, 0, AV_INPUT_BUFFER_PADDING_SIZE);

    const FFCodec *codec = ffcodec(g->ctx->codec);
    size_t cap = 1 << 16, n = 0;
    float *samples = malloc(cap * sizeof(float));
    int64_t pos = 0;
    while (pos < len) {
        if (!finished && len - pos < SAFETY_BYTES) break;  // maybe a half-written frame
        g->pkt->data = buf + pos;
        g->pkt->size = (int) (len - pos);
        int got = 0;
        int used = codec->cb.decode(g->ctx, g->frame, &got, g->pkt);
        if (used <= 0) break;  // damaged or incomplete data: stop here, retry later
        pos += used;
        if (got) {
            const int channels = g->frame->ch_layout.nb_channels;
            if (n + g->frame->nb_samples > cap) {
                while (n + g->frame->nb_samples > cap) cap *= 2;
                samples = realloc(samples, cap * sizeof(float));
            }
            for (int i = 0; i < g->frame->nb_samples; ++i) {
                float s = 0;
                for (int c = 0; c < channels; ++c) s += ((const float *) g->frame->extended_data[c])[i];
                samples[n++] = s / channels;
            }
            av_frame_unref(g->frame);
        }
    }
    av_free(buf);
    g->offset += pos;
    *out = samples;
    *n_out = (int64_t) n;
    return 0;
}
