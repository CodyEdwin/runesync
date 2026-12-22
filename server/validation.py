"""Validation of plugin sync payloads.

Every value that reaches the database goes through this module. The aim is to
accept the plugin's snapshot format, tolerate harmless additions/unknown game
IDs (so the server keeps working after a game update), and reject malformed,
oversized or type-confused input with a clear field-level error.
"""

from __future__ import annotations

import math
import re
from dataclasses import dataclass, field
from typing import Any, Mapping

from .errors import ValidationError
from .game_data import GameData
from .util import parse_timestamp
from .xp import MAX_SKILL_XP

USERNAME_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9 _-]{0,11}$")
TOKEN_RE = re.compile(r"^[A-Za-z0-9_.:-]{1,64}$")
EVENT_ID_RE = re.compile(r"^[A-Za-z0-9_.:-]{8,64}$")
CONTROL_RE = re.compile(r"[\x00-\x1f\x7f]")

MAX_ITEMS = 2000
MAX_ACTIVITY_DROPS = 100
MAX_VAALUABLE_VALUE = 2_147_483_647
MAX_TRACKER_ITEM_VALUE = 1_000_000_000_000
MAX_LOOT_EVENTS = 200
MAX_LOOT_HISTORY = 500
MAX_LOOT_EVENT_ITEMS = 80
MAX_BANK_ITEMS = 1500
EQUIPMENT_SLOT_KEYS = frozenset({"head", "cape", "amulet", "weapon", "body", "shield", "arms", "legs", "gloves", "boots", "ring", "ammo"})
SOURCE_TYPES = frozenset({"NPC", "EVENT", "PICKPOCKET", "PLAYER", "UNKNOWN"})


@dataclass
class SyncPayload:
    username: str
    username_key: str
    account_type: int
    clan: dict[str, Any] | None
    group_name: str | None
    gim_group_size: int | None
    event_source: str
    client_version: str | None
    sync_id: str | None
    skills: dict[str, int]
    quests: dict[str, int]
    diaries: list[dict[str, int]]
    ca_varps: dict[str, int]
    kill_counts: dict[str, int]
    personal_bests: dict[str, float]
    items: dict[int, int]
    valuable_drops: list[dict[str, int]]
    equipment: dict[str, dict[str, Any]] | None = None
    loot_events: list[dict[str, Any]] = field(default_factory=list)
    loot_history: list[dict[str, Any]] = field(default_factory=list)
    bank: dict[str, Any] | None = None
    warnings: list[str] = field(default_factory=list)


def _is_int(value: Any) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def _is_number(value: Any) -> bool:
    return (isinstance(value, (int, float)) and not isinstance(value, bool) and math.isfinite(value))


def _int_in_range(value: Any, field_name: str, low: int, high: int) -> int:
    if not _is_int(value):
        raise ValidationError(f"{field_name} must be an integer", field=field_name)
    if not (low <= value <= high):
        raise ValidationError(f"{field_name} must be between {low} and {high}", field=field_name)
    return int(value)


def _clean_text(value: Any, field_name: str, max_len: int) -> str:
    if not isinstance(value, str):
        raise ValidationError(f"{field_name} must be a string", field=field_name)
    cleaned = CONTROL_RE.sub("", value).strip()
    if len(cleaned) > max_len:
        raise ValidationError(f"{field_name} must be at most {max_len} characters", field=field_name)
    return cleaned


def _optional_text(value: Any, field_name: str, max_len: int) -> str | None:
    if value is None:
        return None
    cleaned = _clean_text(value, field_name, max_len)
    return cleaned or None


def _parse_int_key(raw: Any) -> int | None:
    if _is_int(raw):
        return int(raw)
    if isinstance(raw, str) and raw.strip().lstrip("-").isdigit():
        try:
            return int(raw.strip())
        except ValueError:
            return None
    return None


def validate_username(value: Any) -> tuple[str, str]:
    if not isinstance(value, str):
        raise ValidationError("username is required", field="username")
    username = value.strip()
    if not username or len(username) > 12 or not USERNAME_RE.fullmatch(username):
        raise ValidationError(
            "username must be 1-12 characters: letters, digits, spaces, '_' or '-'",
            field="username",
        )
    return username, username.casefold()


def validate_sync_payload(raw: Any, game: GameData) -> SyncPayload:
    if not isinstance(raw, Mapping):
        raise ValidationError("Request body must be a JSON object")
    if len(raw) > 50:
        raise ValidationError("Request body has too many top-level fields")

    username, username_key = validate_username(raw.get("username"))
    warnings: list[str] = []

    account_type_raw = raw.get("accountType", 0)
    account_type = _int_in_range(account_type_raw, "accountType", 0, 7)
    hardcore_main = raw.get("hardcoreMain", 0)
    if hardcore_main is not None:
        hardcore_main = _int_in_range(hardcore_main, "hardcoreMain", 0, 1)
    else:
        hardcore_main = 0
    account_type = game.resolve_account_type(account_type, hardcore_main)

    clan_raw = raw.get("clan")
    clan: dict[str, Any] | None = None
    if clan_raw is not None:
        if not isinstance(clan_raw, Mapping):
            raise ValidationError("clan must be an object or null", field="clan")
        clan_name = _clean_text(clan_raw.get("name", ""), "clan.name", 32)
        if clan_name:
            clan = {
                "name": clan_name,
                "rank": _int_in_range(clan_raw.get("rank", 0), "clan.rank", -1, 100_000),
                "icon": _int_in_range(clan_raw.get("icon", -1), "clan.icon", -1, 100_000),
                "title": _clean_text(clan_raw.get("title", ""), "clan.title", 32),
            }

    group_name = _optional_text(raw.get("groupName"), "groupName", 32)
    gim_raw = raw.get("gimGroupSize")
    gim_group_size = None
    if gim_raw is not None:
        gim_group_size = _int_in_range(gim_raw, "gimGroupSize", 0, 5)

    event_source_raw = raw.get("eventSource", "plugin")
    if not isinstance(event_source_raw, str) or not TOKEN_RE.fullmatch(event_source_raw):
        event_source = "plugin"
    else:
        event_source = event_source_raw
    client_version = _optional_text(raw.get("clientVersion"), "clientVersion", 32)
    sync_id = _optional_text(raw.get("syncId"), "syncId", 64)
    if sync_id is not None and not re.fullmatch(r"[A-Za-z0-9_.:-]{8,64}", sync_id):
        raise ValidationError("syncId has an invalid format", field="syncId")

    # --- skills -----------------------------------------------------------
    skills_raw = raw.get("skills")
    if not isinstance(skills_raw, Mapping) or not skills_raw:
        raise ValidationError("skills must be a non-empty object of skill name to XP", field="skills")
    if len(skills_raw) > 64:
        raise ValidationError("skills has too many entries", field="skills")
    skills: dict[str, int] = {name: 0 for name in game.skills}
    known_skills = set(game.skills)
    seen_skill = False
    for name, xp_raw in skills_raw.items():
        if not isinstance(name, str):
            raise ValidationError("skills keys must be strings", field="skills")
        if name not in known_skills:
            warnings.append(f"ignored unknown skill {name!r}")
            continue
        skills[name] = _int_in_range(xp_raw, f"skills.{name}", 0, MAX_SKILL_XP)
        seen_skill = True
    if not seen_skill:
        raise ValidationError("skills contains no known skills", field="skills")

    # --- quests -----------------------------------------------------------
    quests_raw = raw.get("quests", {})
    if quests_raw is None:
        quests_raw = {}
    if not isinstance(quests_raw, Mapping):
        raise ValidationError("quests must be an object of quest id to state", field="quests")
    if len(quests_raw) > 2000:
        raise ValidationError("quests has too many entries", field="quests")
    quests: dict[str, int] = {}
    for key, state_raw in quests_raw.items():
        quest_id = _parse_int_key(key)
        if quest_id is None:
            raise ValidationError("quests keys must be numeric quest ids", field="quests")
        state = _int_in_range(state_raw, f"quests.{quest_id}", 0, 2)
        if quest_id not in game.quests_by_id:
            continue
        quests[str(quest_id)] = state

    # --- achievement diaries ---------------------------------------------
    diaries_raw = raw.get("achievementDiaryTiers", [])
    if diaries_raw is None:
        diaries_raw = []
    if not isinstance(diaries_raw, list):
        raise ValidationError("achievementDiaryTiers must be an array", field="achievementDiaryTiers")
    if len(diaries_raw) > 200:
        raise ValidationError("achievementDiaryTiers has too many entries", field="achievementDiaryTiers")
    diary_map: dict[tuple[int, int], int] = {}
    for index, entry in enumerate(diaries_raw):
        if not isinstance(entry, Mapping):
            raise ValidationError(f"achievementDiaryTiers[{index}] must be an object", field="achievementDiaryTiers")
        area_id = _int_in_range(entry.get("areaId"), f"achievementDiaryTiers[{index}].areaId", 0, 1000)
        tier_index = _int_in_range(entry.get("tierIndex"), f"achievementDiaryTiers[{index}].tierIndex", 0, 3)
        completed = _int_in_range(entry.get("completedCount"), f"achievementDiaryTiers[{index}].completedCount", 0, 1000)
        max_tasks = game.diary_tasks(area_id, tier_index)
        if max_tasks is None:
            warnings.append(f"ignored unknown achievement diary area {area_id}")
            continue
        if completed > max_tasks:
            raise ValidationError(
                f"achievementDiaryTiers[{index}].completedCount cannot exceed {max_tasks}",
                field="achievementDiaryTiers",
            )
        diary_map[(area_id, tier_index)] = completed
    diaries = [
        {"areaId": area_id, "tierIndex": tier_index, "completedCount": completed}
        for (area_id, tier_index), completed in sorted(diary_map.items())
    ]

    # --- combat achievement varps ---------------------------------------
    varps_raw = raw.get("combatAchievementVarps", {})
    if varps_raw is None:
        varps_raw = {}
    if not isinstance(varps_raw, Mapping):
        raise ValidationError("combatAchievementVarps must be an object", field="combatAchievementVarps")
    if len(varps_raw) > 200:
        raise ValidationError("combatAchievementVarps has too many entries", field="combatAchievementVarps")
    known_varps = set(game.ca_varps)
    ca_varps: dict[str, int] = {str(varp): 0 for varp in game.ca_varps}
    for key, value_raw in varps_raw.items():
        varp_id = _parse_int_key(key)
        if varp_id is None:
            raise ValidationError("combatAchievementVarps keys must be numeric", field="combatAchievementVarps")
        if not _is_int(value_raw):
            raise ValidationError(f"combatAchievementVarps.{key} must be an integer", field="combatAchievementVarps")
        if varp_id not in known_varps:
            continue
        if not (-2_147_483_648 <= value_raw <= 4_294_967_295):
            raise ValidationError(f"combatAchievementVarps.{key} is out of range", field="combatAchievementVarps")
        ca_varps[str(varp_id)] = int(value_raw) & 0xFFFFFFFF

    # --- kill counts / personal bests -----------------------------------
    kill_counts = _validate_boss_map(raw.get("killCounts"), "killCounts", game, integer=True, limit=500)
    personal_bests = _validate_boss_map(raw.get("personalBests"), "personalBests", game, integer=False, limit=500)

    # --- collection log items -------------------------------------------
    items_raw = raw.get("items", {})
    if items_raw is None:
        items_raw = {}
    if not isinstance(items_raw, Mapping):
        raise ValidationError("items must be an object of item id to quantity", field="items")
    if len(items_raw) > MAX_ITEMS + 2000:
        raise ValidationError("items has too many entries", field="items")
    items: dict[int, int] = {}
    ignored_items = 0
    for raw_id, qty_raw in items_raw.items():
        item_id = _parse_int_key(raw_id)
        if item_id is None:
            raise ValidationError("items keys must be numeric item ids", field="items")
        if not _is_int(qty_raw):
            raise ValidationError(f"items.{raw_id} must be an integer quantity", field="items")
        if qty_raw <= 0:
            continue
        if qty_raw > 1_000_000:
            raise ValidationError(f"items.{raw_id} quantity is too large", field="items")
        if item_id not in game.clog_items:
            ignored_items += 1
            continue
        if len(items) >= MAX_ITEMS:
            raise ValidationError("items has too many known entries", field="items")
        items[item_id] = int(qty_raw)
    if ignored_items:
        warnings.append(f"ignored {ignored_items} collection log item(s) not in the game-data snapshot")

    # --- valuable drops (new events from this sync) ---------------------
    drops_raw = raw.get("valuableDrops", [])
    if drops_raw is None:
        drops_raw = []
    if not isinstance(drops_raw, list):
        raise ValidationError("valuableDrops must be an array", field="valuableDrops")
    if len(drops_raw) > MAX_ACTIVITY_DROPS:
        raise ValidationError(f"valuableDrops may contain at most {MAX_ACTIVITY_DROPS} entries", field="valuableDrops")
    drops: list[dict[str, int]] = []
    for index, entry in enumerate(drops_raw):
        if not isinstance(entry, Mapping):
            raise ValidationError(f"valuableDrops[{index}] must be an object", field="valuableDrops")
        item_id = _int_in_range(entry.get("itemId"), f"valuableDrops[{index}].itemId", 0, 10_000_000)
        value = _int_in_range(entry.get("value"), f"valuableDrops[{index}].value", 0, MAX_VAALUABLE_VALUE)
        quantity = _int_in_range(entry.get("quantity", 1), f"valuableDrops[{index}].quantity", 1, 10_000)
        if value < 1_000_000:
            continue
        drops.append({"itemId": item_id, "value": value, "quantity": quantity})

    equipment = _validate_equipment(raw.get("equipment"), warnings)
    loot_events = _validate_loot_events(raw.get("lootEvents"), warnings)
    loot_history = _validate_loot_history(raw.get("lootHistory"), warnings)
    bank = _validate_bank(raw.get("bank"), warnings)

    return SyncPayload(
        username=username,
        username_key=username_key,
        account_type=account_type,
        clan=clan,
        group_name=group_name,
        gim_group_size=gim_group_size,
        event_source=event_source,
        client_version=client_version,
        sync_id=sync_id,
        skills=skills,
        quests=quests,
        diaries=diaries,
        ca_varps=ca_varps,
        kill_counts=kill_counts,
        personal_bests=personal_bests,
        items=items,
        valuable_drops=drops,
        equipment=equipment,
        loot_events=loot_events,
        loot_history=loot_history,
        bank=bank,
        warnings=warnings,
    )


def _validate_tracker_items(
    raw: Any,
    field_name: str,
    *,
    max_entries: int,
    allow_meta: bool = True,
) -> list[dict[str, Any]]:
    """Normalize a tracker item list (or ``{id: qty}`` map) into ``[{id, quantity, ...}]``."""
    result: list[dict[str, Any]] = []
    if isinstance(raw, Mapping):
        if len(raw) > max_entries:
            raise ValidationError(f"{field_name} has too many entries", field=field_name)
        for raw_id, qty in raw.items():
            item_id = _parse_int_key(raw_id)
            if item_id is None or item_id <= 0 or item_id > 10_000_000:
                raise ValidationError(f"{field_name} keys must be valid item ids", field=field_name)
            if not _is_int(qty):
                raise ValidationError(f"{field_name}.{raw_id} must be an integer quantity", field=field_name)
            if qty <= 0:
                continue
            if qty > 1_000_000_000:
                raise ValidationError(f"{field_name}.{raw_id} quantity is too large", field=field_name)
            result.append({"id": item_id, "quantity": int(qty)})
        return result
    if not isinstance(raw, list):
        raise ValidationError(f"{field_name} must be an array of items", field=field_name)
    if len(raw) > max_entries:
        raise ValidationError(f"{field_name} has too many entries", field=field_name)
    for index, entry in enumerate(raw):
        if not isinstance(entry, Mapping):
            raise ValidationError(f"{field_name}[{index}] must be an object", field=field_name)
        item_id = _int_in_range(entry.get("id", entry.get("itemId")), f"{field_name}[{index}].id", 1, 10_000_000)
        quantity = _int_in_range(entry.get("quantity", entry.get("qty")), f"{field_name}[{index}].quantity", 1, 1_000_000_000)
        item: dict[str, Any] = {"id": item_id, "quantity": quantity}
        if allow_meta:
            if entry.get("name") is not None:
                name = _clean_text(entry.get("name"), f"{field_name}[{index}].name", 80)
                if name:
                    item["name"] = name
            if entry.get("unitValue") is not None:
                item["unitValue"] = _int_in_range(entry.get("unitValue"), f"{field_name}[{index}].unitValue", 0, MAX_TRACKER_ITEM_VALUE)
            if entry.get("alch") is not None:
                item["alch"] = _int_in_range(entry.get("alch"), f"{field_name}[{index}].alch", 0, 2_147_483_647)
        result.append(item)
    return result


def _validate_equipment(raw: Any, warnings: list[str]) -> dict[str, dict[str, Any]] | None:
    if raw is None:
        return None
    equipment: dict[str, dict[str, Any]] = {}
    if isinstance(raw, Mapping):
        entries = []
        for slot, value in raw.items():
            if isinstance(value, Mapping):
                entries.append({"slot": slot, **value})
            else:
                entries.append({"slot": slot, "itemId": value})
    elif isinstance(raw, list):
        entries = raw
    else:
        raise ValidationError("equipment must be an array of equipped items", field="equipment")
    if len(entries) > 40:
        raise ValidationError("equipment has too many entries", field="equipment")
    for index, entry in enumerate(entries):
        if not isinstance(entry, Mapping):
            raise ValidationError(f"equipment[{index}] must be an object", field="equipment")
        slot = entry.get("slot")
        if not isinstance(slot, str):
            raise ValidationError(f"equipment[{index}].slot must be a string", field="equipment")
        slot_key = slot.strip().lower()
        raw_id = entry.get("itemId", entry.get("id"))
        if raw_id in (None, 0):
            continue
        if not isinstance(slot_key, str) or slot_key not in EQUIPMENT_SLOT_KEYS:
            warnings.append(f"ignored unknown equipment slot {slot!r}")
            continue
        item_id = _int_in_range(raw_id, f"equipment[{index}].itemId", 1, 10_000_000)
        item: dict[str, Any] = {"itemId": item_id}
        if entry.get("name") is not None:
            name = _clean_text(entry.get("name"), f"equipment[{index}].name", 80)
            if name:
                item["name"] = name
        if entry.get("unitValue") is not None:
            item["unitValue"] = _int_in_range(entry.get("unitValue"), f"equipment[{index}].unitValue", 0, MAX_TRACKER_ITEM_VALUE)
        if entry.get("alch") is not None:
            item["alch"] = _int_in_range(entry.get("alch"), f"equipment[{index}].alch", 0, 2_147_483_647)
        equipment[slot_key] = item
    return equipment


def _validate_source_type(value: Any, field_name: str) -> str:
    if value is None:
        return "NPC"
    if not isinstance(value, str):
        raise ValidationError(f"{field_name} must be a string", field=field_name)
    normalized = value.strip().upper()
    return normalized if normalized in SOURCE_TYPES else "UNKNOWN"


def _validate_loot_events(raw: Any, warnings: list[str]) -> list[dict[str, Any]]:
    if raw is None:
        return []
    if not isinstance(raw, list):
        raise ValidationError("lootEvents must be an array", field="lootEvents")
    if len(raw) > MAX_LOOT_EVENTS:
        raise ValidationError(f"lootEvents may contain at most {MAX_LOOT_EVENTS} entries", field="lootEvents")
    events: list[dict[str, Any]] = []
    total_items = 0
    for index, entry in enumerate(raw):
        if not isinstance(entry, Mapping):
            raise ValidationError(f"lootEvents[{index}] must be an object", field="lootEvents")
        source = _clean_text(entry.get("source", entry.get("name")), f"lootEvents[{index}].source", 100)
        if not source:
            raise ValidationError(f"lootEvents[{index}].source is required", field="lootEvents")
        event_id = entry.get("eventId")
        if event_id is not None:
            if not isinstance(event_id, str) or not EVENT_ID_RE.fullmatch(event_id):
                raise ValidationError(f"lootEvents[{index}].eventId has an invalid format", field="lootEvents")
        items = _validate_tracker_items(entry.get("items", []), f"lootEvents[{index}].items", max_entries=MAX_LOOT_EVENT_ITEMS)
        total_items += len(items)
        if total_items > 2000:
            raise ValidationError("lootEvents contain too many items in total", field="lootEvents")
        if not items:
            warnings.append(f"dropped empty loot event for {source!r}")
            continue
        event: dict[str, Any] = {
            "event_id": event_id,
            "source": source,
            "source_type": _validate_source_type(entry.get("sourceType"), f"lootEvents[{index}].sourceType"),
            "combat_level": _int_in_range(entry.get("combatLevel", 0), f"lootEvents[{index}].combatLevel", -1, 10_000),
            "amount": _int_in_range(entry.get("amount", 1), f"lootEvents[{index}].amount", 1, 100_000),
            "items": items,
            "created_at": parse_timestamp(entry.get("createdAt"), None),
        }
        events.append(event)
    return events


def _validate_loot_history(raw: Any, warnings: list[str]) -> list[dict[str, Any]]:
    if raw is None:
        return []
    if not isinstance(raw, list):
        raise ValidationError("lootHistory must be an array", field="lootHistory")
    if len(raw) > MAX_LOOT_HISTORY:
        raise ValidationError(f"lootHistory may contain at most {MAX_LOOT_HISTORY} entries", field="lootHistory")
    history: list[dict[str, Any]] = []
    for index, entry in enumerate(raw):
        if not isinstance(entry, Mapping):
            raise ValidationError(f"lootHistory[{index}] must be an object", field="lootHistory")
        source = _clean_text(entry.get("source", entry.get("name")), f"lootHistory[{index}].source", 100)
        if not source:
            raise ValidationError(f"lootHistory[{index}].source is required", field="lootHistory")
        kills = _int_in_range(entry.get("kills", 0), f"lootHistory[{index}].kills", 0, 1_000_000_000)
        items = _validate_tracker_items(entry.get("items", []), f"lootHistory[{index}].items", max_entries=500)
        if kills <= 0 and not items:
            warnings.append(f"dropped empty loot history entry for {source!r}")
            continue
        history.append(
            {
                "source": source,
                "source_type": _validate_source_type(entry.get("sourceType"), f"lootHistory[{index}].sourceType"),
                "kills": kills,
                "items": items,
                "first_at": parse_timestamp(entry.get("firstAt"), None) if entry.get("firstAt") else None,
                "last_at": parse_timestamp(entry.get("lastAt"), None) if entry.get("lastAt") else None,
            }
        )
    return history


def _validate_bank(raw: Any, warnings: list[str]) -> dict[str, Any] | None:
    if raw is None:
        return None
    if not isinstance(raw, Mapping):
        raise ValidationError("bank must be an object", field="bank")
    items = _validate_tracker_items(raw.get("items", []), "bank.items", max_entries=MAX_BANK_ITEMS)
    merged: dict[int, dict[str, Any]] = {}
    for item in items:
        iid = item["id"]
        if iid in merged:
            merged[iid]["quantity"] = min(1_000_000_000, merged[iid]["quantity"] + item["quantity"])
        else:
            merged[iid] = item
    if not merged and not raw.get("allowEmpty"):
        warnings.append("bank snapshot was empty and ignored")
        return None
    captured_at = parse_timestamp(raw.get("capturedAt"), None) if raw.get("capturedAt") else None
    return {"items": list(merged.values()), "captured_at": captured_at}


def _validate_boss_map(
    raw: Any, field_name: str, game: GameData, *, integer: bool, limit: int
) -> dict[str, Any]:
    if raw is None:
        return {}
    if not isinstance(raw, Mapping):
        raise ValidationError(f"{field_name} must be an object", field=field_name)
    if len(raw) > limit:
        raise ValidationError(f"{field_name} has too many entries", field=field_name)
    result: dict[str, Any] = {}
    for key, value in raw.items():
        if not isinstance(key, str):
            raise ValidationError(f"{field_name} keys must be strings", field=field_name)
        cleaned_key = CONTROL_RE.sub("", key).strip().lower()
        if not cleaned_key or len(cleaned_key) > 80:
            raise ValidationError(f"{field_name} keys must be 1-80 characters", field=field_name)
        if integer:
            if not _is_int(value):
                raise ValidationError(f"{field_name}.{cleaned_key} must be an integer", field=field_name)
            if value < 0 or value > 2_147_483_647:
                raise ValidationError(f"{field_name}.{cleaned_key} is out of range", field=field_name)
            if value > 0:
                result[cleaned_key] = int(value)
        else:
            if not _is_number(value):
                raise ValidationError(f"{field_name}.{cleaned_key} must be a number", field=field_name)
            if value <= 0 or value > 1_000_000_000:
                raise ValidationError(f"{field_name}.{cleaned_key} is out of range", field=field_name)
            result[cleaned_key] = round(float(value), 3)
    return result
