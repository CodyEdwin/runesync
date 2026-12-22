#!/bin/sh
# Stop the background RuneProgress server started by scripts/start.sh.
set -eu
HERE="$(cd "$(dirname "$0")/.." && pwd)"
DATA_DIR="${RUNEPROGRESS_DATA_DIR:-$HERE/data}"
PIDFILE="$DATA_DIR/runeprogress.pid"
if [ ! -f "$PIDFILE" ]; then
    echo "RuneProgress is not running (no pid file)."
    exit 0
fi
PID="$(cat "$PIDFILE" 2>/dev/null || true)"
if [ -z "$PID" ] || ! kill -0 "$PID" 2>/dev/null; then
    rm -f "$PIDFILE"
    echo "RuneProgress is not running (stale pid file removed)."
    exit 0
fi
kill -TERM "$PID" 2>/dev/null || true
i=0
while kill -0 "$PID" 2>/dev/null && [ "$i" -lt 60 ]; do
    sleep 0.1
    i=$((i + 1))
done
if kill -0 "$PID" 2>/dev/null; then
    echo "RuneProgress did not stop after 6s; sending SIGKILL (pid $PID)." >&2
    kill -KILL "$PID" 2>/dev/null || true
fi
rm -f "$PIDFILE"
echo "RuneProgress stopped (pid $PID)."
