# Shared by install.sh and start.sh. Expects REPO_DIR.
# Puts Homebrew on PATH (it is often missing in GUI apps / non-login shells)
# and locates a Python 3.9+ interpreter.

_transcript_prepend_path() {
  case ":$PATH:" in
    *":$1:"*) ;;
    *) PATH="$1:$PATH" ;;
  esac
}

BREW=""
if [[ "$(uname -s 2>/dev/null || true)" == "Darwin" && "$(uname -m)" == "arm64" && -x /opt/homebrew/bin/brew ]]; then
  # Apple Silicon: prefer ARM Homebrew so whisper-cli can use Metal.
  _transcript_prepend_path /opt/homebrew/bin
  BREW=/opt/homebrew/bin/brew
elif [[ -x /opt/homebrew/bin/brew ]]; then
  _transcript_prepend_path /opt/homebrew/bin
  BREW=/opt/homebrew/bin/brew
elif [[ -x /usr/local/bin/brew ]]; then
  _transcript_prepend_path /usr/local/bin
  BREW=/usr/local/bin/brew
elif [[ -x /home/linuxbrew/.linuxbrew/bin/brew ]]; then
  _transcript_prepend_path /home/linuxbrew/.linuxbrew/bin
  BREW=/home/linuxbrew/.linuxbrew/bin/brew
else
  BREW="$(command -v brew || true)"
  if [[ -n "$BREW" ]]; then
    _transcript_prepend_path "$(dirname "$BREW")"
  fi
fi
export PATH
export BREW

# Print the absolute path of a Python 3.9+ interpreter, or return 1.
transcript_find_python() {
  local c path
  for c in python3 python; do
    path="$(command -v "$c" || true)"
    [[ -n "$path" ]] || continue
    if "$path" -c 'import sys; raise SystemExit(0 if sys.version_info >= (3, 9) else 1)' 2>/dev/null; then
      printf '%s\n' "$path"
      return 0
    fi
  done
  return 1
}
