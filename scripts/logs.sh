#!/bin/sh
# Follow the background server log.
set -eu
HERE="$(cd "$(dirname "$0")/.." && pwd)"
DATA_DIR="${RUNEPROGRESS_DATA_DIR:-$HERE/data}"
exec tail -n "${1:-80}" -f "$DATA_DIR/server.log"
