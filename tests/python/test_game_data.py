"""Game-data loader, combat-achievement decoding and collection-log helpers."""

from __future__ import annotations

import unittest

from server.game_data import load_game_data
from support import ROOT, load_seed


class GameDataTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.game = load_game_data(ROOT / "web" / "data" / "game.json")
        cls.baker = load_seed("bakerisbeter.json")
        cls.demo = load_seed("demo.json")

    def test_dataset_counts(self):
        self.assertEqual(len(self.game.skills), 24)
        self.assertEqual(len(self.game.quests), 211)
        self.assertEqual(len(self.game.diaries), 12)
        self.assertEqual(len(self.game.ca_tasks), 655)
        self.assertEqual(len(self.game.ca_varps), 21)
        self.assertEqual(len(self.game.ca_tiers), 6)
        self.assertEqual(len(self.game.clog_tabs), 5)
        self.assertEqual(sum(len(tab["pages"]) for tab in self.game.clog_tabs), 126)
        self.assertEqual(len(self.game.clog_items), 1738)
        self.assertEqual(self.game.max_quest_points(), 357)
        self.assertEqual([tab["name"] for tab in self.game.clog_tabs], ["Bosses", "Raids", "Clues", "Minigames", "Other"])
        self.assertEqual(len(self.game.manifest("1.0.0")["itemLookup"]), 1627)

    def test_tier_thresholds_are_cumulative_max_points(self):
        progress = self.game.ca_progress({}, 0, None)
        self.assertEqual([t["points"] for t in progress["thresholds"]], [41, 169, 436, 1100, 1965, 2697])
        self.assertEqual([t["tasksCount"] for t in progress["tiers"]], [41, 64, 89, 166, 173, 122])
        self.assertIsNone(progress["tierReached"])
        self.assertEqual(progress["totalPoints"], 0)

    def test_baker_combat_achievements(self):
        progress = self.game.ca_progress(self.baker["combatAchievementVarps"], 0, None)
        self.assertEqual(len(progress["completedIndices"]), 8)
        self.assertEqual(progress["totalPoints"], 11)
        self.assertIsNone(progress["tierReached"])
        self.assertEqual([t["completedCount"] for t in progress["tiers"]], [6, 1, 1, 0, 0, 0])

    def test_demo_combat_achievements(self):
        progress = self.game.ca_progress(self.demo["combatAchievementVarps"], 1, None)
        self.assertEqual(len(progress["completedIndices"]), 604)
        self.assertEqual(progress["totalPoints"], 2439)
        self.assertEqual(progress["tierReached"], 5)

    def test_varp_decoding_handles_negative_signed_ints(self):
        # -1 as a signed 32-bit varp means all 32 bits set.
        values = {"3116": -1}
        decoded = self.game.decode_ca_varps(values)
        self.assertTrue(set(range(0, 32)).issubset(decoded))
        self.assertNotIn(32, decoded)

    def test_account_type_resolution(self):
        self.assertEqual(self.game.resolve_account_type(0, 1), 7)
        self.assertEqual(self.game.resolve_account_type(3, 1), 3)
        self.assertEqual(self.game.resolve_account_type(1, 0), 1)
        self.assertEqual(self.game.account_type(4)["key"], "group_ironman")
        self.assertEqual(self.game.account_type(99)["key"], "normal")

    def test_achievement_diary_task_counts(self):
        self.assertEqual(self.game.diary_tasks(0, 0), 10)  # Karamja Easy
        self.assertEqual(self.game.diary_tasks(1, 3), 8)  # Ardougne Elite
        self.assertEqual(self.game.diary_tasks(11, 1), 13)  # Kourend Medium
        self.assertIsNone(self.game.diary_tasks(99, 0))
        self.assertIsNone(self.game.diary_tasks(0, 4))

    def test_collection_log_pages(self):
        sire = self.game.clog_page("Abyssal Sire")
        self.assertIsNotNone(sire)
        self.assertEqual(len(sire["items"]), 9)
        self.assertEqual(sire["counters"][0]["keys"], ["abyssal sire"])
        self.assertEqual(self.game.clog_item_name(13262), "Abyssal orphan")
        self.assertEqual(self.game.clog_item_name(999999), "Item #999999")
        zulrah = self.game.clog_page("zulrah")
        self.assertIsNotNone(zulrah)
        self.assertEqual(len(zulrah["items"]), 10)

    def test_gim_exemption_logic(self):
        game = self.game
        self.assertFalse(game.is_ca_task_exempt({"index": 1}, 1, None))
        exempt_task = {"index": 1, "gimExemptMaxGroupSize": 4}
        self.assertFalse(game.is_ca_task_exempt(exempt_task, 1, 5))
        self.assertFalse(game.is_ca_task_exempt(exempt_task, 4, 5))
        self.assertTrue(game.is_ca_task_exempt(exempt_task, 4, 4))
        self.assertTrue(game.is_ca_task_exempt(exempt_task, 5, 2))
        self.assertFalse(game.is_ca_task_exempt(exempt_task, 4, None))  # unknown size: only 5-scale exempt
        five_scale = {"index": 2, "gimExemptMaxGroupSize": 5}
        self.assertTrue(game.is_ca_task_exempt(five_scale, 4, None))


if __name__ == "__main__":
    unittest.main()
