"""Grand Exchange pricing with an offline-first cache.

A compact price snapshot is bundled in ``server/seed/prices.json`` so bank and
loot values work without internet access. When online, prices are refreshed
from the OSRS Wiki Real-time Prices API at most every 15 minutes and cached in
``data/prices.json``. Item names for untradeable items come from the RuneProfile
item catalog bundled into that snapshot.
"""

from __future__ import annotations

import json
import logging
import os
import tempfile
import threading
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any, Callable, Mapping

from .util import utc_now

LOGGER = logging.getLogger("runeprogress.prices")
LATEST_URL = "https://prices.runescape.wiki/api/v1/osrs/latest"
MAPPING_URL = "https://prices.runescape.wiki/api/v1/osrs/mapping"
USER_AGENT = "RuneProgress/1.0 (local OSRS progress tracker; personal use)"
REFRESH_TTL_SECONDS = 15 * 60
COINS_ID = 995

Fetcher = Callable[[str], Any]


def _default_fetch_json(url: str) -> Any:
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": "application/json"})
    with urllib.request.urlopen(request, timeout=12) as response:
        if response.status != 200:
            raise OSError(f"HTTP {response.status}")
        raw = response.read(4_000_000)
    data = json.loads(raw.decode("utf-8"))
    if not isinstance(data, (dict, list)):
        raise ValueError("unexpected price payload")
    return data


def build_price_items(mapping_payload: Any, latest_payload: Any, existing_names: dict[str, dict[str, Any]] | None = None) -> dict[str, dict[str, Any]]:
    """Merge the wiki mapping + latest endpoints into compact ``{id: {n,p,a}}`` entries."""
    items: dict[str, dict[str, Any]] = {}
    if existing_names:
        for item_id, entry in existing_names.items():
            items[str(item_id)] = {"n": entry.get("n", f"Item #{item_id}"), "p": int(entry.get("p", 0) or 0), "a": int(entry.get("a", 0) or 0)}
    latest = (latest_payload or {}).get("data") if isinstance(latest_payload, dict) else {}
    if not isinstance(latest, dict):
        latest = {}
    if isinstance(mapping_payload, list):
        for entry in mapping_payload:
            if not isinstance(entry, dict):
                continue
            try:
                item_id = int(entry.get("id", 0))
            except (TypeError, ValueError):
                continue
            if item_id <= 0 or not entry.get("name"):
                continue
            key = str(item_id)
            prior = existing_names.get(key) if isinstance(existing_names, Mapping) else None
            quote = latest.get(key) or {}
            high = int(quote.get("high") or 0) if isinstance(quote, dict) else 0
            low = int(quote.get("low") or 0) if isinstance(quote, dict) else 0
            prior_price = int(prior.get("p", 0) or 0) if isinstance(prior, Mapping) else 0
            if item_id == COINS_ID:
                price = 1
            elif high > 0:
                price = high
            elif low > 0:
                price = low
            else:
                # The latest endpoint omits quotes for illiquid or recently
                # untraded items; keep the previously known price rather than
                # zeroing it out.
                price = max(0, prior_price)
            alch = int(entry.get("highalch") or 0)
            if alch <= 0 and isinstance(prior, Mapping):
                alch = max(0, int(prior.get("a", 0) or 0))
            items[key] = {
                "n": str(entry["name"]),
                "p": int(price),
                "a": int(alch),
            }
    items[str(COINS_ID)] = {"n": "Coins", "p": 1, "a": 1}
    return items


class PriceService:
    def __init__(
        self,
        *,
        seed_path: Path,
        cache_path: Path,
        fetch_json: Fetcher | None = None,
        clock: Callable[[], str] = utc_now,
        now_epoch: Callable[[], float] = time.time,
        ttl_seconds: int = REFRESH_TTL_SECONDS,
    ):
        self.seed_path = Path(seed_path)
        self.cache_path = Path(cache_path)
        self._fetch_json = fetch_json or _default_fetch_json
        self._clock = clock
        self._now_epoch = now_epoch
        self._ttl = ttl_seconds
        self._lock = threading.RLock()
        self._items: dict[str, dict[str, Any]] = {}
        self._source = "OSRS Wiki Real-time Prices API (prices.runescape.wiki)"
        self._fetched_at = ""
        self._fetched_epoch = 0.0
        self._refreshing = False
        self._last_error: str | None = None
        self._thread: threading.Thread | None = None
        self._load()

    # --------------------------------------------------------------- loading
    def _load(self) -> None:
        seed = self._read_price_file(self.seed_path)
        cache = self._read_price_file(self.cache_path) if self.cache_path.exists() else None
        chosen = cache if cache and int(cache.get("fetchedEpoch") or 0) >= int((seed or {}).get("fetchedEpoch") or 0) else seed
        if chosen is None:
            LOGGER.warning("No price data available at %s or %s", self.seed_path, self.cache_path)
            chosen = {"source": self._source, "fetchedAt": self._clock(), "items": {}}
        self._apply(chosen)

    @staticmethod
    def _read_price_file(path: Path) -> dict[str, Any] | None:
        try:
            data = json.loads(Path(path).read_text(encoding="utf-8"))
        except (OSError, ValueError):
            return None
        if not isinstance(data, dict) or not isinstance(data.get("items"), dict):
            return None
        return data

    def _apply(self, data: dict[str, Any]) -> None:
        raw_items = data.get("items", {})
        items: dict[str, dict[str, Any]] = {}
        for key, value in raw_items.items():
            if not isinstance(value, dict):
                continue
            items[str(key)] = {
                "n": str(value.get("n") or value.get("name") or f"Item #{key}"),
                "p": max(0, int(value.get("p") or value.get("price") or 0)),
                "a": max(0, int(value.get("a") or value.get("alch") or 0)),
            }
        fetched_epoch = int(data.get("fetchedEpoch") or 0)
        if not fetched_epoch and isinstance(data.get("fetchedAt"), str):
            try:
                from datetime import datetime

                fetched_epoch = int(datetime.fromisoformat(data["fetchedAt"].replace("Z", "+00:00")).timestamp())
            except ValueError:
                fetched_epoch = 0
        with self._lock:
            self._items = items
            self._source = str(data.get("source") or self._source)
            self._fetched_at = str(data.get("fetchedAt") or self._clock())
            self._fetched_epoch = fetched_epoch

    # -------------------------------------------------------------- querying
    def entry(self, item_id: int) -> dict[str, Any] | None:
        with self._lock:
            return self._items.get(str(int(item_id)))

    def name(self, item_id: int, fallback: str | None = None) -> str:
        entry = self.entry(item_id)
        if entry and entry.get("n"):
            return entry["n"]
        return fallback or f"Item #{item_id}"

    def price(self, item_id: int, fallback: int = 0) -> int:
        item_id = int(item_id)
        if item_id == COINS_ID:
            return 1
        entry = self.entry(item_id)
        if entry and int(entry.get("p", 0)) > 0:
            return int(entry["p"])
        return max(0, int(fallback or 0))

    def alch(self, item_id: int, fallback: int = 0) -> int:
        item_id = int(item_id)
        if item_id == COINS_ID:
            return 1
        entry = self.entry(item_id)
        if entry and int(entry.get("a", 0)) > 0:
            return int(entry["a"])
        return max(0, int(fallback or 0))

    def is_stale(self) -> bool:
        with self._lock:
            return not self._fetched_at or (self._now_epoch() - self._fetched_epoch) > self._ttl

    def status(self) -> dict[str, Any]:
        with self._lock:
            return {
                "source": self._source,
                "updatedAt": self._fetched_at,
                "itemCount": len(self._items),
                "stale": not self._fetched_at or (self._now_epoch() - self._fetched_epoch) > self._ttl,
                "refreshing": self._refreshing,
                "lastError": self._last_error,
            }

    # -------------------------------------------------------------- refreshing
    def refresh(self, force: bool = False) -> bool:
        """Synchronously refresh prices. Returns True when fresh data replaced the cache."""
        with self._lock:
            if self._refreshing:
                return False
            if not force and not self.is_stale():
                return False
            self._refreshing = True
        try:
            mapping_payload = self._fetch_json(MAPPING_URL)
            latest_payload = self._fetch_json(LATEST_URL)
            latest_data = latest_payload.get("data") if isinstance(latest_payload, dict) else None
            if not isinstance(mapping_payload, list) or not mapping_payload or not isinstance(latest_data, dict) or not latest_data:
                # An empty/partial-success response (e.g. proxy error page or
                # {"data": {}}) must not wipe the working price cache.
                raise ValueError("price API returned an empty payload")
            with self._lock:
                names = {
                    key: {"n": entry["n"], "p": entry["p"], "a": entry["a"]}
                    for key, entry in self._items.items()
                }
            # Keep previous prices for items missing from a partial mapping response
            # (mapping usually has every tradeable item, but this also keeps tests
            # and unusual API responses consistent).
            items = build_price_items(mapping_payload, latest_payload, names)
            now_epoch = int(self._now_epoch())
            data = {
                "source": self._source,
                "fetchedAt": self._clock(),
                "fetchedEpoch": now_epoch,
                "items": items,
            }
            with self._lock:
                self._apply(data)
                self._last_error = None
            self._write_cache(data)
            LOGGER.info("Refreshed %d item prices from OSRS Wiki", len(items))
            return True
        except Exception as exc:  # noqa: BLE001 - network failures must never break the app
            with self._lock:
                self._last_error = f"{type(exc).__name__}: {exc}"[:200]
            LOGGER.warning("Price refresh failed, keeping cached prices: %s", self._last_error)
            return False
        finally:
            with self._lock:
                self._refreshing = False

    def refresh_async(self, force: bool = False) -> bool:
        """Start a background refresh if prices are stale. Returns True if a thread was started."""
        with self._lock:
            if self._refreshing:
                return False
            if not force and not self.is_stale():
                return False
            if self._thread is not None and self._thread.is_alive():
                return False
            self._thread = threading.Thread(target=self.refresh, kwargs={"force": force}, name="price-refresh", daemon=True)
            self._thread.start()
            return True

    def _write_cache(self, data: dict[str, Any]) -> None:
        try:
            self.cache_path.parent.mkdir(parents=True, exist_ok=True)
            fd, tmp_name = tempfile.mkstemp(prefix=".prices-", suffix=".json", dir=str(self.cache_path.parent))
            try:
                with os.fdopen(fd, "w", encoding="utf-8") as handle:
                    json.dump(data, handle, separators=(",", ":"))
                os.replace(tmp_name, self.cache_path)
            finally:
                if os.path.exists(tmp_name):
                    os.unlink(tmp_name)
        except OSError as exc:
            LOGGER.warning("Could not write price cache: %s", exc)
