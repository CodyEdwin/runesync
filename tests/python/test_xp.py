"""OSRS XP / level / combat calculations."""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from server.util import format_utc, parse_timestamp  # noqa: E402
from server.xp import (  # noqa: E402
    MAX_SKILL_XP,
    combat_level,
    level_from_xp,
    skill_entry,
    virtual_level_from_xp,
    xp_for_level,
    xp_until_next_level,
)
from support import load_seed  # noqa: E402


class XpMathTests(unittest.TestCase):
    def test_real_level_thresholds(self):
        self.assertEqual(level_from_xp(0), 1)
        self.assertEqual(level_from_xp(82), 1)
        self.assertEqual(level_from_xp(83), 2)
        self.assertEqual(level_from_xp(13_034_430), 98)
        self.assertEqual(level_from_xp(13_034_431), 99)
        self.assertEqual(level_from_xp(200_000_000), 99)
        self.assertEqual(level_from_xp(10**12), 99)
        self.assertEqual(xp_for_level(99), 13_034_431)

    def test_virtual_levels_and_xp_to_next(self):
        xp = 13_034_431
        entry = skill_entry("Attack", xp)
        self.assertEqual(entry["level"], 99)
        self.assertEqual(entry["virtualLevel"], 99)
        self.assertEqual(entry["xpToNextLevel"], 14_391_160 - xp)
        self.assertEqual(virtual_level_from_xp(200_000_000), 126)
        self.assertEqual(xp_until_next_level(MAX_SKILL_XP), 0)
        self.assertEqual(virtual_level_from_xp(200_000_001), 126)

    def test_negative_xp_rejected(self):
        with self.assertRaises(ValueError):
            level_from_xp(-1)

    def test_combat_level_baker_and_demo(self):
        baker = load_seed("bakerisbeter.json")
        demo = load_seed("demo.json")
        self.assertEqual(combat_level({s["name"]: level_from_xp(s["xp"]) for s in baker["skills"]}), 115)
        self.assertEqual(combat_level({s["name"]: level_from_xp(s["xp"]) for s in demo["skills"]}), 126)

    def test_combat_level_defaults(self):
        self.assertEqual(combat_level({}), 3)
        self.assertEqual(combat_level({"Attack": 99, "Strength": 99, "Defence": 99, "Hitpoints": 99, "Prayer": 99}), 126)

    def test_timestamp_normalization(self):
        self.assertEqual(parse_timestamp("2026-12-21 22:13:56.666973"), "2026-12-21T22:13:56.666Z")
        self.assertEqual(parse_timestamp("2026-12-21T22:13:56Z"), "2026-12-21T22:13:56.000Z")
        self.assertEqual(parse_timestamp("not a date", "fallback"), "fallback")


if __name__ == "__main__":
    unittest.main()
