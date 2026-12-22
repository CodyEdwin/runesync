"""Progress-diff logic: turn a sync snapshot into activity-feed events.

The rules mirror the semantics of the reference RuneProfile tracker: only
meaningful milestones are announced, bulk first-time imports do not flood the
feed, and identical repeated syncs never create duplicates.
"""

from __future__ import annotations

from typing import Any, Mapping

from .game_data import CA_TASK_EVENTS_MAX_PER_UPDATE, GameData
from .validation import SyncPayload
from .xp import MAX_SKILL_LEVEL, MAX_SKILL_XP, level_from_xp

LEVEL_UP_MILESTONES = (10, 20, 30, 40, 50, 60, 70, 80, 90, 95, 99)
XP_MILESTONES = tuple(range(15_000_000, MAX_SKILL_XP + 1, 5_000_000))
IGNORED_QUEST_IDS = frozenset({9643})  # Learning the Ropes — auto-completed for everyone
LATE_CLOG_INIT_MIN_CURRENT = 10
LATE_CLOG_INIT_MAX_NEW = 10


def derive_activities(
    old: Mapping[str, Any] | None,
    payload: SyncPayload,
    old_items: Mapping[int, int],
    game: GameData,
) -> list[dict[str, Any]]:
    """Return new activity events for an update to an existing profile.

    ``old`` is the stored profile row state; ``None`` means this is the first
    sync for the profile, in which case everything is baseline and no events
    are announced. Each returned item has ``type`` and ``data``.
    """
    if old is None:
        return []

    old_skills: Mapping[str, int] = old.get("skills", {})
    events: list[dict[str, Any]] = []

    # --- skills: level-up milestones and XP milestones ---------------------
    for skill in game.skills:
        old_xp = int(old_skills.get(skill, 0))
        new_xp = int(payload.skills.get(skill, 0))
        if new_xp <= old_xp:
            continue
        old_level = level_from_xp(old_xp)
        new_level = level_from_xp(new_xp)
        milestone = _highest_crossed(LEVEL_UP_MILESTONES, old_level, new_level)
        if milestone is not None:
            events.append({"type": "level_up", "data": {"name": skill, "level": milestone}})
        xp_milestone = _highest_crossed(XP_MILESTONES, old_xp, new_xp)
        if xp_milestone is not None:
            events.append({"type": "xp_milestone", "data": {"name": skill, "xp": xp_milestone}})

    # --- quests ------------------------------------------------------------
    old_quests: Mapping[str, Any] = old.get("quests", {})
    for quest_id_raw, new_state in sorted(payload.quests.items(), key=lambda kv: int(kv[0])):
        quest_id = int(quest_id_raw)
        if quest_id not in game.quests_by_id or quest_id in IGNORED_QUEST_IDS:
            continue
        old_state = int(old_quests.get(str(quest_id), old_quests.get(quest_id, 0)))
        if old_state != 2 and new_state == 2:
            events.append({"type": "quest_completed", "data": {"questId": quest_id}})

    # --- achievement diary tiers ------------------------------------------
    old_diaries = {
        (int(entry["areaId"]), int(entry["tierIndex"])): int(entry["completedCount"])
        for entry in old.get("diaries", [])
    }
    for entry in payload.diaries:
        area_id = int(entry["areaId"])
        tier = int(entry["tierIndex"])
        total = game.diary_tasks(area_id, tier)
        if total is None or total <= 0:
            continue
        was = old_diaries.get((area_id, tier), 0)
        now = int(entry["completedCount"])
        if was < total and now >= total:
            events.append(
                {
                    "type": "achievement_diary_tier_completed",
                    "data": {"areaId": area_id, "tier": tier},
                }
            )

    # --- combat achievements ----------------------------------------------
    old_varps: Mapping[str, Any] = old.get("caVarps", {})
    old_progress = game.ca_progress(old_varps, int(old.get("accountType", payload.account_type)), old.get("gimGroupSize"))
    new_progress = game.ca_progress(payload.ca_varps, payload.account_type, payload.gim_group_size)
    newly_completed = sorted(
        index
        for index in (new_progress["completedSet"] - old_progress["completedSet"])
        if index in game.ca_tasks_by_index
    )
    if 0 < len(newly_completed) <= CA_TASK_EVENTS_MAX_PER_UPDATE:
        for index in newly_completed:
            events.append(
                {"type": "combat_achievement_task_completed", "data": {"taskIndex": index}}
            )
    old_tier = old_progress["tierReached"]
    new_tier = new_progress["tierReached"]
    if new_tier is not None and new_tier != old_tier and new_progress["totalPoints"] > old_progress["totalPoints"]:
        events.append({"type": "combat_achievement_tier_reached", "data": {"tierId": new_tier}})

    # --- collection log ----------------------------------------------------
    existing_items = {int(item_id) for item_id, qty in old_items.items() if int(qty) > 0}
    new_item_ids = sorted(item_id for item_id in payload.items if item_id not in existing_items)
    is_late_clog_init = (
        len(existing_items) < LATE_CLOG_INIT_MIN_CURRENT and len(new_item_ids) > LATE_CLOG_INIT_MAX_NEW
    )
    if not is_late_clog_init:
        for item_id in new_item_ids:
            events.append({"type": "new_item_obtained", "data": {"itemId": item_id}})

    # --- maxed -------------------------------------------------------------
    new_levels = {skill: level_from_xp(int(payload.skills.get(skill, 0))) for skill in game.skills}
    new_total_level = sum(new_levels.values())
    old_max_levels = sum(1 for skill in game.skills if level_from_xp(int(old_skills.get(skill, 0))) >= MAX_SKILL_LEVEL)
    new_max_levels = sum(1 for level in new_levels.values() if level >= MAX_SKILL_LEVEL)
    if new_max_levels > old_max_levels and new_total_level >= MAX_SKILL_LEVEL * len(game.skills):
        events.append({"type": "maxed", "data": {}})

    # --- valuable drops (event-style, already validated) -------------------
    for drop in payload.valuable_drops:
        events.append(
            {
                "type": "valuable_drop",
                "data": {
                    "itemId": int(drop["itemId"]),
                    "value": int(drop["value"]),
                    "quantity": int(drop.get("quantity", 1)),
                },
            }
        )

    return events


def _highest_crossed(milestones: tuple[int, ...], old_value: int, new_value: int) -> int | None:
    if new_value <= old_value:
        return None
    crossed = [milestone for milestone in milestones if old_value < milestone <= new_value]
    return crossed[-1] if crossed else None
