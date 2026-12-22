#!/usr/bin/env python3
"""Start the RuneProgress local web app.

Examples:
    python3 run.py                       # http://127.0.0.1:8765
    python3 run.py --port 9000 --no-seed
    RUNEPROGRESS_HOST=0.0.0.0 python3 run.py   # also reachable on the LAN
"""

from __future__ import annotations

import argparse
import logging
import os
import signal
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from server.app import create_app  # noqa: E402
from server.config import Settings  # noqa: E402
from server.http import make_server  # noqa: E402


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="RuneProgress local server")
    parser.add_argument("--host", help="bind address (default 127.0.0.1)")
    parser.add_argument("--port", type=int, help="port (default 8765)")
    parser.add_argument("--data-dir", type=Path, help="runtime data directory (default ./data)")
    parser.add_argument("--plugin-jar", type=Path, help="path to the built RuneLite plugin jar")
    parser.add_argument("--no-seed", action="store_true", help="do not import the bundled seed profiles")
    parser.add_argument("--log-level", default="INFO", choices=["DEBUG", "INFO", "WARNING", "ERROR"])
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    logging.basicConfig(
        level=getattr(logging, args.log_level),
        format="%(asctime)s %(levelname)-7s %(name)s: %(message)s",
        datefmt="%Y-%m-%d %H:%M:%S",
    )
    base = Settings.from_env()
    host = args.host or base.host
    if host not in ("127.0.0.1", "localhost", "::1", "0.0.0.0"):
        print("RUNEPROGRESS_HOST/--host must be 127.0.0.1, localhost, ::1 or 0.0.0.0", file=sys.stderr)
        return 2
    if args.port is not None and not (1 <= args.port <= 65535):
        print("--port must be between 1 and 65535", file=sys.stderr)
        return 2
    settings = Settings(
        root_dir=base.root_dir,
        host=host,
        port=args.port or base.port,
        data_dir=args.data_dir or base.data_dir,
        sync_key_override=base.sync_key_override,
        plugin_jar=args.plugin_jar or base.plugin_jar,
    )
    refresh_prices = os.environ.get("RUNEPROGRESS_PRICE_REFRESH", "1").strip().lower() not in ("0", "false", "off", "no")
    app = create_app(settings, seed=not args.no_seed, refresh_prices=refresh_prices)
    server = make_server(app)
    logger = logging.getLogger("runeprogress")
    logger.info("RuneProgress v%s listening on http://%s:%s", app.version, settings.host, settings.port)
    logger.info("Data directory: %s", settings.resolved_data_dir)
    if not settings.is_loopback:
        logger.warning("Bound to %s: other devices on your network can open the site. The sync key stays hidden from non-loopback clients.", settings.host)

    def _shutdown(signum: int, _frame: object) -> None:
        logger.info("Received signal %s, shutting down", signum)
        raise KeyboardInterrupt

    signal.signal(signal.SIGTERM, _shutdown)
    try:
        server.serve_forever(poll_interval=0.25)
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
        app.close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
