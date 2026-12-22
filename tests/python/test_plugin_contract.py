"""Cross-language contract test: the real Java plugin client classes sync to the real HTTP server."""

from __future__ import annotations

import json
import logging
import shutil
import subprocess
import tempfile
import threading
import unittest
from pathlib import Path

from server.http import make_server
from support import AUTH_HEADERS, ROOT, TEST_KEY, AppHarness

RL_JAR_CANDIDATES = [
    ROOT.parent / "runelite-mobile" / "runelite" / "src" / "main" / "assets" / "components" / "runelite" / "runelite.jar",
    Path.home() / ".runelite" / "runelite.jar",
]
JAVAC = shutil.which("javac") or ("/usr/lib/jvm/java-21-openjdk-arm64/bin/javac" if Path("/usr/lib/jvm/java-21-openjdk-arm64/bin/javac").exists() else None)
JAVA = shutil.which("java") or ("/usr/lib/jvm/java-21-openjdk-arm64/bin/java" if Path("/usr/lib/jvm/java-21-openjdk-arm64/bin/java").exists() else None)
RL_JAR = next((path for path in RL_JAR_CANDIDATES if path.is_file()), None)


@unittest.skipUnless(JAVAC and JAVA and RL_JAR, "needs javac/java and a RuneLite jar (set up runelite-mobile or RL)")
class PluginContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        logging.getLogger("runeprogress.http").setLevel(logging.ERROR)
        cls.harness = AppHarness(seed=True)
        cls.server = make_server(cls.harness.app, host="127.0.0.1", port=0)
        cls.port = cls.server.server_address[1]
        cls.thread = threading.Thread(target=cls.server.serve_forever, kwargs={"poll_interval": 0.05}, daemon=True)
        cls.thread.start()

        cls.tmp = tempfile.TemporaryDirectory()
        tmp_path = Path(cls.tmp.name)
        cls.classes = tmp_path / "classes"
        cls.classes.mkdir()
        sources_file = tmp_path / "sources.txt"
        sources = sorted(str(p) for p in (ROOT / "plugin" / "src").rglob("*.java"))
        sources += [str(ROOT / "tests" / "java" / "net/runelite/client/plugins/runeprogress/PluginSyncHarness.java")]
        sources_file.write_text("\n".join(sources), encoding="utf-8")
        result = subprocess.run(
            [JAVAC, "--release", "11", "-encoding", "UTF-8", "-nowarn", "-cp", str(RL_JAR), "-d", str(cls.classes), f"@{sources_file}"],
            capture_output=True,
            text=True,
            timeout=120,
        )
        if result.returncode != 0:
            raise RuntimeError("javac failed for plugin contract test:\n" + result.stdout + result.stderr)
        cls.endpoint = f"http://127.0.0.1:{cls.port}"
        cls.state_file = tmp_path / "pending-state.json"

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()
        cls.thread.join(timeout=3)
        cls.harness.close()
        cls.tmp.cleanup()

    def run_harness(self, suffix: str):
        result = subprocess.run(
            [
                JAVA,
                "-cp",
                f"{self.classes}:{RL_JAR}",
                "net.runelite.client.plugins.runeprogress.PluginSyncHarness",
                self.endpoint,
                TEST_KEY,
                str(self.state_file),
                "JavaSyncTest",
                suffix,
            ],
            capture_output=True,
            text=True,
            timeout=60,
        )
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        lines = [line for line in result.stdout.splitlines() if line.strip()]
        return json.loads(lines[-1])

    def test_java_plugin_client_syncs_loot_history_live_drop_bank_and_equipment(self):
        self.assertFalse(self.state_file.exists())

        first = self.run_harness("1")
        self.assertEqual(first["username"], "JavaSyncTest")
        self.assertEqual(first["newLootEvents"], 1)
        self.assertTrue(first["bankSnapshot"])
        self.assertTrue(first["equipmentUpdated"])
        self.assertEqual(first["pendingBefore"], 0)
        self.assertEqual(first["pendingAfter"], 0)
        self.assertTrue(self.state_file.is_file())
        self.assertEqual(json.loads(self.state_file.read_text())["lootEvents"], [])

        profile = self.harness.app.service.get_profile("JavaSyncTest")
        self.assertEqual(profile["source"], "plugin")
        self.assertEqual(profile["lastSyncSource"], "java-harness")
        attack = next(skill for skill in profile["skills"] if skill["name"] == "Attack")
        self.assertEqual(attack["xp"], 501_000)
        self.assertEqual([slot["name"] for slot in profile["equipment"] if slot["itemId"]], ["Torva full helm"])
        whip_price = self.harness.app.prices.price(4151)
        self.assertEqual(profile["summary"]["bankValue"], 123_456 + whip_price)
        self.assertEqual(profile["summary"]["equipmentValue"], self.harness.app.prices.price(26382))
        self.assertEqual(profile["recentActivities"], [])  # first sync is a baseline

        loot = self.harness.app.trackers.get_loot("JavaSyncTest")
        self.assertEqual(loot["totals"]["kills"], 8)
        by_key = {source["key"]: source for source in loot["sources"]}
        self.assertEqual(by_key["zulrah"]["kills"], 7)
        self.assertTrue(by_key["zulrah"]["historyIncluded"])
        self.assertEqual(by_key["vorkath"]["kills"], 1)
        self.assertEqual(by_key["vorkath"]["liveEvents"], 1)
        self.assertFalse(by_key["vorkath"]["historyIncluded"])
        expected_value = self.harness.app.prices.price(12932) + 2_500_000 + 2 * self.harness.app.prices.price(536)
        self.assertEqual(loot["totals"]["value"], expected_value)

        bank = self.harness.app.trackers.get_bank("JavaSyncTest")
        self.assertTrue(bank["exists"])
        self.assertEqual(bank["totals"]["uniqueItems"], 2)
        self.assertEqual(bank["history"][0]["totalValue"], 123_456 + whip_price)

        # Second sync on the now-existing profile: a new live drop becomes a
        # valuable-drop activity and adds to loot totals without duplicating the bank snapshot.
        second = self.run_harness("2")
        self.assertEqual(second["newLootEvents"], 1)
        self.assertFalse(second["bankSnapshot"])  # identical bank fingerprint
        self.assertGreaterEqual(second["newActivities"], 1)
        profile2 = self.harness.app.service.get_profile("JavaSyncTest")
        types = [activity["type"] for activity in profile2["recentActivities"]]
        self.assertIn("valuable_drop", types)
        drop = next(activity for activity in profile2["recentActivities"] if activity["type"] == "valuable_drop")
        self.assertEqual(drop["data"]["itemId"], 11286)
        self.assertEqual(drop["data"]["value"], 2_500_000)
        loot2 = self.harness.app.trackers.get_loot("JavaSyncTest")
        self.assertEqual(loot2["totals"]["kills"], 9)
        self.assertEqual(self.harness.app.trackers.get_bank("JavaSyncTest")["history"].__len__(), 1)
        attack2 = next(skill for skill in profile2["skills"] if skill["name"] == "Attack")
        self.assertEqual(attack2["xp"], 502_000)
        xp = self.harness.app.trackers.get_xp("JavaSyncTest", "all")
        self.assertEqual(xp["gains"]["totalXp"], 1000)

        # The site API shows the synced profile, bank, loot and activity drawer data.
        import urllib.request

        with urllib.request.urlopen(self.endpoint + "/api/profiles/JavaSyncTest", timeout=5) as response:
            api_profile = json.load(response)
        self.assertEqual(api_profile["summary"]["lootKills"], 9)
        self.assertEqual(api_profile["summary"]["bankValue"], 123_456 + whip_price)
        with urllib.request.urlopen(self.endpoint + "/api/profiles/JavaSyncTest/loot?source=vorkath", timeout=5) as response:
            api_loot = json.load(response)
        self.assertEqual(api_loot["selected"]["events"][0]["items"][0]["name"], "Draconic visage")
        # The HTML page route is served for the synced profile.
        with urllib.request.urlopen(self.endpoint + "/JavaSyncTest/loot", timeout=5) as response:
            self.assertEqual(response.status, 200)
            self.assertIn(b"RuneProgress", response.read())


if __name__ == "__main__":
    unittest.main()
