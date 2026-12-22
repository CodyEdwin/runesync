"""Loot Tracker, Bank, XP tracker and equipment aggregation."""

from __future__ import annotations

import copy
import unittest

from support import AppHarness, MutableClock, load_seed


class SeededTrackerTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.h = AppHarness(seed=True, clock=MutableClock())
        cls.demo = cls.h.app.service.get_profile("Demo")
        cls.baker = cls.h.app.service.get_profile("Bakerisbeter")

    @classmethod
    def tearDownClass(cls):
        cls.h.close()

    def test_baker_real_profile_has_no_invented_tracker_data(self):
        b = self.baker
        self.assertEqual(b["summary"]["totalLevel"], 1791)
        self.assertEqual(b["summary"]["combatLevel"], 115)
        self.assertEqual(b["summary"]["questsCompleted"], 94)
        self.assertEqual(b["summary"]["questPoints"], 182)
        self.assertEqual(b["summary"]["caPoints"], 11)
        self.assertEqual(b["summary"]["clogObtained"], 0)
        self.assertEqual(b["summary"]["lootValue"], 0)
        self.assertEqual(b["summary"]["bankValue"], 0)
        self.assertEqual(b["summary"]["equipmentValue"], 0)
        self.assertEqual([slot for slot in b["equipment"] if slot["itemId"]], [])
        loot = self.h.app.trackers.get_loot("Bakerisbeter")
        self.assertFalse(loot["hasData"])
        self.assertIsNone(loot["selected"])
        bank = self.h.app.trackers.get_bank("Bakerisbeter")
        self.assertFalse(bank["exists"])
        xp = self.h.app.trackers.get_xp("Bakerisbeter", "30d")
        self.assertFalse(xp["hasHistory"])
        self.assertEqual(xp["gains"]["totalXp"], 0)
        self.assertEqual(len(xp["timeline"]), 1)
        self.assertEqual(xp["current"]["totalLevel"], 1791)

    def test_demo_equipment(self):
        slots = {slot["slot"]: slot for slot in self.demo["equipment"]}
        self.assertEqual(len(slots), 12)
        self.assertEqual(slots["weapon"]["itemId"], 22486)
        self.assertEqual(slots["head"]["itemId"], 26382)
        self.assertEqual(slots["arms"]["itemId"], None)
        self.assertEqual(slots["cape"]["name"], "Infernal cape")
        self.assertEqual(self.demo["summary"]["equipmentValue"], 1_757_556_199)
        self.assertEqual(slots["weapon"]["value"], self.h.app.prices.price(22486))
        self.assertGreater(slots["weapon"]["value"], 900_000_000)

    def test_demo_loot_overview(self):
        loot = self.h.app.trackers.get_loot("Demo")
        self.assertTrue(loot["hasData"])
        self.assertEqual(loot["totals"]["sources"], 15)
        self.assertEqual(loot["totals"]["kills"], 2724)
        self.assertEqual(loot["totals"]["liveEvents"], 14)
        self.assertEqual(loot["totals"]["uniqueItems"], 85)
        self.assertGreater(loot["totals"]["value"], 5_000_000_000)
        self.assertEqual(loot["selected"]["name"], "Chambers of Xeric")
        self.assertTrue(loot["selected"]["historyIncluded"])
        self.assertEqual(loot["selected"]["kills"], 88)
        self.assertEqual(len(loot["selected"]["items"]), 12)
        self.assertEqual(len(loot["selected"]["events"]), 1)
        self.assertEqual(len(loot["recentEvents"]), 8)
        self.assertEqual(loot["recentEvents"][0]["source"], "Zulrah")
        # Items are sorted by value descending and sum to the source total.
        keys = [item["value"] for item in loot["selected"]["items"]]
        self.assertEqual(keys, sorted(keys, reverse=True))
        self.assertEqual(sum(keys), loot["selected"]["totalValue"])
        self.assertEqual(loot["selected"]["items"][0]["name"], "Twisted bow")

    def test_demo_loot_selected_source(self):
        zulrah = self.h.app.trackers.get_loot("Demo", selected_source="zulrah")
        selected = zulrah["selected"]
        self.assertEqual(selected["name"], "Zulrah")
        self.assertEqual(selected["kills"], 414)  # 412 history + 2 live
        self.assertEqual(len(selected["events"]), 2)
        self.assertGreaterEqual(selected["firstAt"], "2025-01-01")
        magic_fang = next(item for item in selected["items"] if item["id"] == 12932)
        self.assertEqual(magic_fang["quantity"], 3)  # 2 history + 1 live
        events_only = self.h.app.trackers.get_loot("Demo", selected_source="Master Farmer")
        self.assertEqual(events_only["selected"]["type"], "PICKPOCKET")
        self.assertFalse(events_only["selected"]["historyIncluded"])
        self.assertEqual(events_only["selected"]["kills"], 1)

    def test_demo_bank(self):
        bank = self.h.app.trackers.get_bank("Demo")
        self.assertTrue(bank["exists"])
        self.assertEqual(bank["totals"]["value"], 8_671_453_701)
        self.assertEqual(bank["totals"]["alch"], 2_929_609_156)
        self.assertEqual(bank["totals"]["uniqueItems"], 105)
        self.assertEqual(bank["totals"]["slots"], 105)
        self.assertEqual(len(bank["history"]), 16)
        self.assertEqual(len(bank["topHoldings"]), 6)
        self.assertEqual(bank["topHoldings"][0]["name"], "Coins")
        self.assertEqual(bank["topHoldings"][0]["quantity"], 2_847_391_552)
        self.assertEqual(bank["topHoldings"][0]["value"], 2_847_391_552)  # coins are worth 1 gp
        coin = next(item for item in bank["items"] if item["id"] == 995)
        self.assertEqual(coin["unitValue"], 1)
        self.assertTrue(all(snap["totalValue"] > 0 for snap in bank["history"]))
        # History is chronological and ends with the current snapshot.
        times = [snap["capturedAt"] for snap in bank["history"]]
        self.assertEqual(times, sorted(times))
        self.assertEqual(bank["history"][-1]["totalValue"], bank["totals"]["value"])

    def test_demo_xp_ranges(self):
        for range_key, minimum in [("24h", 1_000_000), ("7d", 8_000_000), ("30d", 32_500_000), ("all", 32_500_000)]:
            with self.subTest(range=range_key):
                xp = self.h.app.trackers.get_xp("Demo", range_key)
                self.assertTrue(xp["hasHistory"])
                self.assertGreaterEqual(xp["gains"]["totalXp"], minimum)
                self.assertGreater(len(xp["timeline"]), 1)
                self.assertLessEqual(len(xp["timeline"]), 61)
                self.assertEqual(len(xp["skills"]), 24)
                self.assertEqual(xp["current"]["totalXp"], 629_126_286)
                self.assertEqual(xp["current"]["totalLevel"], 2376)
        xp30 = self.h.app.trackers.get_xp("Demo", "30d")
        self.assertEqual(xp30["gains"]["totalXp"], 32_507_469)
        self.assertEqual(xp30["gains"]["topSkill"], "Strength")
        self.assertEqual(xp30["baseline"]["totalXp"] + 32_507_469, xp30["current"]["totalXp"])
        # Timeline totals are non-decreasing.
        totals = [point["totalXp"] for point in xp30["timeline"]]
        self.assertEqual(totals, sorted(totals))
        # Share percentages add up to roughly 100.
        share_sum = sum(skill["share"] for skill in xp30["skills"])
        self.assertAlmostEqual(share_sum, 100.0, delta=0.5)

    def test_invalid_xp_range_rejected(self):
        from server.errors import ValidationError

        with self.assertRaises(ValidationError):
            self.h.app.trackers.get_xp("Demo", "3d")


class LiveTrackerSyncTests(unittest.TestCase):
    def setUp(self):
        self.clock = MutableClock()
        self.h = AppHarness(seed=False, clock=self.clock)

    def tearDown(self):
        self.h.close()

    def sync(self, payload):
        status, data, _ = self.h.post("/api/sync", payload)
        self.assertEqual(status, 200, data)
        return data

    def base_payload(self, **extra):
        payload = {"username": "TrackerTest", "skills": {"Attack": 1000, "Hitpoints": 1154}, "quests": {}}
        payload.update(extra)
        return payload

    def test_loot_history_baseline_reconciliation_avoids_double_counting(self):
        event1 = {"eventId": "recon-event-0001", "source": "Zulrah", "items": [{"id": 12932, "quantity": 1}]}
        event2 = {"eventId": "recon-event-0002", "source": "Zulrah", "items": [{"id": 12932, "quantity": 1}, {"id": 6571, "quantity": 1}]}
        self.sync(
            self.base_payload(
                syncId="recon-sync-0001",
                lootHistory=[{"source": "Zulrah", "sourceType": "NPC", "kills": 10, "items": [{"id": 12932, "quantity": 1}]}],
                lootEvents=[event1],
            )
        )
        loot = self.h.app.trackers.get_loot("TrackerTest", selected_source="Zulrah")
        self.assertEqual(loot["selected"]["kills"], 11)
        fang = next(i for i in loot["selected"]["items"] if i["id"] == 12932)
        self.assertEqual(fang["quantity"], 2)

        # RuneLite's saved history now includes event1: history kills 11 and 2 fangs.
        self.clock.advance(600)
        self.sync(
            self.base_payload(
                syncId="recon-sync-0002",
                lootHistory=[{"source": "Zulrah", "kills": 11, "items": [{"id": 12932, "quantity": 2}]}],
                lootEvents=[event1],  # already accepted, ignored by server
            )
        )
        loot = self.h.app.trackers.get_loot("TrackerTest", selected_source="Zulrah")
        self.assertEqual(loot["selected"]["kills"], 11)  # not 12
        fang = next(i for i in loot["selected"]["items"] if i["id"] == 12932)
        self.assertEqual(fang["quantity"], 2)  # not 3
        self.assertEqual(loot["selected"]["eventCount"], 1)

        # Another live kill adds to the reconciled totals, then a newer history
        # snapshot that includes it replaces the delta again.
        self.clock.advance(600)
        self.sync(self.base_payload(syncId="recon-sync-0003", lootEvents=[event2]))
        loot = self.h.app.trackers.get_loot("TrackerTest", selected_source="Zulrah")
        self.assertEqual(loot["selected"]["kills"], 12)
        fang = next(i for i in loot["selected"]["items"] if i["id"] == 12932)
        self.assertEqual(fang["quantity"], 3)
        self.assertEqual(len(loot["selected"]["events"]), 2)

        self.clock.advance(600)
        self.sync(
            self.base_payload(
                syncId="recon-sync-0004",
                lootHistory=[{"source": "Zulrah", "kills": 12, "items": [{"id": 12932, "quantity": 3}, {"id": 6571, "quantity": 1}]}],
            )
        )
        loot = self.h.app.trackers.get_loot("TrackerTest", selected_source="Zulrah")
        self.assertEqual(loot["selected"]["kills"], 12)
        fang = next(i for i in loot["selected"]["items"] if i["id"] == 12932)
        self.assertEqual(fang["quantity"], 3)
        self.assertEqual(loot["selected"]["eventCount"], 2)  # live events remain in history list

    def test_bank_capture_dedupes_and_tracks_value_history(self):
        self.sync(self.base_payload(syncId="bank-sync-0001", bank={"items": [{"id": 995, "quantity": 1000}, {"id": 4151, "quantity": 1}], "capturedAt": "2026-12-22T12:00:00Z"}))
        bank = self.h.app.trackers.get_bank("TrackerTest")
        self.assertEqual(bank["totals"]["uniqueItems"], 2)
        self.assertEqual(bank["totals"]["value"], 1000 + self.h.app.prices.price(4151))
        self.assertEqual(len(bank["history"]), 1)

        # Same bank snapshot again (different capturedAt) is ignored by fingerprint.
        self.clock.advance(300)
        self.sync(self.base_payload(syncId="bank-sync-0002", bank={"items": [{"id": 995, "quantity": 1000}, {"id": 4151, "quantity": 1}], "capturedAt": "2026-12-22T12:05:00Z"}))
        bank = self.h.app.trackers.get_bank("TrackerTest")
        self.assertEqual(len(bank["history"]), 1)

        # Changing the bank creates a second value-history point.
        self.clock.advance(300)
        self.sync(self.base_payload(syncId="bank-sync-0003", bank={"items": [{"id": 995, "quantity": 2500}, {"id": 4151, "quantity": 2}], "capturedAt": "2026-12-22T12:10:00Z"}))
        bank = self.h.app.trackers.get_bank("TrackerTest")
        self.assertEqual(len(bank["history"]), 2)
        self.assertEqual(bank["totals"]["value"], 2500 + 2 * self.h.app.prices.price(4151))
        self.assertEqual(bank["history"][0]["totalValue"], 1000 + self.h.app.prices.price(4151))
        self.assertEqual(bank["history"][1]["totalValue"], bank["totals"]["value"])
        self.assertEqual(bank["totals"]["alch"], 1 * 2500 + 2 * 72000)

        # A sync without bank data must not erase the stored bank.
        self.clock.advance(300)
        self.sync(self.base_payload(syncId="bank-sync-0004", skills={"Attack": 2000, "Hitpoints": 1200}))
        bank2 = self.h.app.trackers.get_bank("TrackerTest")
        self.assertEqual(bank2["totals"]["value"], bank["totals"]["value"])
        self.assertEqual(len(bank2["history"]), 2)

    def test_xp_snapshots_only_added_when_progress_is_made(self):
        self.sync(self.base_payload(syncId="xp-sync-0001"))
        xp0 = self.h.app.trackers.get_xp("TrackerTest", "24h")
        self.assertEqual(len(xp0["timeline"]), 1)
        self.assertFalse(xp0["hasHistory"])

        self.clock.advance(3600)
        self.sync(self.base_payload(syncId="xp-sync-0002", skills={"Attack": 3000, "Hitpoints": 1154}))
        xp1 = self.h.app.trackers.get_xp("TrackerTest", "24h")
        self.assertTrue(xp1["hasHistory"])
        self.assertEqual(xp1["gains"]["totalXp"], 2000)
        self.assertEqual(xp1["gains"]["perHour"], 2000)
        self.assertEqual(xp1["gains"]["topSkill"], "Attack")
        self.assertEqual(len(xp1["timeline"]), 2)
        self.assertEqual(xp1["snapshotCount"], 2)

        # Identical XP minutes later: no new snapshot point.
        self.clock.advance(600)
        self.sync(self.base_payload(syncId="xp-sync-0003", skills={"Attack": 3000, "Hitpoints": 1154}))
        xp2 = self.h.app.trackers.get_xp("TrackerTest", "24h")
        self.assertEqual(xp2["snapshotCount"], 2)

        # Progress later adds a new snapshot and increases the gains.
        self.clock.advance(7200)
        self.sync(self.base_payload(syncId="xp-sync-0004", skills={"Attack": 8000, "Hitpoints": 1154}))
        xp3 = self.h.app.trackers.get_xp("TrackerTest", "24h")
        self.assertEqual(xp3["snapshotCount"], 3)
        self.assertEqual(xp3["gains"]["totalXp"], 7000)
        self.assertEqual(xp3["skills"][0]["name"], "Attack")
        self.assertEqual(xp3["skills"][0]["gainedXp"], 7000)
        self.assertEqual(len(xp3["timeline"]), 3)

    def test_equipment_can_be_set_and_cleared(self):
        self.sync(self.base_payload(syncId="eq-sync-0001", equipment=[{"slot": "head", "itemId": 26382}, {"slot": "cape", "itemId": 6570}]))
        profile = self.h.app.service.get_profile("TrackerTest")
        slots = {slot["slot"]: slot for slot in profile["equipment"]}
        self.assertEqual(slots["head"]["name"], "Torva full helm")
        self.assertEqual(slots["cape"]["name"], "Fire cape")
        self.assertEqual(profile["summary"]["equipmentValue"], self.h.app.prices.price(26382))

        self.clock.advance(60)
        self.sync(self.base_payload(syncId="eq-sync-0002", equipment=[]))
        profile = self.h.app.service.get_profile("TrackerTest")
        self.assertEqual([slot for slot in profile["equipment"] if slot["itemId"]], [])
        self.assertEqual(profile["summary"]["equipmentValue"], 0)


if __name__ == "__main__":
    unittest.main()
