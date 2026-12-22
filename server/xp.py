"""Old School RuneScape experience and combat-level calculations.

Thresholds match the OSRS experience table. The values are mirrored from
RuneProfile's open-source ``packages/runescape/src/xp.ts`` so local numbers match
the reference profile site exactly.
"""

from __future__ import annotations

MAX_SKILL_XP = 200_000_000
MAX_SKILL_LEVEL = 99
MAX_COMBAT_LEVEL = 126

# Index 0 is level 1 (0 xp); index 98 is level 99 (13,034,431 xp).
LEVELS_XP: tuple[int, ...] = (
    0, 83, 174, 276, 388, 512, 650, 801, 969, 1_154, 1_358, 1_584, 1_833, 2_107,
    2_411, 2_746, 3_115, 3_523, 3_973, 4_470, 5_018, 5_624, 6_291, 7_028, 7_842,
    8_740, 9_730, 10_824, 12_031, 13_363, 14_833, 16_456, 18_247, 20_224, 22_406,
    24_815, 27_473, 30_408, 33_648, 37_224, 41_171, 45_529, 50_339, 55_649,
    61_512, 67_983, 75_127, 83_014, 91_721, 101_333, 111_945, 123_660, 136_594,
    150_872, 166_636, 184_040, 203_254, 224_466, 247_886, 273_742, 302_288,
    333_804, 368_599, 407_015, 449_428, 496_254, 547_953, 605_032, 668_051,
    737_627, 814_445, 899_257, 992_895, 1_096_278, 1_210_421, 1_336_443,
    1_475_581, 1_629_200, 1_798_808, 1_986_068, 2_192_818, 2_421_087, 2_673_114,
    2_951_373, 3_258_594, 3_597_792, 3_972_294, 4_385_776, 4_842_295, 5_346_332,
    5_902_831, 6_517_253, 7_195_629, 7_944_614, 8_771_558, 9_684_577, 10_692_629,
    11_805_606, 13_034_431,
)

# Virtual levels 100-126.
VIRTUAL_LEVELS_XP: tuple[int, ...] = LEVELS_XP + (
    14_391_160, 15_889_109, 17_542_976, 19_368_992, 21_385_073,
    23_611_006, 26_068_632, 28_782_069, 31_777_943, 35_085_654,
    38_737_661, 42_769_801, 47_221_641, 52_136_869, 57_563_718,
    63_555_443, 70_170_840, 77_474_828, 85_539_082, 94_442_737,
    104_273_167, 115_126_838, 127_110_260, 140_341_028, 154_948_977,
    171_077_457, 188_884_740,
)

COMBAT_SKILLS: tuple[str, ...] = (
    "Attack", "Strength", "Defence", "Hitpoints", "Ranged", "Prayer", "Magic",
)


def level_from_xp(xp: int) -> int:
    """Return the (real) level for an XP total, capped at 99."""
    if xp < 0:
        raise ValueError("xp must be non-negative")
    if xp >= MAX_SKILL_XP:
        xp = MAX_SKILL_XP
    level = 1
    for index, threshold in enumerate(LEVELS_XP):
        if xp >= threshold:
            level = index + 1
        else:
            break
    return level


def virtual_level_from_xp(xp: int) -> int:
    """Return the virtual level (1-126) for an XP total."""
    if xp < 0:
        raise ValueError("xp must be non-negative")
    xp = min(xp, MAX_SKILL_XP)
    level = 1
    for index, threshold in enumerate(VIRTUAL_LEVELS_XP):
        if xp >= threshold:
            level = index + 1
        else:
            break
    return level


def xp_until_next_level(xp: int) -> int:
    """XP needed for the next virtual level; 0 at 200M XP."""
    if xp < 0:
        raise ValueError("xp must be non-negative")
    level = virtual_level_from_xp(xp)
    if level >= len(VIRTUAL_LEVELS_XP):
        return 0
    return max(0, VIRTUAL_LEVELS_XP[level] - xp)


def xp_for_level(level: int) -> int:
    """XP threshold for a real level (1-99)."""
    if level < 1 or level > MAX_SKILL_LEVEL:
        raise ValueError(f"level must be between 1 and {MAX_SKILL_LEVEL}")
    return LEVELS_XP[level - 1]


def combat_level(levels: dict[str, int]) -> int:
    """OSRS combat level formula.

    ``levels`` maps skill names to real levels. Missing combat skills use their
    level-1 defaults (Hitpoints defaults to 10).
    """
    attack = levels.get("Attack", 1)
    strength = levels.get("Strength", 1)
    defence = levels.get("Defence", 1)
    hitpoints = levels.get("Hitpoints", 10)
    ranged = levels.get("Ranged", 1)
    prayer = levels.get("Prayer", 1)
    magic = levels.get("Magic", 1)

    base = 0.25 * (defence + hitpoints + (prayer // 2))
    melee = 0.325 * (attack + strength)
    range_ = 0.325 * ((ranged * 3) // 2)
    mage = 0.325 * ((magic * 3) // 2)
    return min(MAX_COMBAT_LEVEL, int(base + max(melee, range_, mage)))


def skill_entry(name: str, xp: int) -> dict[str, int | str]:
    """Build the API's enriched skill entry."""
    return {
        "name": name,
        "xp": xp,
        "level": level_from_xp(xp),
        "virtualLevel": virtual_level_from_xp(xp),
        "xpToNextLevel": xp_until_next_level(xp),
    }
