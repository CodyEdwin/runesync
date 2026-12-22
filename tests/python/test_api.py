"""End-to-end HTTP tests against a real threaded server instance."""

from __future__ import annotations

import http.client
import json
import logging
import threading
import unittest
from urllib.parse import quote

from server.http import make_server
from support import AUTH_HEADERS, TEST_KEY, AppHarness

FAKE_PNG = b"\x89PNG\r\n\x1a\n" + b"\x00" * 128


class ApiHttpTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        logging.getLogger("runeprogress.http").setLevel(logging.ERROR)
        logging.getLogger("runeprogress.prices").setLevel(logging.CRITICAL)
        cls.price_calls = []

        def price_fetcher(url):
            cls.price_calls.append(url)
            if "mapping" in url:
                return [{"id": 4151, "name": "Abyssal whip", "highalch": 72000}, {"id": 995, "name": "Coins"}]
            return {"data": {"4151": {"high": 777777, "low": 770000}}}

        cls.harness = AppHarness(seed=True, icon_fetcher=lambda url: FAKE_PNG, price_fetcher=price_fetcher)
        cls.server = make_server(cls.harness.app, host="127.0.0.1", port=0)
        cls.port = cls.server.server_address[1]
        cls.thread = threading.Thread(target=cls.server.serve_forever, kwargs={"poll_interval": 0.05}, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()
        cls.thread.join(timeout=3)
        cls.harness.close()

    def request(self, method, path, *, body=None, headers=None, raw_headers=None):
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=8)
        try:
            conn.request(method, path, body=body, headers=headers or {})
            response = conn.getresponse()
            data = response.read()
            return response.status, {k.lower(): v for k, v in response.getheaders()}, data
        finally:
            conn.close()

    def json_request(self, method, path, *, body=None, headers=None):
        payload = json.dumps(body).encode("utf-8") if body is not None else None
        req_headers = dict(headers or {})
        if payload is not None and "Content-Type" not in req_headers and "content-type" not in req_headers:
            req_headers["Content-Type"] = "application/json"
        status, resp_headers, raw = self.request(method, path, body=payload, headers=req_headers)
        try:
            parsed = json.loads(raw.decode("utf-8")) if raw else None
        except ValueError:
            parsed = None
        return status, parsed, resp_headers, raw

    # ------------------------------------------------------------------ reads
    def test_health_and_profiles(self):
        status, data, headers, _ = self.json_request("GET", "/api/health")
        self.assertEqual(status, 200)
        self.assertEqual(data["status"], "ok")
        self.assertEqual(data["profiles"], 2)
        self.assertEqual(headers["cache-control"], "no-store")
        self.assertEqual(headers["x-content-type-options"], "nosniff")

        status, data, _, _ = self.json_request("GET", "/api/profiles")
        self.assertEqual(status, 200)
        self.assertEqual(data["count"], 2)
        names = [p["username"] for p in data["profiles"]]
        self.assertEqual(names, ["Demo", "Bakerisbeter"])
        demo = next(p for p in data["profiles"] if p["username"] == "Demo")
        self.assertEqual(demo["bankValue"], 8_671_453_701)
        self.assertGreater(demo["lootValue"], 5_000_000_000)

        status, baker, _, _ = self.json_request("GET", "/api/profiles/bakerisbeter")
        self.assertEqual(status, 200)
        self.assertEqual(baker["username"], "Bakerisbeter")
        self.assertEqual(baker["summary"]["totalLevel"], 1791)
        self.assertEqual(baker["summary"]["combatLevel"], 115)
        self.assertEqual(len(baker["skills"]), 24)
        self.assertEqual(len(baker["quests"]), 211)
        self.assertEqual(len(baker["achievementDiaryTiers"]), 48)
        self.assertEqual(baker["totalCombatAchievementPoints"], 11)
        self.assertEqual(len(baker["equipment"]), 12)
        self.assertEqual(baker["collectionLog"], {"obtained": 0, "total": 1738})

        status, missing, _, _ = self.json_request("GET", "/api/profiles/NoSuchPlayer")
        self.assertEqual(status, 404)
        self.assertEqual(missing["code"], "not_found")

        status, search, _, _ = self.json_request("GET", "/api/search?q=bak")
        self.assertEqual(status, 200)
        self.assertEqual([p["username"] for p in search["profiles"]], ["Bakerisbeter"])

    def test_profile_extended_endpoints(self):
        status, hiscores, _, _ = self.json_request("GET", "/api/profiles/Bakerisbeter/hiscores")
        self.assertEqual(status, 200)
        self.assertEqual(len(hiscores["skills"]), 24)
        self.assertEqual(hiscores["overall"]["totalLevel"], 1791)
        self.assertGreaterEqual(hiscores["overall"]["of"], 2)
        self.assertEqual(hiscores["overall"]["rank"], 2)  # Demo has more total XP than Bakerisbeter

        status, loot, _, _ = self.json_request("GET", "/api/profiles/Demo/loot?source=zulrah&events=1")
        self.assertEqual(status, 200)
        self.assertTrue(loot["hasData"])
        self.assertEqual(loot["selected"]["name"], "Zulrah")
        self.assertEqual(len(loot["selected"]["events"]), 1)
        self.assertTrue(loot["selected"]["hasMoreEvents"])
        self.assertEqual(loot["selected"]["eventCount"], 2)

        status, empty_loot, _, _ = self.json_request("GET", "/api/profiles/Bakerisbeter/loot")
        self.assertEqual(status, 200)
        self.assertFalse(empty_loot["hasData"])

        status, bank, _, _ = self.json_request("GET", "/api/profiles/Demo/bank")
        self.assertEqual(status, 200)
        self.assertTrue(bank["exists"])
        self.assertEqual(bank["totals"]["uniqueItems"], 105)
        self.assertEqual(len(bank["history"]), 16)

        status, empty_bank, _, _ = self.json_request("GET", "/api/profiles/Bakerisbeter/bank")
        self.assertEqual(status, 200)
        self.assertFalse(empty_bank["exists"])

        status, xp, _, _ = self.json_request("GET", "/api/profiles/Demo/xp?range=30d")
        self.assertEqual(status, 200)
        self.assertEqual(xp["gains"]["totalXp"], 32_507_469)
        self.assertLessEqual(len(xp["timeline"]), 61)

        for bad in ["/api/profiles/Demo/xp?range=1y", "/api/profiles/Demo/loot?events=0", "/api/profiles/Demo/loot?events=abc"]:
            status, data, _, _ = self.json_request("GET", bad)
            self.assertEqual(status, 400, bad)
            self.assertEqual(data["code"], "validation_error")

    def test_activities_pagination_and_filters(self):
        status, page1, _, _ = self.json_request("GET", "/api/profiles/Demo/activities?limit=5")
        self.assertEqual(status, 200)
        self.assertEqual(len(page1["activities"]), 5)
        self.assertTrue(page1["hasMore"])
        self.assertIsNotNone(page1["nextCursor"])
        ids1 = [a["id"] for a in page1["activities"]]
        self.assertEqual(ids1, sorted(ids1, reverse=True))

        status, page2, _, _ = self.json_request("GET", f"/api/profiles/Demo/activities?limit=5&cursor={page1['nextCursor']}")
        self.assertEqual(status, 200)
        ids2 = [a["id"] for a in page2["activities"]]
        self.assertFalse(set(ids1) & set(ids2))
        self.assertTrue(all(a < min(ids1) for a in ids2))

        status, drops, _, _ = self.json_request("GET", "/api/profiles/Demo/activities?types=valuable_drop&limit=50")
        self.assertEqual(status, 200)
        self.assertTrue(drops["activities"])
        self.assertTrue(all(a["type"] == "valuable_drop" for a in drops["activities"]))

        for bad in ["types=not_a_type", "cursor=abc", "cursor=-1", "limit=101", "limit=0"]:
            status, data, _, _ = self.json_request("GET", f"/api/profiles/Demo/activities?{bad}")
            self.assertEqual(status, 400, bad)

    def test_manifest_and_setup(self):
        status, manifest, _, _ = self.json_request("GET", "/api/manifest")
        self.assertEqual(status, 200)
        self.assertEqual(len(manifest["questIds"]), 211)
        self.assertEqual(len(manifest["combatAchievementVarps"]), 21)
        self.assertEqual(len(manifest["diaries"]), 12)
        self.assertGreater(len(manifest["itemLookup"]), 1500)
        self.assertEqual(manifest["valuableDropThreshold"], 1_000_000)
        self.assertIn("abyssal whip", manifest["itemLookup"])
        self.assertEqual(manifest["itemLookup"]["abyssal whip"], 4151)

        status, setup, headers, _ = self.json_request("GET", "/api/setup")
        self.assertEqual(status, 200)
        self.assertEqual(setup["apiKey"], TEST_KEY)
        self.assertTrue(setup["syncUrl"].endswith("/api/sync"))
        self.assertEqual(setup["apiHeader"], "X-API-Key")
        self.assertEqual(len(setup["apiKeyHint"]), 5)
        self.assertEqual(headers["cache-control"], "no-store")
        jar_path = self.harness.app.settings.resolved_plugin_jar
        self.assertEqual(setup["plugin"]["available"], jar_path.is_file())
        if jar_path.is_file():
            self.assertEqual(setup["plugin"]["size"], jar_path.stat().st_size)
            self.assertEqual(len(setup["plugin"]["sha256"]), 64)

        # Non-loopback clients never receive the key.
        response = self.harness.app.api.handle("GET", "/api/setup", {"Host": "192.168.1.50:8765"}, client_ip="192.168.1.50")
        non_local = json.loads(response.body)
        self.assertIsNone(non_local["apiKey"])
        self.assertTrue(non_local["apiKeyHint"].startswith("…"))

    def test_host_header_validation_blocks_dns_rebinding(self):
        # A loopback-only server must reject foreign Host headers on every
        # route (DNS rebinding), including the setup endpoint with the key.
        for host in ["evil.example:8765", "evil.example", "127.0.0.1.evil.example:8765", "localhost.evil.example"]:
            status, _, raw = self.request("GET", "/api/setup", headers={"Host": host})
            self.assertEqual(status, 403, host)
            self.assertNotIn(TEST_KEY.encode(), raw)
            self.assertEqual(json.loads(raw)["code"], "host_not_allowed")
            status, _, _ = self.request("GET", "/api/profiles", headers={"Host": host})
            self.assertEqual(status, 403, host)
            status, _, _ = self.request("GET", "/", headers={"Host": host})
            self.assertEqual(status, 403, host)

        # Legitimate loopback Host names keep working, with and without port.
        for host in [f"127.0.0.1:{self.port}", f"localhost:{self.port}", f"[::1]:{self.port}", "127.0.0.1"]:
            status, _, raw = self.request("GET", "/api/setup", headers={"Host": host})
            self.assertEqual(status, 200, host)
            payload = json.loads(raw)
            self.assertEqual(payload["apiKey"], TEST_KEY, host)
            self.assertTrue(payload["syncUrl"].startswith(f"http://{host}/"), host)

        # Defense in depth at the API layer: a foreign Host on a loopback-bound
        # server never reveals the key and is not echoed into origin URLs.
        response = self.harness.app.api.handle("GET", "/api/setup", {"Host": "evil.example:8765"}, client_ip="127.0.0.1")
        self.assertEqual(response.status, 200)
        direct = json.loads(response.body)
        self.assertIsNone(direct["apiKey"])
        self.assertEqual(direct["endpoint"], "http://127.0.0.1:8765")
        self.assertEqual(direct["syncUrl"], "http://127.0.0.1:8765/api/sync")
        self.assertNotIn("evil.example", response.body.decode())

    def test_plugin_download_and_item_icons(self):
        jar_path = self.harness.app.settings.resolved_plugin_jar
        status, headers, body = self.request("GET", "/api/plugin/runeprogress.jar")
        if jar_path.is_file():
            self.assertEqual(status, 200)
            self.assertEqual(headers["content-type"], "application/java-archive")
            self.assertIn("runeprogress.jar", headers["content-disposition"])
            self.assertEqual(len(body), jar_path.stat().st_size)
            status, headers, sha = self.request("GET", "/api/plugin/runeprogress.jar.sha256")
            self.assertEqual(status, 200)
            self.assertEqual(len(sha.decode()), 64)
        else:
            self.assertEqual(status, 404)
        status, _, _ = self.request("GET", "/api/plugin/other.jar")
        self.assertEqual(status, 404)

        # Seeded Demo icon works without any fetch.
        status, headers, body = self.request("GET", "/api/items/icon/22486.png")
        self.assertEqual(status, 200)
        self.assertEqual(headers["content-type"], "image/png")
        self.assertTrue(body.startswith(b"\x89PNG"))
        # Unknown item icon goes through the injected fetcher and is cached.
        status, headers, body = self.request("GET", "/api/items/icon/777777.png")
        self.assertEqual(status, 200)
        self.assertEqual(body, FAKE_PNG)
        status, headers, body = self.request("GET", "/api/items/icon/778888.png")
        self.assertEqual(status, 200)
        for bad in ["/api/items/icon/abc.png", "/api/items/icon/0.png", "/api/items/icon/-5.png", "/api/items/icon/1.jpg", "/api/items/other/5.png"]:
            status, _, _ = self.request("GET", bad)
            self.assertEqual(status, 404, bad)

    def test_price_status_and_refresh(self):
        status, data, _, _ = self.json_request("GET", "/api/prices")
        self.assertEqual(status, 200)
        self.assertEqual(data["prices"]["itemCount"], 6494)

        self.price_calls.clear()
        import time as _time

        for _ in range(100):
            if not self.harness.app.prices.status()["refreshing"]:
                break
            _time.sleep(0.02)
        status, data, _, _ = self.json_request("POST", "/api/prices/refresh", body=None, headers={"Content-Type": "application/json"})
        self.assertEqual(status, 200)
        self.assertTrue(data["refreshed"], data)
        self.assertGreaterEqual(len(self.price_calls), 2)
        self.assertFalse(data["prices"]["stale"])

        # The refreshed fake price is immediately used when valuing a synced bank.
        payload = {
            "username": "PriceTest",
            "skills": {"Attack": 1000},
            "bank": {"items": [{"id": 4151, "quantity": 2}, {"id": 995, "quantity": 100}]},
            "syncId": "price-sync-0001",
        }
        status, data, _, _ = self.json_request("POST", "/api/sync", body=payload, headers=AUTH_HEADERS)
        self.assertEqual(status, 200, data)
        status, bank, _, _ = self.json_request("GET", "/api/profiles/PriceTest/bank")
        whip = next(item for item in bank["items"] if item["id"] == 4151)
        self.assertEqual(whip["unitValue"], 777777)
        self.assertEqual(whip["value"], 1_555_554)
        self.assertEqual(bank["totals"]["value"], 1_555_554 + 100)

    # ----------------------------------------------------------------- syncing
    def test_sync_auth_media_type_and_validation_errors(self):
        minimal = {"username": "HttpTest", "skills": {"Attack": 1000}}
        status, data, headers, _ = self.json_request("POST", "/api/sync", body=minimal)
        self.assertEqual(status, 401)
        self.assertEqual(data["code"], "unauthorized")
        self.assertIn("ApiKey", headers.get("www-authenticate", ""))

        status, data, _, _ = self.json_request("POST", "/api/sync", body=minimal, headers={**AUTH_HEADERS, "X-API-Key": "wrong-key"})
        self.assertEqual(status, 401)

        status, data, _, _ = self.json_request("POST", "/api/sync", body=minimal, headers={**AUTH_HEADERS, "Content-Type": "text/plain"})
        self.assertEqual(status, 415)
        self.assertEqual(data["code"], "unsupported_media_type")

        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        conn.request("POST", "/api/sync", body=b"{not json", headers=AUTH_HEADERS)
        response = conn.getresponse()
        data = json.loads(response.read())
        conn.close()
        self.assertEqual(response.status, 400)
        self.assertEqual(data["code"], "validation_error")

        status, data, _, _ = self.json_request("POST", "/api/sync", body={"username": "Bad/Name", "skills": {"Attack": 1}}, headers=AUTH_HEADERS)
        self.assertEqual(status, 400)
        self.assertEqual(data["field"], "username")

        status, headers, _ = self.request("GET", "/api/sync")
        self.assertEqual(status, 405)
        self.assertEqual(headers["allow"], "POST")

    def test_sync_payload_too_large(self):
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        try:
            conn.putrequest("POST", "/api/sync")
            conn.putheader("Content-Type", "application/json")
            conn.putheader("X-API-Key", TEST_KEY)
            conn.putheader("Content-Length", str(2 * 1024 * 1024 + 1))
            conn.endheaders()
            response = conn.getresponse()
            body = json.loads(response.read())
            self.assertEqual(response.status, 413)
            self.assertEqual(body["code"], "payload_too_large")
        finally:
            conn.close()

    def test_valid_sync_over_http_updates_profile_and_trackers(self):
        payload = {
            "username": "HttpTest",
            "accountType": 0,
            "skills": {"Attack": 1000, "Hitpoints": 1200},
            "quests": {"0": 2},
            "syncId": "http-sync-0001",
            "eventSource": "unit-test",
            "equipment": [{"slot": "head", "itemId": 26382, "name": "Torva full helm"}],
            "lootEvents": [{"eventId": "http-loot-0001", "source": "Zulrah", "items": [{"id": 12932, "quantity": 1}]}],
            "bank": {"items": [{"id": 995, "quantity": 5000}, {"id": 4151, "quantity": 1}]},
        }
        status, data, _, _ = self.json_request("POST", "/api/sync", body=payload, headers=AUTH_HEADERS)
        self.assertEqual(status, 200, data)
        self.assertTrue(data["ok"])
        self.assertEqual(data["username"], "HttpTest")
        self.assertEqual(data["profileUrl"], "/HttpTest")
        self.assertTrue(data["trackers"]["bankSnapshot"])
        self.assertTrue(data["trackers"]["equipmentUpdated"])
        self.assertEqual(data["trackers"]["lootEvents"], 1)

        status, profile, _, _ = self.json_request("GET", "/api/profiles/HttpTest")
        self.assertEqual(status, 200)
        self.assertEqual(profile["source"], "plugin")
        self.assertEqual(profile["lastSyncSource"], "unit-test")
        self.assertEqual(profile["summary"]["questsCompleted"], 1)
        self.assertEqual(profile["summary"]["caPoints"], 0)
        self.assertEqual(profile["summary"]["bankValue"], 5000 + 777777)
        self.assertEqual([slot["name"] for slot in profile["equipment"] if slot["itemId"]], ["Torva full helm"])
        self.assertEqual(profile["recentItems"], [])

        status, loot, _, _ = self.json_request("GET", "/api/profiles/HttpTest/loot")
        self.assertEqual(status, 200)
        self.assertEqual(loot["selected"]["name"], "Zulrah")
        self.assertEqual(loot["totals"]["value"], self.harness.app.prices.price(12932))
        status, bank, _, _ = self.json_request("GET", "/api/profiles/HttpTest/bank")
        self.assertEqual(bank["exists"], True)
        self.assertEqual(bank["totals"]["value"], 5000 + 777777)

        status, setup, _, _ = self.json_request("GET", "/api/setup")
        self.assertEqual(setup["recentSyncs"][0]["username"], "HttpTest")
        self.assertEqual(setup["recentSyncs"][0]["event_source"], "unit-test")
        self.assertEqual(setup["recentSyncs"][0]["sync_id"], "http-sync-0001")

        # Replaying the same syncId is a harmless duplicate.
        status, dup, _, _ = self.json_request("POST", "/api/sync", body=payload, headers=AUTH_HEADERS)
        self.assertEqual(status, 200)
        self.assertTrue(dup["duplicate"])

    # ------------------------------------------------------------------ static
    def test_static_spa_and_security_headers(self):
        status, headers, body = self.request("GET", "/")
        self.assertEqual(status, 200)
        self.assertTrue(headers["content-type"].startswith("text/html"))
        self.assertIn("default-src 'self'", headers["content-security-policy"])
        self.assertEqual(headers["x-frame-options"], "DENY")
        self.assertEqual(headers["x-content-type-options"], "nosniff")
        self.assertIn(b"RuneProgress", body)

        for route in ["/Bakerisbeter", "/Demo/loot", "/Demo/bank?x=1", "/Demo/xp"]:
            status, headers, body = self.request("GET", route)
            self.assertEqual(status, 200, route)
            self.assertTrue(headers["content-type"].startswith("text/html"), route)

        status, headers, body = self.request("GET", "/css/base.css")
        self.assertEqual(status, 200)
        self.assertTrue(headers["content-type"].startswith("text/css"))
        status, headers, body = self.request("GET", "/js/app.js")
        self.assertEqual(status, 200)
        self.assertTrue(headers["content-type"].startswith("text/javascript"))
        status, headers, body = self.request("GET", "/data/game.json")
        self.assertEqual(status, 200)
        self.assertTrue(headers["content-type"].startswith("application/json"))

        for missing in ["/assets/nope.png", "/js/nope.js", "/data/nope.json"]:
            status, _, _ = self.request("GET", missing)
            self.assertEqual(status, 404, missing)

        # Encoded traversal attempts must never escape web/ or leak runtime files.
        for attack in [
            "/assets/%2e%2e/%2e%2e/server/config.py",
            "/assets/..%2f..%2fdata/config.json",
            "/css/%2e%2e%2f%2e%2e%2fserver%2fapi.py",
            "/data/%2e%2e%2fserver%2fseed%2fbakerisbeter.json",
            "/assets/....//....//server/db.py",
        ]:
            status, _, body = self.request("GET", attack)
            self.assertEqual(status, 404, attack)
            self.assertNotIn(b"sync_key", body)
            self.assertNotIn(b"class Database", body)

        status, headers, body = self.request("HEAD", "/")
        self.assertEqual(status, 200)
        self.assertEqual(body, b"")
        self.assertGreater(int(headers["content-length"]), 100)

        status, _, data = self.request("POST", "/Bakerisbeter", body=b"x")
        self.assertEqual(status, 405)


if __name__ == "__main__":
    unittest.main()
