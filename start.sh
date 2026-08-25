#!/usr/bin/env bash
# Launch the transcription web UI. Extra args pass through to webui.py
# (e.g. ./start.sh --port 9000 --no-browser).
set -euo pipefail
REPO_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$REPO_DIR"
# shellcheck source=scripts/env.sh
source "$REPO_DIR/scripts/env.sh"

PYTHON="$(transcript_find_python || true)"
if [[ -z "$PYTHON" ]]; then
  echo "Python 3.9+ not found. Run ./install.sh first." >&2
  exit 1
fi

# -u: unbuffered stdout so "running at http://..." shows up even without a TTY.
exec "$PYTHON" -u app/webui.py "$@"
