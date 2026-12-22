#!/bin/sh
# Start RuneProgress in the background and wait until it answers /api/health.
set -eu
HERE="$(cd "$(dirname "$0")/.." && pwd)"
DATA_DIR="${RUNEPROGRESS_DATA_DIR:-$HERE/data}"
HOST="${RUNEPROGRESS_HOST:-127.0.0.1}"
PORT="${RUNEPROGRESS_PORT:-8765}"
PIDFILE="$DATA_DIR/runeprogress.pid"
LOGFILE="$DATA_DIR/server.log"
mkdir -p "$DATA_DIR"

if [ -f "$PIDFILE" ]; then
    OLD_PID="$(cat "$PIDFILE" 2>/dev/null || true)"
    if [ -n "$OLD_PID" ] && kill -0 "$OLD_PID" 2>/dev/null; then
        echo "RuneProgress is already running (pid $OLD_PID) on http://$HOST:$PORT"
        exit 0
    fi
    rm -f "$PIDFILE"
fi

RUNEPROGRESS_PORT="$PORT" RUNEPROGRESS_HOST="$HOST" setsid nohup python3 "$HERE/run.py" "$@" > "$LOGFILE" 2>&1 < /dev/null &
PID=$!
echo "$PID" > "$PIDFILE"

python3 - "$HOST" "$PORT" "$PID" <<'PY'
import json, os, sys, time, urllib.request
host, port, pid = sys.argv[1], sys.argv[2], int(sys.argv[3])
probe_host = "127.0.0.1" if host in ("0.0.0.0", "::1") else host
url = f"http://{probe_host}:{port}/api/health"
for _ in range(80):
    try:
        os.kill(pid, 0)
    except OSError:
        print("RuneProgress exited during startup.", file=sys.stderr)
        sys.exit(1)
    try:
        with urllib.request.urlopen(url, timeout=1) as response:
            data = json.load(response)
            print(f"RuneProgress {data.get('version', '')} is running (pid {pid}) on http://{host}:{port}")
            sys.exit(0)
    except Exception:
        time.sleep(0.15)
print("RuneProgress did not become healthy in time.", file=sys.stderr)
sys.exit(1)
PY
CODE=$?
if [ "$CODE" -ne 0 ]; then
    echo "--- last log lines ---" >&2
    tail -n 20 "$LOGFILE" >&2 || true
    exit "$CODE"
fi
