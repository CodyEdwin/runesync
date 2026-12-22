"""Application settings and the generated local sync key.

All runtime state lives under ``data/`` and is never committed. The sync key is
created on first start, written with owner-only permissions and can be
overridden with ``RUNEPROGRESS_SYNC_KEY`` for testing/automation.
"""

from __future__ import annotations

import json
import os
import secrets
import tempfile
import threading
from dataclasses import dataclass
from pathlib import Path

DEFAULT_HOST = "127.0.0.1"
DEFAULT_PORT = 8765


@dataclass(frozen=True)
class Settings:
    root_dir: Path
    host: str = DEFAULT_HOST
    port: int = DEFAULT_PORT
    data_dir: Path | None = None
    sync_key_override: str | None = None
    plugin_jar: Path | None = None

    @property
    def web_dir(self) -> Path:
        return self.root_dir / "web"

    @property
    def resolved_data_dir(self) -> Path:
        return self.data_dir or (self.root_dir / "data")

    @property
    def db_path(self) -> Path:
        return self.resolved_data_dir / "runeprogress.db"

    @property
    def config_path(self) -> Path:
        return self.resolved_data_dir / "config.json"

    @property
    def resolved_plugin_jar(self) -> Path:
        if self.plugin_jar:
            return self.plugin_jar
        built = self.root_dir / "plugin" / "build" / "runeprogress.jar"
        if built.is_file():
            return built
        # Fresh clones carry the released jar snapshot in plugin/dist/.
        return self.root_dir / "plugin" / "dist" / "runeprogress.jar"

    @property
    def is_loopback(self) -> bool:
        return self.host in ("127.0.0.1", "localhost", "::1")

    @classmethod
    def from_env(cls) -> "Settings":
        root = Path(__file__).resolve().parent.parent
        data_dir = os.environ.get("RUNEPROGRESS_DATA_DIR")
        plugin_jar = os.environ.get("RUNEPROGRESS_PLUGIN_JAR")
        host = os.environ.get("RUNEPROGRESS_HOST", DEFAULT_HOST)
        port = int(os.environ.get("RUNEPROGRESS_PORT", str(DEFAULT_PORT)))
        if not (1 <= port <= 65535):
            raise ValueError("RUNEPROGRESS_PORT must be between 1 and 65535")
        if host not in ("127.0.0.1", "localhost", "::1", "0.0.0.0"):
            raise ValueError("RUNEPROGRESS_HOST must be 127.0.0.1, localhost, ::1 or 0.0.0.0")
        return cls(
            root_dir=root,
            host=host,
            port=port,
            data_dir=Path(data_dir).expanduser() if data_dir else None,
            sync_key_override=os.environ.get("RUNEPROGRESS_SYNC_KEY") or None,
            plugin_jar=Path(plugin_jar).expanduser() if plugin_jar else None,
        )


class ConfigStore:
    """Loads or creates ``data/config.json`` and hands out the sync key."""

    def __init__(self, settings: Settings):
        self._settings = settings
        self._lock = threading.Lock()
        self._key: str | None = None

    def sync_key(self) -> str:
        with self._lock:
            if self._key is not None:
                return self._key
            if self._settings.sync_key_override:
                self._key = self._settings.sync_key_override
                return self._key

            path = self._settings.config_path
            path.parent.mkdir(parents=True, exist_ok=True)
            data: dict[str, object] = {}
            if path.exists():
                try:
                    loaded = json.loads(path.read_text(encoding="utf-8"))
                    if isinstance(loaded, dict):
                        data = loaded
                except (OSError, ValueError):
                    data = {}
            key = data.get("syncKey")
            if not isinstance(key, str) or len(key) < 24:
                key = secrets.token_urlsafe(32)
                data["syncKey"] = key
                data.setdefault("createdAt", _utc_now())
                self._write_atomic(path, data)
            else:
                try:
                    os.chmod(path, 0o600)
                except OSError:
                    pass
            self._key = key
            return key

    @staticmethod
    def _write_atomic(path: Path, data: dict[str, object]) -> None:
        fd, tmp_name = tempfile.mkstemp(prefix=".config-", suffix=".json", dir=str(path.parent))
        try:
            os.fchmod(fd, 0o600)
            with os.fdopen(fd, "w", encoding="utf-8") as handle:
                json.dump(data, handle, indent=2)
                handle.write("\n")
            os.replace(tmp_name, path)
        finally:
            if os.path.exists(tmp_name):
                os.unlink(tmp_name)


def _utc_now() -> str:
    from .util import utc_now

    return utc_now()
