"""Validation of plugin sync payloads."""

from __future__ import annotations

import unittest

from server.errors import ValidationError
from server.game_data import load_game_data
from server.validation import validate_sync_payload
from support import ROOT


class ValidationTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.game = load_game_data(ROOT / "web" / "data" / "game.json")

    def base(self, **overrides):
        payload = {"username": "Tester", "skills": {"Attack": 1000, "Hitpoints": 1200}}
        payload.update(overrides)
        return payload

    def test_minimal_payload_is_normalized(self):
        parsed = validate_sync_payload(self.base(), self.game)
        self.assertEqual(parsed.username, "Tester")
        self.assertEqual(parsed.username_key, "tester")
        self.assertEqual(parsed.skills["Attack"], 1000)
        self.assertEqual(len(parsed.skills), 24)
        self.assertEqual(parsed.skills["Mining"], 0)
        self.assertEqual(len(parsed.ca_varps), 21)
        self.assertIsNone(parsed.equipment)
        self.assertIsNone(parsed.bank)
        self.assertEqual(parsed.loot_events, [])

    def test_username_rules(self):
        for bad in ["", " ", "a" * 13, "bad/name", "../etc", "name!", None, 5]:
            with self.subTest(bad=bad):
                with self.assertRaises(ValidationError):
                    validate_sync_payload(self.base(username=bad), self.game)
        self.assertEqual(validate_sync_payload(self.base(username="  Baker Best "), self.game).username, "Baker Best")

    def test_rejects_wrong_types_and_ranges(self):
        bad_payloads = [
            self.base(skills={"Attack": True}),
            self.base(skills={"Attack": -1}),
            self.base(skills={"Attack": 200_000_001}),
            self.base(skills={"Attack": "100"}),
            self.base(skills={}),
            self.base(skills={"NotASkill": 5}),
            self.base(accountType=9),
            self.base(quests={"0": 3}),
            self.base(quests={"abc": 1}),
            self.base(achievementDiaryTiers=[{"areaId": 0, "tierIndex": 0, "completedCount": 99}]),
            self.base(achievementDiaryTiers="nope"),
            self.base(valuableDrops=[{"itemId": 4151, "value": 10**12}]),
            self.base(valuableDrops=[{"itemId": -1, "value": 2_000_000}]),
            self.base(lootEvents="nope"),
            self.base(lootEvents=[{"source": "", "items": [{"id": 1, "quantity": 1}]}]),
            self.base(lootEvents=[{"source": "Zulrah", "eventId": "bad id", "items": [{"id": 1, "quantity": 1}]}]),
            self.base(lootEvents=[{"source": "Zulrah", "items": [{"id": 0, "quantity": 1}]}]),
            self.base(lootHistory=[{"source": "", "kills": 1}]),
            self.base(bank={"items": [{"id": "x", "quantity": 1}]}),
            self.base(equipment=[{"slot": "head", "itemId": 0.5}]),
            self.base(lootEvents=[{"source": "X", "items": [{"id": 1, "quantity": 0}]}]),
            self.base(lootHistory=[{"source": "X", "kills": -1}]),
            [1, 2, 3],
        ]
        for index, payload in enumerate(bad_payloads):
            with self.subTest(index=index):
                with self.assertRaises(ValidationError):
                    validate_sync_payload(payload, self.game)

    def test_unknown_ids_are_ignored_with_warnings(self):
        parsed = validate_sync_payload(
            self.base(
                skills={"Attack": 1000, "Sailing": 12, "Fake": 99},
                quests={"999999": 2, "0": 2},
                achievementDiaryTiers=[{"areaId": 999, "tierIndex": 0, "completedCount": 1}],
                items={str(999999): 1, "4151": 2, "13262": 0},
                equipment=[{"slot": "head", "itemId": 26382, "name": "Torva full helm"}, {"slot": "tail", "itemId": 1}],
            ),
            self.game,
        )
        self.assertEqual(parsed.items, {4151: 2})
        self.assertIn("0", parsed.quests)
        self.assertNotIn("999999", parsed.quests)
        self.assertEqual(parsed.equipment, {"head": {"itemId": 26382, "name": "Torva full helm"}})
        self.assertTrue(any("unknown skill" in w for w in parsed.warnings))
        self.assertTrue(any("collection log item" in w for w in parsed.warnings))
        self.assertTrue(any("equipment slot" in w for w in parsed.warnings))

    def test_account_type_hardcore_main(self):
        parsed = validate_sync_payload(self.base(accountType=0, hardcoreMain=1), self.game)
        self.assertEqual(parsed.account_type, 7)

    def test_loot_events_and_history_normalization(self):
        parsed = validate_sync_payload(
            self.base(
                lootEvents=[
                    {
                        "eventId": "evt-00000001",
                        "source": "  Zulrah ",
                        "sourceType": "npc",
                        "combatLevel": 725,
                        "amount": 1,
                        "createdAt": "2026-05-01T10:00:00Z",
                        "items": [{"id": 12932, "quantity": 1, "name": "Magic fang", "unitValue": 2200000}, {"id": 995, "quantity": 5000}],
                    },
                    {"source": "Empty", "items": []},
                ],
                lootHistory=[
                    {"source": "Vorkath", "sourceType": "weird", "kills": 12, "items": {"11286": 1, "536": 40}, "firstAt": "2026-01-01 00:00:00", "lastAt": "2026-02-01T00:00:00Z"}
                ],
                valuableDrops=[{"itemId": 4151, "value": 1_500_000}, {"itemId": 2, "value": 5}],
            ),
            self.game,
        )
        self.assertEqual(len(parsed.loot_events), 1)
        event = parsed.loot_events[0]
        self.assertEqual(event["source"], "Zulrah")
        self.assertEqual(event["source_type"], "NPC")
        self.assertEqual(event["items"][0]["name"], "Magic fang")
        self.assertEqual(len(parsed.loot_history), 1)
        self.assertEqual(parsed.loot_history[0]["source_type"], "UNKNOWN")
        self.assertEqual(parsed.loot_history[0]["first_at"], "2026-01-01T00:00:00.000Z")
        self.assertEqual(len(parsed.valuable_drops), 1)
        self.assertEqual(parsed.valuable_drops[0]["itemId"], 4151)

    def test_bank_and_equipment_validation(self):
        parsed = validate_sync_payload(
            self.base(
                equipment=[],
                bank={"items": [{"id": 995, "quantity": 1000}, {"id": 995, "quantity": 500}, {"id": 4151, "quantity": 2}], "capturedAt": "2026-05-01T10:00:00Z"},
            ),
            self.game,
        )
        self.assertEqual(parsed.equipment, {})
        self.assertEqual(len(parsed.bank["items"]), 2)
        self.assertEqual(parsed.bank["items"][0]["quantity"], 1500)
        parsed_empty_bank = validate_sync_payload(self.base(bank={"items": []}), self.game)
        self.assertIsNone(parsed_empty_bank.bank)
        self.assertTrue(any("bank snapshot was empty" in w for w in parsed_empty_bank.warnings))

    def test_too_many_events_rejected(self):
        events = [{"eventId": f"evt-{i:08d}", "source": "X", "items": [{"id": 1, "quantity": 1}]} for i in range(201)]
        with self.assertRaises(ValidationError):
            validate_sync_payload(self.base(lootEvents=events), self.game)


if __name__ == "__main__":
    unittest.main()
