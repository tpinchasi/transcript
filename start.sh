#!/usr/bin/env bash
# Launch the transcription web UI. Extra args pass through to webui.py
# (e.g. ./start.sh --port 9000 --no-browser).
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
exec python3 app/webui.py "$@"
