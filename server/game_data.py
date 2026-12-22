"""Game-data definitions shared by the backend and served to the frontend.

The source of truth is ``web/data/game.json``, generated from RuneProfile's
open-source game data (see ``docs/ATTRIBUTION.md``). This module indexes that
file and implements the combat-achievement varp decoding and eligibility rules.
"""

from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Iterable, Mapping

GIM_ACCOUNT_TYPE_IDS = frozenset({4, 5, 6})
GIM_MAX_GROUP_SIZE = 5
CA_TASK_EVENTS_MAX_PER_UPDATE = 20


@dataclass(frozen=True)
class GameData:
    raw: dict[str, Any]
    skills: tuple[str, ...]
    quests: tuple[dict[str, Any], ...]
    quests_by_id: dict[int, dict[str, Any]]
    quest_types: dict[str, int]
    quest_states: dict[str, int]
    diaries: tuple[dict[str, Any], ...]
    diaries_by_id: dict[int, dict[str, Any]]
    diary_tier_names: tuple[str, ...]
    ca_tiers: tuple[dict[str, Any], ...]
    ca_varps: tuple[int, ...]
    ca_tasks: tuple[dict[str, Any], ...]
    ca_tasks_by_index: dict[int, dict[str, Any]]
    ca_bosses: tuple[str, ...]
    clog_tabs: tuple[dict[str, Any], ...]
    clog_items: dict[int, str]
    item_lookup: dict[str, int]
    account_types: tuple[dict[str, Any], ...]

    # ------------------------------------------------------------------ load
    @classmethod
    def load(cls, path: Path) -> "GameData":
        raw = json.loads(path.read_text(encoding="utf-8"))
        quests = tuple(raw["quests"])
        diaries = tuple(raw["diaries"])
        ca_tasks = tuple(raw["caTasks"])
        clog_tabs = tuple(raw["clogTabs"])
        clog_items = {int(key): name for key, name in raw["clogItems"].items()}
        # A name that maps to multiple items cannot be resolved from a chat
        # notification, so it is deliberately omitted from the reverse lookup.
        by_name: dict[str, int | None] = {}
        for item_id, name in clog_items.items():
            key = name.strip().lower()
            by_name[key] = item_id if key not in by_name else None
        item_lookup = {name: item_id for name, item_id in by_name.items() if item_id is not None}
        return cls(
            raw=raw,
            skills=tuple(raw["skills"]),
            quests=quests,
            quests_by_id={int(q["id"]): q for q in quests},
            quest_types={k: int(v) for k, v in raw["questTypes"].items()},
            quest_states={k: int(v) for k, v in raw["questStates"].items()},
            diaries=diaries,
            diaries_by_id={int(d["id"]): d for d in diaries},
            diary_tier_names=tuple(raw["diaryTierNames"]),
            ca_tiers=tuple(raw["caTiers"]),
            ca_varps=tuple(int(v) for v in raw["caVarps"]),
            ca_tasks=ca_tasks,
            ca_tasks_by_index={int(t["index"]): t for t in ca_tasks},
            ca_bosses=tuple(raw["caBosses"]),
            clog_tabs=clog_tabs,
            clog_items=clog_items,
            item_lookup=item_lookup,
            account_types=tuple(raw["accountTypes"]),
        )

    # --------------------------------------------------------------- account
    def account_type(self, account_type_id: int) -> dict[str, Any]:
        for entry in self.account_types:
            if int(entry["id"]) == account_type_id:
                return dict(entry)
        return {"id": 0, "key": "normal", "name": "Normal"}

    @staticmethod
    def resolve_account_type(ironman_varbit: int, hardcore_main: int = 0) -> int:
        if ironman_varbit == 0 and hardcore_main == 1:
            return 7
        return ironman_varbit if 0 <= ironman_varbit <= 7 else 0

    # ---------------------------------------------------------- quests/diaries
    def diary_tasks(self, area_id: int, tier_index: int) -> int | None:
        diary = self.diaries_by_id.get(area_id)
        if diary is None or not (0 <= tier_index < len(diary["tiers"])):
            return None
        return int(diary["tiers"][tier_index])

    def max_quest_points(self) -> int:
        return sum(int(q["points"]) for q in self.quests if int(q["points"]) > 0)

    # -------------------------------------------------- combat achievements
    def is_ca_task_exempt(
        self, task: Mapping[str, Any], account_type_id: int, gim_group_size: int | None
    ) -> bool:
        max_group = task.get("gimExemptMaxGroupSize")
        if max_group is None:
            return False
        if account_type_id not in GIM_ACCOUNT_TYPE_IDS:
            return False
        if gim_group_size is None:
            return int(max_group) >= GIM_MAX_GROUP_SIZE
        if gim_group_size < 2 or gim_group_size > GIM_MAX_GROUP_SIZE:
            return False
        return gim_group_size <= int(max_group)

    def ca_tasks_for_account(self, account_type_id: int, gim_group_size: int | None) -> list[dict[str, Any]]:
        return [
            t
            for t in self.ca_tasks
            if not self.is_ca_task_exempt(t, account_type_id, gim_group_size)
        ]

    def decode_ca_varps(self, varps: Mapping[str, int]) -> set[int]:
        """Decode bit-packed CA varps into completed task indices."""
        completed: set[int] = set()
        for position, varp_id in enumerate(self.ca_varps):
            raw = varps.get(str(varp_id), varps.get(varp_id, 0)) if isinstance(varps, Mapping) else 0
            value = int(raw or 0) & 0xFFFFFFFF
            if value == 0:
                continue
            for bit in range(32):
                if value & (1 << bit):
                    completed.add(position * 32 + bit)
        return completed

    def ca_progress(
        self, varps: Mapping[str, int], account_type_id: int, gim_group_size: int | None
    ) -> dict[str, Any]:
        """Compute completed tasks, per-tier counts, points and tier thresholds."""
        tasks = self.ca_tasks_for_account(account_type_id, gim_group_size)
        completed_all = self.decode_ca_varps(varps)
        completed_tasks = [t for t in tasks if int(t["index"]) in completed_all]
        completed_indices = sorted(int(t["index"]) for t in completed_tasks)

        points_by_tier: dict[int, int] = {int(tier["id"]): 0 for tier in self.ca_tiers}
        counts_by_tier: dict[int, int] = {int(tier["id"]): 0 for tier in self.ca_tiers}
        totals_by_tier: dict[int, int] = {int(tier["id"]): 0 for tier in self.ca_tiers}
        for task in tasks:
            tier_id = int(task["tierId"])
            totals_by_tier[tier_id] = totals_by_tier.get(tier_id, 0) + 1
        total_points = 0
        for task in completed_tasks:
            tier_id = int(task["tierId"])
            counts_by_tier[tier_id] = counts_by_tier.get(tier_id, 0) + 1
            points_by_tier[tier_id] = points_by_tier.get(tier_id, 0) + tier_id
            total_points += tier_id

        thresholds: list[dict[str, int]] = []
        cumulative = 0
        for tier in self.ca_tiers:
            tier_id = int(tier["id"])
            # Threshold to unlock a tier is the cumulative value of *all* tasks
            # in every tier up to and including it, not just completed ones.
            cumulative += totals_by_tier.get(tier_id, 0) * tier_id
            thresholds.append({"id": tier_id, "points": cumulative})

        tier_reached: int | None = None
        for threshold in thresholds:
            if total_points >= threshold["points"]:
                tier_reached = threshold["id"]

        tiers = [
            {
                "id": int(tier["id"]),
                "name": tier["name"],
                "completedCount": counts_by_tier.get(int(tier["id"]), 0),
                "tasksCount": totals_by_tier.get(int(tier["id"]), 0),
            }
            for tier in self.ca_tiers
        ]
        return {
            "completedIndices": completed_indices,
            "completedSet": completed_all,
            "tiers": tiers,
            "thresholds": thresholds,
            "totalPoints": total_points,
            "tierReached": tier_reached,
        }

    # ----------------------------------------------------------- collection log
    def clog_page(self, name: str) -> dict[str, Any] | None:
        key = name.strip().lower()
        for tab in self.clog_tabs:
            for page in tab["pages"]:
                if page["name"].lower() == key:
                    return page
        return None

    def clog_item_name(self, item_id: int) -> str:
        return self.clog_items.get(int(item_id), f"Item #{item_id}")

    def manifest(self, version: str) -> dict[str, Any]:
        """Compact manifest consumed by the RuneLite plugin."""
        diaries = []
        for diary in self.diaries:
            diaries.append(
                {
                    "areaId": int(diary["id"]),
                    "name": diary["name"],
                    "taskCounts": [int(n) for n in diary["tiers"]],
                }
            )
        return {
            "version": version,
            "schemaVersion": 1,
            "skills": list(self.skills),
            "questIds": [int(q["id"]) for q in self.quests],
            "combatAchievementVarps": list(self.ca_varps),
            "diaries": diaries,
            "valuableDropThreshold": 1_000_000,
            "itemLookup": dict(sorted(self.item_lookup.items())),
        }


def load_game_data(path: Path) -> GameData:
    return GameData.load(path)


def iter_known_activity_types() -> Iterable[str]:
    return (
        "level_up",
        "xp_milestone",
        "new_item_obtained",
        "achievement_diary_tier_completed",
        "combat_achievement_tier_reached",
        "combat_achievement_tier_completed",
        "combat_achievement_task_completed",
        "quest_completed",
        "maxed",
        "valuable_drop",
    )
