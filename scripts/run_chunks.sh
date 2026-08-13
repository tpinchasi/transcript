#!/bin/bash
SCRATCH="/private/tmp/claude-504/-Users-tpinchasi/23931ecd-f105-41a7-b706-2aa82f523807/scratchpad"
CHUNKS="$SCRATCH/chunks"
MODEL="$SCRATCH/ggml-medium.bin"
OUT="$SCRATCH/chunk_transcripts"
mkdir -p "$OUT"

for f in "$CHUNKS"/chunk_*.wav; do
  base=$(basename "$f" .wav)
  if [ -s "$OUT/$base.txt" ]; then
    echo "=== Skipping $base (already done) ==="
    continue
  fi
  echo "=== Processing $base ==="
  /usr/local/bin/whisper-cli -m "$MODEL" -f "$f" -l he -otxt -of "$OUT/$base" --entropy-thold 2.4 --no-timestamps
  echo "=== Done $base ==="
done
echo "ALL CHUNKS COMPLETE"
