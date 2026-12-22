#!/bin/sh
# Run the automated test suites.
#   ./scripts/test.sh            Python + JavaScript + Java plugin-logic tests
#   ./scripts/test.sh e2e        also run Playwright browser tests
# Node 20+ (with project dev dependencies installed) is needed for JS/E2E tests.
set -eu
HERE="$(cd "$(dirname "$0")/.." && pwd)"
cd "$HERE"
MODE="${1:-all}"
NODE_BIN="${NODE:-node}"

echo "== Plugin build + Java logic tests =="
sh plugin/test.sh

echo "== Python tests =="
python3 -m unittest discover -s tests/python -p 'test_*.py' -v

if command -v "$NODE_BIN" >/dev/null 2>&1; then
    echo "== JavaScript unit tests =="
    "$NODE_BIN" --test tests/js/
else
    echo "== JavaScript unit tests skipped (Node not found; set NODE=/path/to/node) =="
fi

if [ "$MODE" = "e2e" ]; then
    if command -v "$NODE_BIN" >/dev/null 2>&1; then
        echo "== Playwright E2E tests =="
        "$NODE_BIN" tests/e2e/run.mjs
    else
        echo "E2E tests need Node (set NODE=/path/to/node)" >&2
        exit 1
    fi
fi

echo "All selected test suites passed."
