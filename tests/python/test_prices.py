"""Offline-first GE prices and the item icon cache."""

from __future__ import annotations

import json
import tempfile
import time
import unittest
from pathlib import Path

from server.icons import ItemIconStore
from server.prices import PriceService, build_price_items
from support import ROOT

PNG = b"\x89PNG\r\n\x1a\n" + b"\x00" * 64


class PriceServiceTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.cache_path = Path(self.tmp.name) / "prices.json"
        self.seed_path = ROOT / "server" / "seed" / "prices.json"

    def tearDown(self):
        self.tmp.cleanup()

    def test_bundled_seed_has_prices_names_and_coins(self):
        svc = PriceService(seed_path=self.seed_path, cache_path=self.cache_path, now_epoch=lambda: 0)
        status = svc.status()
        self.assertEqual(status["itemCount"], 6494)
        self.assertFalse(status["stale"])
        self.assertEqual(svc.price(995), 1)
        self.assertEqual(svc.alch(995), 1)
        self.assertGreater(svc.price(4151), 100_000)
        self.assertEqual(svc.name(4151), "Abyssal whip")
        self.assertEqual(svc.alch(4151), 72000)
        self.assertEqual(svc.name(6570), "Fire cape")  # untradeable: name known, GE price 0
        self.assertEqual(svc.price(6570), 0)
        self.assertEqual(svc.name(999999), "Item #999999")
        self.assertEqual(svc.price(4151, fallback=123), svc.price(4151))  # real price beats fallback
        self.assertEqual(svc.price(6570, fallback=123), 123)  # fallback used when no GE price
        self.assertEqual(svc.alch(6570, fallback=1000), 1000)

    def test_build_price_items_merges_mapping_and_latest(self):
        mapping = [
            {"id": 4151, "name": "Abyssal whip", "highalch": 72000},
            {"id": 2, "name": "Cannonball", "highalch": 3},
            {"id": 995, "name": "Coins", "highalch": 0},
        ]
        latest = {"data": {"4151": {"high": 700000, "low": 690000}, "2": {"high": None, "low": 220}, "995": {"high": None, "low": None}}}
        items = build_price_items(mapping, latest)
        self.assertEqual(items["4151"], {"n": "Abyssal whip", "p": 700000, "a": 72000})
        self.assertEqual(items["2"]["p"], 220)
        self.assertEqual(items["995"]["p"], 1)
        # Existing names survive when the mapping omits untradeables.
        merged = build_price_items(mapping, latest, {"6570": {"n": "Fire cape", "p": 0, "a": 0}})
        self.assertEqual(merged["6570"]["n"], "Fire cape")

        # Items present in mapping but missing/empty in /latest keep their prior price and alch.
        prior = {
            "4151": {"n": "Abyssal whip", "p": 650000, "a": 72000},
            "2": {"n": "Cannonball", "p": 250, "a": 3},
        }
        partial_latest = {"data": {"4151": {"high": None, "low": None}, "995": {"high": None, "low": None}}}
        kept = build_price_items(mapping, partial_latest, prior)
        self.assertEqual(kept["4151"]["p"], 650000)
        self.assertEqual(kept["4151"]["a"], 72000)
        self.assertEqual(kept["2"]["p"], 250)
        self.assertEqual(kept["2"]["a"], 3)
        self.assertEqual(kept["995"]["p"], 1)
        # Without prior data the price legitimately stays 0; low still beats nothing.
        fresh = build_price_items(mapping, {"data": {"2": {"high": None, "low": 260}}})
        self.assertEqual(fresh["2"]["p"], 260)
        self.assertEqual(fresh["4151"]["p"], 0)

    def test_refresh_rejects_empty_payloads_and_keeps_cache(self):
        seed_price = PriceService(seed_path=self.seed_path, cache_path=self.cache_path, now_epoch=lambda: 0).price(4151)
        self.assertGreater(seed_price, 100_000)

        def empty_latest(url):
            if "mapping" in url:
                return [{"id": 4151, "name": "Abyssal whip", "highalch": 72000}]
            return {"data": {}}

        svc = PriceService(seed_path=self.seed_path, cache_path=self.cache_path, fetch_json=empty_latest, now_epoch=lambda: time.time() + 3600)
        self.assertFalse(svc.refresh(force=True))
        self.assertEqual(svc.price(4151), seed_price)
        self.assertTrue(svc.name(4151))
        self.assertIn("empty", svc.status()["lastError"].lower())
        self.assertFalse(self.cache_path.exists())

        def empty_mapping(url):
            if "mapping" in url:
                return []
            return {"data": {"4151": {"high": 1, "low": 1}}}

        svc2 = PriceService(seed_path=self.seed_path, cache_path=self.cache_path, fetch_json=empty_mapping, now_epoch=lambda: time.time() + 3600)
        self.assertFalse(svc2.refresh(force=True))
        self.assertEqual(svc2.price(4151), seed_price)

    def test_refresh_updates_prices_writes_cache_and_handles_failure(self):
        calls = []

        def fake_fetch(url):
            calls.append(url)
            if "mapping" in url:
                return [{"id": 4151, "name": "Abyssal whip", "highalch": 72000}, {"id": 995, "name": "Coins"}]
            return {"data": {"4151": {"high": 1234567, "low": 1200000}}}

        epoch = {"now": time.time() + 3600}
        svc = PriceService(seed_path=self.seed_path, cache_path=self.cache_path, fetch_json=fake_fetch, now_epoch=lambda: epoch["now"], ttl_seconds=60)
        self.assertTrue(svc.refresh(force=True))
        self.assertEqual(len(calls), 2)
        self.assertEqual(svc.price(4151), 1_234_567)
        self.assertEqual(svc.name(4151), "Abyssal whip")
        self.assertEqual(svc.status()["itemCount"], 6494)  # existing catalog entries kept, prices updated
        self.assertTrue(self.cache_path.is_file())
        cached = json.loads(self.cache_path.read_text())
        self.assertEqual(cached["items"]["4151"]["p"], 1_234_567)

        # Fresh cache: refresh() is a no-op unless forced.
        calls.clear()
        self.assertFalse(svc.refresh(force=False))
        self.assertEqual(calls, [])

        # A new service instance picks up the newer cache file.
        svc2 = PriceService(seed_path=self.seed_path, cache_path=self.cache_path, fetch_json=fake_fetch, now_epoch=lambda: epoch["now"])
        self.assertEqual(svc2.price(4151), 1_234_567)

        # Stale cache triggers refresh; failure keeps previous values.
        epoch["now"] += 100
        self.assertTrue(svc.is_stale())

        def failing_fetch(url):
            raise OSError("offline")

        svc_bad = PriceService(seed_path=self.seed_path, cache_path=self.cache_path, fetch_json=failing_fetch, now_epoch=lambda: epoch["now"], ttl_seconds=60)
        self.assertFalse(svc_bad.refresh(force=True))
        self.assertEqual(svc_bad.price(4151), 1_234_567)
        self.assertIn("offline", svc_bad.status()["lastError"])
        self.assertTrue(svc_bad.is_stale())

    def test_seed_used_when_cache_missing_or_invalid(self):
        self.cache_path.write_text("{broken json")
        svc = PriceService(seed_path=self.seed_path, cache_path=self.cache_path, now_epoch=lambda: 0)
        self.assertGreater(svc.price(4151), 100_000)


class ItemIconStoreTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.cache_dir = Path(self.tmp.name) / "icons"
        self.seed_dir = ROOT / "server" / "seed" / "icons"

    def tearDown(self):
        self.tmp.cleanup()

    def test_bundled_seed_icon_is_served_without_network(self):
        fetched = []

        def fetcher(url):
            fetched.append(url)
            raise AssertionError("network should not be used for seeded icons")

        store = ItemIconStore(cache_dir=self.cache_dir, seed_dir=self.seed_dir, fetcher=fetcher)
        data = store.get_icon(22486)  # Scythe of Vitur seeded for Demo equipment
        self.assertIsNotNone(data)
        self.assertTrue(data.startswith(b"\x89PNG"))
        self.assertEqual(fetched, [])

    def test_fetches_and_caches_missing_icon_then_uses_cache(self):
        fetched = []

        def fetcher(url):
            fetched.append(url)
            return PNG

        store = ItemIconStore(cache_dir=self.cache_dir, seed_dir=self.seed_dir, fetcher=fetcher)
        data = store.get_icon(123456)
        self.assertEqual(data, PNG)
        self.assertEqual(fetched, ["https://cdn.runeprofile.com/item/123456.png"])
        self.assertTrue((self.cache_dir / "123456.png").is_file())
        self.assertEqual(store.get_icon(123456), PNG)
        self.assertEqual(len(fetched), 1)

    def test_failure_returns_none_and_bad_payloads_are_rejected(self):
        def bad_payload(url):
            return b"<html>nope</html>"

        store = ItemIconStore(cache_dir=self.cache_dir, seed_dir=self.seed_dir, fetcher=bad_payload)
        self.assertIsNone(store.get_icon(987654))

        def offline(url):
            raise OSError("offline")

        store2 = ItemIconStore(cache_dir=self.cache_dir, seed_dir=self.seed_dir, fetcher=offline)
        self.assertIsNone(store2.get_icon(987655))
        self.assertIsNone(store2.get_icon(0))
        self.assertIsNone(store2.get_icon(-5))
        self.assertIsNone(store2.get_icon(10_000_001))

    def test_network_can_be_disabled(self):
        store = ItemIconStore(cache_dir=self.cache_dir, seed_dir=self.seed_dir, fetcher=lambda url: (_ for _ in ()).throw(AssertionError("no network")), allow_network=False)
        self.assertIsNone(store.get_icon(555555))


if __name__ == "__main__":
    unittest.main()
