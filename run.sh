#!/bin/sh
# Run RuneProgress in the foreground (Ctrl+C stops it). Scripts/start.sh runs it in the background.
set -eu
HERE="$(cd "$(dirname "$0")/.." && pwd)"
exec python3 "$HERE/run.py" "$@"
