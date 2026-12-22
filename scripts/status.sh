#!/bin/sh
# Show whether the local RuneProgress server is running and healthy.
set -eu
HERE="$(cd "$(dirname "$0")/.." && pwd)"
DATA_DIR="${RUNEPROGRESS_DATA_DIR:-$HERE/data}"
HOST="${RUNEPROGRESS_HOST:-127.0.0.1}"
PORT="${RUNEPROGRESS_PORT:-8765}"
PIDFILE="$DATA_DIR/runeprogress.pid"
if [ -f "$PIDFILE" ]; then
    PID="$(cat "$PIDFILE" 2>/dev/null || true)"
    if [ -n "$PID" ] && kill -0 "$PID" 2>/dev/null; then
        echo "Process: running (pid $PID)"
    else
        echo "Process: not running (stale pid file)"
        exit 1
    fi
else
    echo "Process: not running"
    exit 1
fi
python3 - "$HOST" "$PORT" <<'PY'
import json, sys, urllib.request
host, port = sys.argv[1], sys.argv[2]
probe = "127.0.0.1" if host in ("0.0.0.0", "::1") else host
try:
    with urllib.request.urlopen(f"http://{probe}:{port}/api/health", timeout=2) as r:
        data = json.load(r)
    print(f"Health:  {data.get('status')} · v{data.get('version')} · {data.get('profiles')} profile(s) · database {data.get('database')}")
    print(f"Site:    http://{host}:{port}")
    print(f"Profile: http://{host}:{port}/Bakerisbeter")
except Exception as exc:
    print(f"Health:  unreachable ({exc})")
    sys.exit(1)
PY
