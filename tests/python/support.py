"""Shared helpers for the Python test-suite (not collected as tests)."""

from __future__ import annotations

import json
import sys
import tempfile
from pathlib import Path
from typing import Any, Callable

ROOT = Path(__file__).resolve().parents[2]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from server.app import create_app  # noqa: E402
from server.config import Settings  # noqa: E402

TEST_KEY = "test-sync-key-0123456789abcdefghijklmnop"
AUTH_HEADERS = {"Content-Type": "application/json", "X-API-Key": TEST_KEY, "Host": "127.0.0.1:8765"}


class MutableClock:
    def __init__(self, start: str = "2026-12-22T12:00:00.000Z"):
        self.now = start

    def __call__(self) -> str:
        return self.now

    def advance(self, seconds: int) -> str:
        from datetime import datetime, timedelta, timezone

        current = datetime.fromisoformat(self.now.replace("Z", "+00:00"))
        self.now = (current + timedelta(seconds=seconds)).strftime("%Y-%m-%dT%H:%M:%S.") + f"{(current + timedelta(seconds=seconds)).microsecond // 1000:03d}Z"
        return self.now


class AppHarness:
    def __init__(
        self,
        *,
        seed: bool = True,
        clock: Callable[[], str] | None = None,
        price_fetcher: Callable[[str], Any] | None = None,
        icon_fetcher: Callable[[str], bytes] | None = None,
    ):
        self._tmp = tempfile.TemporaryDirectory()
        self.tmp_path = Path(self._tmp.name)
        self.settings = Settings(
            root_dir=ROOT,
            data_dir=self.tmp_path,
            sync_key_override=TEST_KEY,
            port=8765,
            plugin_jar=ROOT / "plugin" / "build" / "runeprogress.jar",
        )
        self.app = create_app(
            self.settings,
            seed=seed,
            clock=clock,
            refresh_prices=False,
            icon_fetcher=icon_fetcher,
            price_fetcher=price_fetcher,
        )

    def close(self) -> None:
        self.app.close()
        self._tmp.cleanup()

    def __enter__(self) -> "AppHarness":
        return self

    def __exit__(self, *exc: object) -> None:
        self.close()

    def get(self, path: str, *, client_ip: str = "127.0.0.1", headers: dict[str, str] | None = None) -> tuple[int, Any, Any]:
        response = self.app.api.handle("GET", path, headers or {"Host": "127.0.0.1:8765"}, client_ip=client_ip)
        return response.status, decode_json(response), response

    def post(self, path: str, payload: Any, *, headers: dict[str, str] | None = None, raw_body: bytes | None = None, client_ip: str = "127.0.0.1") -> tuple[int, Any, Any]:
        body = raw_body if raw_body is not None else json.dumps(payload).encode("utf-8")
        response = self.app.api.handle("POST", path, headers or AUTH_HEADERS, body, client_ip)
        return response.status, decode_json(response), response


def decode_json(response: Any) -> Any:
    content_type = response.header("Content-Type") or ""
    if "application/json" not in content_type:
        return None
    try:
        return json.loads(response.body.decode("utf-8"))
    except ValueError:
        return None


def load_seed(name: str) -> dict[str, Any]:
    return json.loads((ROOT / "server" / "seed" / name).read_text(encoding="utf-8"))


def plugin_payload_from_seed(snapshot: dict[str, Any], *, username: str | None = None) -> dict[str, Any]:
    """Convert a RuneProfile-shaped seed snapshot into our plugin's sync payload shape."""
    return {
        "username": username or snapshot["username"],
        "accountType": snapshot["accountType"]["id"] if isinstance(snapshot.get("accountType"), dict) else 0,
        "clientVersion": "test-harness",
        "skills": {skill["name"]: skill["xp"] for skill in snapshot["skills"]},
        "quests": {str(quest["id"]): quest["state"] for quest in snapshot.get("quests", [])},
        "achievementDiaryTiers": [
            {"areaId": d["areaId"], "tierIndex": d["tierIndex"], "completedCount": d["completedCount"]}
            for d in snapshot.get("achievementDiaryTiers", [])
        ],
        "combatAchievementVarps": snapshot.get("combatAchievementVarps") or {},
        "items": {},
        "eventSource": "test-harness",
    }
