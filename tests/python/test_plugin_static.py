"""Static plugin checks: hot-load safety, build artifacts and descriptor conventions."""

from __future__ import annotations

import hashlib
import re
import tempfile
import unittest
import zipfile
from pathlib import Path

from support import ROOT  # also puts the project root on sys.path
from server.config import Settings

PLUGIN_SRC = ROOT / "plugin" / "src" / "net" / "runelite" / "client" / "plugins" / "runeprogress"
JAR = ROOT / "plugin" / "build" / "runeprogress.jar"
DIST_JAR = ROOT / "plugin" / "dist" / "runeprogress.jar"
DIST_SHA = ROOT / "plugin" / "dist" / "runeprogress.jar.sha256"


class PluginStaticTests(unittest.TestCase):
    def test_sources_avoid_reflective_subscribe_for_hot_loading(self):
        sources = list(PLUGIN_SRC.glob("*.java"))
        self.assertGreaterEqual(len(sources), 8)
        for path in sources:
            text = path.read_text(encoding="utf-8")
            code = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
            code = re.sub(r"//.*", "", code)
            self.assertNotIn("@Subscribe", code, f"{path.name} must register EventBus consumers manually")
            self.assertNotIn("net.runelite.api.gameval", code, f"{path.name} must not depend on gameval (not in the mobile jar)")

    def test_plugin_descriptor_and_manual_registration(self):
        text = (PLUGIN_SRC / "RuneProgressPlugin.java").read_text(encoding="utf-8")
        self.assertIn("@PluginDescriptor(", text)
        self.assertIn("enabledByDefault = true", text)
        self.assertIn("eventBus.register(", text)
        self.assertIn("eventBus.unregister(", text)
        self.assertIn("LootReceived.class", text)
        self.assertIn("LootHistoryImporter.collectFromConfig", text)
        self.assertIn("InventoryID.BANK", text)
        self.assertIn("InventoryID.EQUIPMENT", text)
        # Client APIs must only be touched from collectBundle / event handlers, which run on the client thread.
        self.assertIn("clientThread.invokeLater", text)
        self.assertIn("SCRIPT_QUEST_STATUS_GET = 4029", text)
        self.assertIn("SCRIPT_DIARY_COMPLETION_INFO = 2200", text)
        self.assertIn("SCRIPT_COLLECTION_DELAYED_TRANSMIT = 4100", text)
        self.assertIn("SCRIPT_COLLECTION_LOG_SETUP = 7797", text)

    def test_config_has_expected_defaults_and_secret_key(self):
        text = (PLUGIN_SRC / "RuneProgressConfig.java").read_text(encoding="utf-8")
        self.assertIn('keyName = "endpoint"', text)
        self.assertIn("http://127.0.0.1:8765", text)
        self.assertIn('keyName = "syncKey"', text)
        self.assertIn("secret = true", text)
        self.assertIn("default boolean trackLoot()", text)
        self.assertIn("default boolean trackBank()", text)
        self.assertIn("default boolean trackEquipment()", text)
        self.assertIn("default boolean importLootHistory()", text)

    def test_built_jar_contains_plugin_classes(self):
        if not JAR.is_file():
            self.skipTest("plugin jar has not been built (run ./plugin/build.sh)")
        with zipfile.ZipFile(JAR) as archive:
            names = set(archive.namelist())
            for expected in [
                "net/runelite/client/plugins/runeprogress/RuneProgressPlugin.class",
                "net/runelite/client/plugins/runeprogress/RuneProgressConfig.class",
                "net/runelite/client/plugins/runeprogress/RuneProgressPanel.class",
                "net/runelite/client/plugins/runeprogress/SyncClient.class",
                "net/runelite/client/plugins/runeprogress/PendingStore.class",
                "net/runelite/client/plugins/runeprogress/LootHistoryImporter.class",
            ]:
                self.assertIn(expected, names)
            self.assertFalse(any(name.startswith("net/runelite/api/gameval/") for name in names))
            # Java 11 class file version (major 55).
            data = archive.read("net/runelite/client/plugins/runeprogress/RuneProgressPlugin.class")
        self.assertEqual(int.from_bytes(data[6:8], "big"), 55)

    def test_plugin_readme_and_version_exist(self):
        self.assertEqual((ROOT / "plugin" / "VERSION").read_text().strip(), "1.0.0")
        self.assertTrue((ROOT / "plugin" / "README.md").is_file())
        jar = JAR
        if jar.is_file():
            # build.sh prints the checksum; ensure it is non-empty and jar is a valid archive
            self.assertGreater(jar.stat().st_size, 10_000)

    def test_committed_dist_jar_matches_checksum_and_has_plugin_classes(self):
        self.assertTrue(DIST_JAR.is_file(), "plugin/dist/runeprogress.jar must be committed for backup/download")
        self.assertTrue(DIST_SHA.is_file(), "plugin/dist/runeprogress.jar.sha256 must be committed")
        raw = DIST_JAR.read_bytes()
        digest = hashlib.sha256(raw).hexdigest()
        self.assertEqual(DIST_SHA.read_text(encoding="utf-8").strip(), digest)
        self.assertGreater(len(raw), 10_000)
        with zipfile.ZipFile(DIST_JAR) as archive:
            names = set(archive.namelist())
            for expected in [
                "net/runelite/client/plugins/runeprogress/RuneProgressPlugin.class",
                "net/runelite/client/plugins/runeprogress/RuneProgressConfig.class",
                "net/runelite/client/plugins/runeprogress/RuneProgressPanel.class",
                "net/runelite/client/plugins/runeprogress/SyncClient.class",
                "net/runelite/client/plugins/runeprogress/PendingStore.class",
                "net/runelite/client/plugins/runeprogress/LootHistoryImporter.class",
            ]:
                self.assertIn(expected, names)
            self.assertFalse(any(name.startswith("net/runelite/api/gameval/") for name in names))
            data = archive.read("net/runelite/client/plugins/runeprogress/RuneProgressPlugin.class")
        self.assertEqual(int.from_bytes(data[6:8], "big"), 55)  # Java 11

    def test_resolved_plugin_jar_prefers_build_then_falls_back_to_dist(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            settings = Settings(root_dir=root)
            self.assertEqual(settings.resolved_plugin_jar, root / "plugin" / "dist" / "runeprogress.jar")
            (root / "plugin" / "build").mkdir(parents=True)
            (root / "plugin" / "build" / "runeprogress.jar").write_bytes(b"built")
            self.assertEqual(settings.resolved_plugin_jar, root / "plugin" / "build" / "runeprogress.jar")
            explicit = root / "custom.jar"
            self.assertEqual(Settings(root_dir=root, plugin_jar=explicit).resolved_plugin_jar, explicit)


if __name__ == "__main__":
    unittest.main()
