#!/usr/bin/env python3
"""
Build a mixed-precision whisper.cpp model: encoder weights from one
quantized file, everything else from another.

    python3 mix_model.py ENCODER_SOURCE.bin REST_SOURCE.bin OUT.bin

Both inputs must be the same model quantized two ways (whisper-quantize).
The header's ftype is set to 500 + 20*encoder_ftype + other_ftype, which
the patched whisper.cpp in the app understands
(app/src/main/cpp/patches/whisper-mixed-weights.patch).

Why: on phone CPUs with int8 matrix instructions (e.g. Snapdragon 8 Elite),
Q8_0 makes the encoder's big batched matmuls fastest, while Q5_0 makes the
decoder's per-token matrix-vector products fastest.
"""

import struct
import sys

MAGIC = 0x67676D6C
QNT_VERSION_FACTOR = 1000
# ggml type -> (elements per block, bytes per block)
TYPE_SIZES = {0: (1, 4), 1: (1, 2), 2: (32, 18), 3: (32, 20), 6: (32, 22), 7: (32, 24), 8: (32, 34)}


def read_header(f):
    """Return (header bytes, ftype offset within them)."""
    out = bytearray()

    def take(n):
        b = f.read(n)
        if len(b) != n:
            raise ValueError("truncated model file")
        out.extend(b)
        return b

    if struct.unpack("<i", take(4))[0] != MAGIC:
        raise ValueError("not a whisper.cpp ggml model")
    take(4 * 10)  # n_vocab .. n_mels
    ftype_offset = len(out)
    take(4)
    n_mel, n_fft = struct.unpack("<ii", take(8))
    take(4 * n_mel * n_fft)
    (n_words,) = struct.unpack("<i", take(4))
    for _ in range(n_words):
        (length,) = struct.unpack("<i", take(4))
        take(length)
    return bytes(out), ftype_offset


def tensors(f):
    """Yield (name, raw bytes of the whole tensor record)."""
    while True:
        head = f.read(12)
        if not head:
            return
        n_dims, name_len, ttype = struct.unpack("<iii", head)
        dims_raw = f.read(4 * n_dims)
        dims = struct.unpack(f"<{n_dims}i", dims_raw)
        name = f.read(name_len)
        n = 1
        for d in dims:
            n *= d
        per_block, block_bytes = TYPE_SIZES[ttype]
        data = f.read(n // per_block * block_bytes)
        yield name.decode(), head + dims_raw + name + data


def main():
    if len(sys.argv) != 4:
        sys.exit(__doc__)
    enc_path, rest_path, out_path = sys.argv[1:]
    with open(enc_path, "rb") as fe, open(rest_path, "rb") as fr, open(out_path, "wb") as out:
        enc_header, off = read_header(fe)
        rest_header, _ = read_header(fr)
        enc_ftype = struct.unpack_from("<i", enc_header, off)[0]
        rest_ftype = struct.unpack_from("<i", rest_header, off)[0]
        qntvr = rest_ftype // QNT_VERSION_FACTOR
        mixed = qntvr * QNT_VERSION_FACTOR + 500 + 20 * (enc_ftype % QNT_VERSION_FACTOR) + rest_ftype % QNT_VERSION_FACTOR
        header = bytearray(rest_header)
        struct.pack_into("<i", header, off, mixed)
        out.write(header)
        n_enc = 0
        for (name_e, rec_e), (name_r, rec_r) in zip(tensors(fe), tensors(fr)):
            if name_e != name_r:
                raise ValueError(f"tensor order differs: {name_e} vs {name_r}")
            if name_e.startswith("encoder."):
                out.write(rec_e)
                n_enc += 1
            else:
                out.write(rec_r)
    print(f"wrote {out_path}: ftype {mixed}, {n_enc} encoder tensors from {enc_path}")


if __name__ == "__main__":
    main()
