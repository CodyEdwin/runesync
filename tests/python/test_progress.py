"""Progress diffing, activity generation, idempotency and loot-derived drops."""

from __future__ import annotations

import copy
import unittest

from server.game_data import load_game_data
from support import AUTH_HEADERS, ROOT, AppHarness, MutableClock, load_seed, plugin_payload_from_seed


class ProgressTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.game = load_game_data(ROOT / "web" / "data" / "game.json")
        cls.baker = load_seed("bakerisbeter.json")

    def setUp(self):
        self.clock = MutableClock()
        self.h = AppHarness(seed=True, clock=self.clock)
        self.payload = plugin_payload_from_seed(self.baker)
        self.payload["items"] = {}

    def tearDown(self):
        self.h.close()

    def sync(self, payload, headers=None):
        status, data, _ = self.h.post("/api/sync", payload, headers=headers)
        self.assertEqual(status, 200, data)
        return data

    def test_baseline_sync_announces_nothing_then_changes_announce_milestones(self):
        first = self.sync({**self.payload, "syncId": "baseline-0001"})
        self.assertEqual(first["newActivities"], [])

        self.clock.advance(60)
        p2 = copy.deepcopy(self.payload)
        p2["syncId"] = "update-000002"
        p2["skills"]["Agility"] = 13_100_000  # 92 -> 99 (crosses 95 and 99; highest milestone 99 only)
        p2["skills"]["Mining"] = 9_000_000  # 91 -> 95
        p2["skills"]["Cooking"] = 200_000_000  # huge jump, crosses level 99 + 200M XP milestone
        p2["skills"]["Attack"] = self.payload["skills"]["Attack"] + 5  # no milestone
        result = self.sync(p2)
        kinds = [(a["type"], a["data"]) for a in result["newActivities"]]
        self.assertIn(("level_up", {"name": "Agility", "level": 99}), kinds)
        self.assertNotIn(("level_up", {"name": "Agility", "level": 95}), kinds)
        self.assertIn(("level_up", {"name": "Mining", "level": 95}), kinds)
        self.assertIn(("level_up", {"name": "Cooking", "level": 99}), kinds)
        self.assertIn(("xp_milestone", {"name": "Cooking", "xp": 200_000_000}), kinds)
        self.assertFalse(any(a["type"] == "level_up" and a["data"]["name"] == "Attack" for a in result["newActivities"]))
        # Each activity type stores the highest crossed milestone at most once.
        self.assertEqual(sum(1 for a in kinds if a[0] == "level_up" and a[1]["name"] == "Agility"), 1)

    def test_quest_diary_and_collection_events(self):
        self.sync({**self.payload, "syncId": "baseline-0001"})
        self.clock.advance(60)
        in_progress = next(q for q in self.baker["quests"] if q["state"] == 1)
        p2 = copy.deepcopy(self.payload)
        p2["syncId"] = "update-000002"
        p2["quests"][str(in_progress["id"])] = 2
        p2["achievementDiaryTiers"] = [
            ({"areaId": 0, "tierIndex": 0, "completedCount": 10} if (e["areaId"], e["tierIndex"]) == (0, 0) else e)
            for e in self.payload["achievementDiaryTiers"]
        ]
        p2["items"] = {"4151": 1, "13262": 2}
        result = self.sync(p2)
        kinds = [(a["type"], a["data"]) for a in result["newActivities"]]
        self.assertIn(("quest_completed", {"questId": in_progress["id"]}), kinds)
        self.assertIn(("achievement_diary_tier_completed", {"areaId": 0, "tier": 0}), kinds)
        self.assertIn(("new_item_obtained", {"itemId": 4151}), kinds)
        self.assertIn(("new_item_obtained", {"itemId": 13262}), kinds)

        # Repeating the same snapshot adds nothing.
        self.clock.advance(60)
        p3 = copy.deepcopy(p2)
        p3["syncId"] = "update-000003"
        self.assertEqual(self.sync(p3)["newActivities"], [])

    def test_bulk_clog_import_does_not_flood_events(self):
        self.sync({**self.payload, "syncId": "baseline-0001"})
        self.clock.advance(60)
        p2 = copy.deepcopy(self.payload)
        p2["syncId"] = "update-000002"
        old_ids = [13262, 25624, 7979, 13274, 13275, 13276, 13277, 13265, 4151, 22746, 22966]
        p2["items"] = {str(item_id): 1 for item_id in old_ids}  # 11 known items from an empty log = bulk import
        result = self.sync(p2)
        self.assertFalse(any(a["type"] == "new_item_obtained" for a in result["newActivities"]))
        self.assertEqual(result["summary"]["clogObtained"], 11)
        # Now 11 existing items: 2 new ones are announced normally and quantities merge upward.
        self.clock.advance(60)
        p3 = copy.deepcopy(p2)
        p3["syncId"] = "update-000003"
        p3["items"] = {"4151": 3, "22988": 1, "22983": 1}
        result3 = self.sync(p3)
        new_items = [a["data"]["itemId"] for a in result3["newActivities"] if a["type"] == "new_item_obtained"]
        self.assertEqual(sorted(new_items), [22983, 22988])
        self.assertEqual(result3["summary"]["clogObtained"], 13)  # merges and keeps previous items
        profile = self.h.app.service.get_profile("Bakerisbeter")
        whip = next(item for item in profile["items"] if item["id"] == 4151)
        self.assertEqual(whip["quantity"], 3)

    def test_combat_achievement_task_suppression_and_tier_reached(self):
        # Baseline with no CA varps.
        self.payload["combatAchievementVarps"] = {}
        self.sync({**self.payload, "syncId": "baseline-0001"})
        self.clock.advance(60)

        def varps_for(indices):
            varps = {str(varp): 0 for varp in self.game.ca_varps}
            for index in indices:
                varp = str(self.game.ca_varps[index // 32])
                varps[varp] = (int(varps[varp]) | (1 << (index % 32))) & 0xFFFFFFFF
            return varps

        # 21 easy/mixed tasks in one update: task events suppressed, tier-reached still emitted.
        all_indices = [int(t["index"]) for t in self.game.ca_tasks]
        easy = [t["index"] for t in self.game.ca_tasks if t["tierId"] == 1]
        first_batch = easy[:21]
        p2 = copy.deepcopy(self.payload)
        p2["syncId"] = "update-000002"
        p2["combatAchievementVarps"] = varps_for(first_batch)
        result = self.sync(p2)
        self.assertFalse(any(a["type"] == "combat_achievement_task_completed" for a in result["newActivities"]))
        self.assertFalse(any(a["type"] == "combat_achievement_tier_reached" for a in result["newActivities"]))
        # 21 points is below the 41-point Easy threshold, so no tier is reached yet.
        self.assertEqual(result["summary"]["caPoints"], 21)
        self.assertIsNone(result["summary"]["caTierReached"])

    def test_combat_achievement_tier_reached_and_small_task_batches(self):
        self.payload["combatAchievementVarps"] = {}
        self.sync({**self.payload, "syncId": "baseline-0001"})
        self.clock.advance(60)

        def varps_for(indices):
            varps = {str(varp): 0 for varp in self.game.ca_varps}
            for index in indices:
                varp = str(self.game.ca_varps[index // 32])
                varps[varp] = (int(varps[varp]) | (1 << (index % 32))) & 0xFFFFFFFF
            return varps

        easy = [t["index"] for t in self.game.ca_tasks if t["tierId"] == 1]
        # Complete 41 easy tasks -> 41 points = Easy tier reached.
        p2 = copy.deepcopy(self.payload)
        p2["syncId"] = "update-000002"
        p2["combatAchievementVarps"] = varps_for(easy[:41])
        result = self.sync(p2)
        self.assertTrue(any(a["type"] == "combat_achievement_tier_reached" and a["data"]["tierId"] == 1 for a in result["newActivities"]))
        self.assertTrue(all(a["type"] != "combat_achievement_task_completed" for a in result["newActivities"]))

        # One new (Medium) task in a later sync produces exactly one task event, no new tier.
        self.clock.advance(60)
        medium_task = next(t for t in self.game.ca_tasks if t["tierId"] == 2)
        p3 = copy.deepcopy(self.payload)
        p3["syncId"] = "update-000003"
        p3["combatAchievementVarps"] = varps_for(easy[:41] + [medium_task["index"]])
        result3 = self.sync(p3)
        self.assertEqual([a["data"] for a in result3["newActivities"]], [{"taskIndex": medium_task["index"]}])
        self.assertEqual(result3["newActivities"][0]["type"], "combat_achievement_task_completed")

    def test_maxed_and_idempotent_sync_id(self):
        base_skills = {skill: 13_000_000 for skill in self.game.skills}
        p1 = {"username": "MaxTest", "skills": base_skills, "syncId": "max-sync-0001"}
        self.sync(p1)
        self.clock.advance(60)
        p2 = {"username": "MaxTest", "skills": {skill: 13_034_431 for skill in self.game.skills}, "syncId": "max-sync-0002"}
        result = self.sync(p2)
        self.assertIn("maxed", [a["type"] for a in result["newActivities"]])
        self.assertEqual(result["summary"]["totalLevel"], 2376)
        # Re-sending the same syncId returns the stored result and does not duplicate activities.
        again = self.sync(p2)
        self.assertTrue(again["duplicate"])
        self.assertEqual(self.h.app.service.get_profile("MaxTest")["summary"]["totalLevel"], 2376)
        self.assertEqual(len(self.h.app.db.get_activities(self.h.app.db.get_profile("maxtest")["id"], limit=500)), len(result["newActivities"]))

    def test_valuable_drops_derive_from_new_loot_events_once(self):
        self.sync({**self.payload, "syncId": "baseline-0001"})
        self.clock.advance(60)
        event = {
            "eventId": "loot-event-0001",
            "source": "Vorkath",
            "sourceType": "NPC",
            "amount": 1,
            "items": [{"id": 11286, "quantity": 1}, {"id": 11934, "quantity": 1}, {"id": 536, "quantity": 2}],
        }
        p2 = copy.deepcopy(self.payload)
        p2["syncId"] = "update-000002"
        p2["lootEvents"] = [event]
        result = self.sync(p2)
        valuable = [a for a in result["newActivities"] if a["type"] == "valuable_drop"]
        self.assertEqual([v["data"]["itemId"] for v in valuable], [11286])
        self.assertEqual(valuable[0]["data"]["value"], self.h.app.prices.price(11286))
        # Retry: same eventId in a new sync -> event is ignored and no duplicate valuable drop.
        self.clock.advance(60)
        p3 = copy.deepcopy(p2)
        p3["syncId"] = "update-000003"
        result3 = self.sync(p3)
        self.assertEqual(result3["newActivities"], [])
        self.assertEqual(result3["trackers"]["lootEvents"], 0)

        # A different drop under 1M does not create a valuable-drop activity.
        self.clock.advance(60)
        cheap_event = {
            "eventId": "loot-event-0002",
            "source": "Vorkath",
            "items": [{"id": 536, "quantity": 5}],
        }
        p4 = copy.deepcopy(p3)
        p4["syncId"] = "update-000004"
        p4["lootEvents"] = [cheap_event]
        result4 = self.sync(p4)
        self.assertFalse(any(a["type"] == "valuable_drop" for a in result4["newActivities"]))

    def test_new_profile_with_loot_does_not_emit_valuable_drops(self):
        payload = {
            "username": "FreshLoot",
            "skills": {"Attack": 1000},
            "lootEvents": [{"eventId": "fresh-event-0001", "source": "Zulrah", "items": [{"id": 12932, "quantity": 1}]}],
        }
        result = self.sync(payload)
        self.assertEqual(result["newActivities"], [])
        self.assertEqual(self.h.app.trackers.get_loot("FreshLoot")["totals"]["value"], self.h.app.prices.price(12932))

    def test_payload_without_trackers_preserves_existing_tracker_data(self):
        self.sync({**self.payload, "syncId": "baseline-0001"})
        self.clock.advance(60)
        p2 = copy.deepcopy(self.payload)
        p2["syncId"] = "update-000002"
        p2["equipment"] = [{"slot": "weapon", "itemId": 4151, "name": "Abyssal whip"}]
        p2["bank"] = {"items": [{"id": 995, "quantity": 5000}, {"id": 4151, "quantity": 1}]}
        p2["lootEvents"] = [{"eventId": "preserve-0001", "source": "Zulrah", "items": [{"id": 12932, "quantity": 1}]}]
        self.sync(p2)
        self.clock.advance(60)
        p3 = copy.deepcopy(self.payload)
        p3["syncId"] = "update-000003"
        p3["skills"]["Attack"] = self.payload["skills"]["Attack"] + 10
        self.sync(p3)
        profile = self.h.app.service.get_profile("Bakerisbeter")
        self.assertEqual([slot["itemId"] for slot in profile["equipment"] if slot["itemId"]], [4151])
        bank = self.h.app.trackers.get_bank("Bakerisbeter")
        self.assertEqual(bank["totals"]["uniqueItems"], 2)
        self.assertEqual(bank["totals"]["value"], 5000 + self.h.app.prices.price(4151))
        loot = self.h.app.trackers.get_loot("Bakerisbeter")
        self.assertEqual(loot["totals"]["liveEvents"], 1)


if __name__ == "__main__":
    unittest.main()
