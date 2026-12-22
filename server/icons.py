"""On-demand item icon store for items outside the bundled collection-log atlas.

Icons are looked up in this order:
1. ``data/item-icons/<id>.png`` (runtime cache)
2. ``server/seed/icons/<id>.png`` (icons bundled for the Demo profile)
3. RuneProfile's public item icon CDN, cached to disk after a successful fetch

The browser only ever talks to the local server, and once fetched an icon works
offline. Unknown/failed icons return ``None`` so the API can serve a 404 and the
frontend can show a neutral placeholder.
"""

from __future__ import annotations

import logging
import os
import tempfile
import threading
import urllib.error
import urllib.request
from pathlib import Path
from typing import Callable

LOGGER = logging.getLogger("runeprogress.icons")
CDN_URL = "https://cdn.runeprofile.com/item/{item_id}.png"
USER_AGENT = "RuneProgress/1.0 (local OSRS progress tracker; personal use)"
PNG_MAGIC = b"\x89PNG\r\n\x1a\n"
MAX_ICON_BYTES = 200_000
MAX_ITEM_ID = 10_000_000

Fetcher = Callable[[str], bytes]


def _default_fetch(url: str) -> bytes:
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": "image/png"})
    with urllib.request.urlopen(request, timeout=8) as response:
        if response.status != 200:
            raise OSError(f"HTTP {response.status}")
        content_type = response.headers.get("Content-Type", "")
        if "image" not in content_type.lower():
            raise OSError(f"unexpected content type {content_type!r}")
        data = response.read(MAX_ICON_BYTES + 1)
    if len(data) > MAX_ICON_BYTES or not data.startswith(PNG_MAGIC):
        raise OSError("invalid icon payload")
    return data


class ItemIconStore:
    def __init__(self, *, cache_dir: Path, seed_dir: Path, fetcher: Fetcher | None = None, allow_network: bool = True):
        self.cache_dir = Path(cache_dir)
        self.seed_dir = Path(seed_dir)
        self._fetcher = fetcher or _default_fetch
        self._allow_network = allow_network
        self._lock = threading.Lock()
        self._inflight: dict[int, threading.Event] = {}

    def _valid_id(self, item_id: int) -> bool:
        return isinstance(item_id, int) and 1 <= item_id <= MAX_ITEM_ID

    def get_icon(self, item_id: int) -> bytes | None:
        if not self._valid_id(item_id):
            return None
        cache_path = self.cache_dir / f"{item_id}.png"
        seed_path = self.seed_dir / f"{item_id}.png"
        data = self._read(cache_path) or self._read(seed_path)
        if data:
            return data
        if not self._allow_network:
            return None
        # Collapse concurrent requests for the same icon into one fetch.
        with self._lock:
            existing = self._inflight.get(item_id)
            if existing is None:
                event = threading.Event()
                self._inflight[item_id] = event
                owner = True
            else:
                event = existing
                owner = False
        if not owner:
            event.wait(timeout=10)
            return self._read(cache_path)
        try:
            try:
                fetched = self._fetcher(CDN_URL.format(item_id=item_id))
                if not fetched or len(fetched) > MAX_ICON_BYTES or not fetched.startswith(PNG_MAGIC):
                    return None
                self._write(cache_path, fetched)
                return fetched
            except (OSError, urllib.error.URLError, ValueError) as exc:
                LOGGER.debug("Could not fetch icon for item %s: %s", item_id, exc)
                return None
        finally:
            with self._lock:
                self._inflight.pop(item_id, None)
            event.set()

    @staticmethod
    def _read(path: Path) -> bytes | None:
        try:
            data = path.read_bytes()
        except OSError:
            return None
        if not data.startswith(PNG_MAGIC):
            return None
        return data

    def _write(self, path: Path, data: bytes) -> None:
        try:
            path.parent.mkdir(parents=True, exist_ok=True)
            fd, tmp_name = tempfile.mkstemp(prefix=".icon-", suffix=".png", dir=str(path.parent))
            try:
                with os.fdopen(fd, "wb") as handle:
                    handle.write(data)
                os.replace(tmp_name, path)
            finally:
                if os.path.exists(tmp_name):
                    os.unlink(tmp_name)
        except OSError as exc:
            LOGGER.debug("Could not cache icon %s: %s", path, exc)
