"""Business logic: build profile payloads, process syncs, hiscores and activities."""

from __future__ import annotations

import json
import threading
import time
from typing import Any, Callable, Mapping, Sequence
from urllib.parse import quote

from .db import Database
from .errors import NotFoundError, ValidationError
from .game_data import GameData, iter_known_activity_types
from .prices import PriceService
from .progress import derive_activities
from .trackers import EQUIPMENT_SLOT_KEYS, TrackerService, _UNSET_TRACKER
from .util import parse_timestamp, utc_now
from .validation import SyncPayload
from .xp import (
    COMBAT_SKILLS,
    MAX_COMBAT_LEVEL,
    MAX_SKILL_LEVEL,
    MAX_SKILL_XP,
    combat_level,
    level_from_xp,
    skill_entry,
)

KNOWN_ACTIVITY_TYPES = frozenset(iter_known_activity_types())
RECENT_LIMIT = 12


def _loads(text: str | None, fallback: Any) -> Any:
    if not text:
        return fallback
    try:
        return json.loads(text)
    except ValueError:
        return fallback


class ProfileService:
    def __init__(
        self,
        db: Database,
        game: GameData,
        clock: Callable[[], str] = utc_now,
        prices: PriceService | None = None,
        trackers: TrackerService | None = None,
    ):
        self.db = db
        self.game = game
        self.clock = clock
        self.prices = prices
        self.trackers = trackers
        self._sync_lock = threading.RLock()

    # ------------------------------------------------------------- profiles
    def get_profile(self, username: str) -> dict[str, Any]:
        row = self.db.get_profile(username.casefold())
        if row is None:
            raise NotFoundError(f"No profile found for {username}")
        return self._build_profile(row)

    def list_profiles(self, query: str | None = None) -> list[dict[str, Any]]:
        needle = (query or "").strip().casefold()
        summaries: list[dict[str, Any]] = []
        for row in self.db.list_profiles():
            if needle:
                haystack = " ".join(
                    filter(
                        None,
                        [
                            row["username"],
                            (row.get("group_name") or ""),
                            (_loads(row.get("clan_json"), {}) or {}).get("name", ""),
                        ],
                    )
                ).casefold()
                if needle not in haystack:
                    continue
            summaries.append(self._summary_from_row(row))
        summaries.sort(key=lambda item: (-item["totalLevel"], -item["totalXp"], item["username"].casefold()))
        return summaries

    def search(self, query: str, limit: int = 8) -> list[dict[str, Any]]:
        return self.list_profiles(query)[: max(1, min(limit, 25))]

    def get_activities(
        self,
        username: str,
        *,
        limit: int = 20,
        cursor: str | None = None,
        types: Sequence[str] | None = None,
    ) -> dict[str, Any]:
        row = self.db.get_profile(username.casefold())
        if row is None:
            raise NotFoundError(f"No profile found for {username}")
        if not (1 <= limit <= 100):
            raise ValidationError("limit must be between 1 and 100", field="limit")
        before_id: int | None = None
        if cursor not in (None, ""):
            try:
                before_id = int(str(cursor))
            except ValueError as exc:
                raise ValidationError("cursor must be an integer activity id", field="cursor") from exc
            if before_id <= 0:
                raise ValidationError("cursor must be positive", field="cursor")
        clean_types: list[str] | None = None
        if types:
            clean_types = [t for t in types if t]
            unknown = [t for t in clean_types if t not in KNOWN_ACTIVITY_TYPES]
            if unknown:
                raise ValidationError(f"Unknown activity type: {unknown[0]}", field="types")
        rows = self.db.get_activities(row["id"], limit=limit + 1, before_id=before_id, types=clean_types)
        has_more = len(rows) > limit
        page = rows[:limit]
        return {
            "activities": page,
            "hasMore": has_more,
            "nextCursor": str(page[-1]["id"]) if has_more and page else None,
        }

    def get_sync_log(self, limit: int = 20) -> list[dict[str, Any]]:
        rows = self.db.list_sync_log(max(1, min(limit, 100)))
        for row in rows:
            row["ok"] = bool(row["ok"])
        return rows

    # -------------------------------------------------------------- hiscores
    def get_hiscores(self, username: str) -> dict[str, Any]:
        target = self.get_profile(username)
        profiles = [self.get_profile(row["username"]) for row in self.db.list_profiles()]
        count = len(profiles)

        def rank_of(values: list[int | float], mine: int | float) -> int:
            return 1 + sum(1 for value in values if value > mine)

        skill_ranks: list[dict[str, Any]] = []
        for skill in target["skills"]:
            name = skill["name"]
            all_xp = [
                next((s["xp"] for s in profile["skills"] if s["name"] == name), 0)
                for profile in profiles
            ]
            skill_ranks.append(
                {
                    "name": name,
                    "xp": skill["xp"],
                    "level": skill["level"],
                    "rank": rank_of(all_xp, skill["xp"]),
                    "of": count,
                }
            )
        total_levels = [profile["summary"]["totalLevel"] for profile in profiles]
        total_xps = [profile["summary"]["totalXp"] for profile in profiles]
        combat_levels = [profile["summary"]["combatLevel"] for profile in profiles]
        return {
            "username": target["username"],
            "accountType": target["accountType"],
            "skills": skill_ranks,
            "overall": {
                "totalLevel": target["summary"]["totalLevel"],
                "totalXp": target["summary"]["totalXp"],
                "rank": rank_of(total_xps, target["summary"]["totalXp"]),
                "of": count,
            },
            "combat": {
                "level": target["summary"]["combatLevel"],
                "rank": rank_of(combat_levels, target["summary"]["combatLevel"]),
                "of": count,
            },
            "topTotalLevel": max(total_levels) if total_levels else 0,
        }

    # ---------------------------------------------------------------- syncing
    def sync(self, payload: SyncPayload) -> dict[str, Any]:
        started = time.monotonic()
        with self._sync_lock:
            if payload.sync_id:
                previous = self.db.get_sync_by_id(payload.sync_id)
                if previous and previous.get("result_json"):
                    result = _loads(previous["result_json"], {})
                    if isinstance(result, dict):
                        result["duplicate"] = True
                        return result

            old_row = self.db.get_profile(payload.username_key)
            old_items_list = self.db.get_items(old_row["id"]) if old_row else []
            old_item_map = {int(item["item_id"]): int(item["quantity"]) for item in old_items_list}

            old_state: dict[str, Any] | None = None
            if old_row is not None:
                old_state = {
                    "skills": _loads(old_row["skills_json"], {}),
                    "quests": _loads(old_row["quests_json"], {}),
                    "diaries": _loads(old_row["diaries_json"], []),
                    "caVarps": _loads(old_row["ca_varps_json"], {}),
                    "accountType": old_row["account_type"],
                    "gimGroupSize": old_row["gim_group_size"],
                }

            activities = derive_activities(old_state, payload, old_item_map, self.game)
            now = self.clock()
            item_ids_added = [i for i in payload.items if i not in old_item_map or old_item_map[i] <= 0]
            if self.trackers is not None:
                prepared = self.trackers.prepare_for_sync(old_row["id"] if old_row else None, payload, now)
                if old_state is not None and prepared is not None and self.prices is not None:
                    # Valuable drops are derived from newly accepted loot events so
                    # retries can never announce the same drop twice.
                    for loot_event in prepared.loot_events:
                        for item in loot_event.get("items", []):
                            unit_value = self.prices.price(
                                int(item["id"]), int(item.get("unitValue", 0) or 0)
                            )
                            if unit_value >= 1_000_000:
                                activities.append(
                                    {
                                        "type": "valuable_drop",
                                        "data": {
                                            "itemId": int(item["id"]),
                                            "value": int(unit_value),
                                            "quantity": int(item["quantity"]),
                                        },
                                    }
                                )
            else:
                prepared = None
            duration_ms = int((time.monotonic() - started) * 1000)

            tracker_kwargs: dict[str, Any] = {}
            if prepared is not None:
                tracker_kwargs = {
                    "equipment_json": prepared.equipment_json,
                    "loot_events": prepared.loot_events,
                    "loot_history": prepared.loot_history,
                    "bank_snapshot": prepared.bank_snapshot,
                    "xp_snapshot": prepared.xp_snapshot,
                }

            profile_id, activity_ids = self.db.commit_sync(
                existing_profile_id=old_row["id"] if old_row else None,
                username=payload.username,
                username_key=payload.username_key,
                account_type=payload.account_type,
                clan=payload.clan,
                group_name=payload.group_name,
                gim_group_size=payload.gim_group_size,
                skills=payload.skills,
                quests=payload.quests,
                diaries=payload.diaries,
                ca_varps=payload.ca_varps,
                kill_counts=payload.kill_counts,
                personal_bests=payload.personal_bests,
                item_upserts=payload.items,
                activities=activities,
                sync_entry={
                    "event_source": payload.event_source,
                    "client_version": payload.client_version,
                    "sync_id": payload.sync_id,
                    "items_received": len(payload.items),
                    "items_added": len(item_ids_added),
                    "activities_count": len(activities),
                    "duration_ms": duration_ms,
                    "ok": True,
                },
                now=now,
                source="plugin",
                created_at=old_row["created_at"] if old_row else now,
                updated_at=now,
                last_sync_at=now,
                **tracker_kwargs,
            )
            updated_row = self.db.get_profile_by_id(profile_id)
            assert updated_row is not None
            profile = self._build_profile(updated_row)
            new_activities = [
                {**activity, "id": activity_ids[index], "createdAt": now}
                for index, activity in enumerate(activities)
            ]
            result = {
                "ok": True,
                "duplicate": False,
                "username": payload.username,
                "profileUrl": f"/{quote(payload.username)}",
                "updatedAt": now,
                "summary": profile["summary"],
                "newActivities": new_activities,
                "newItems": len(item_ids_added),
                "trackers": {
                    "lootEvents": len(prepared.loot_events) if prepared else 0,
                    "lootHistory": len(prepared.loot_history) if prepared else 0,
                    "bankSnapshot": bool(prepared.bank_snapshot) if prepared else False,
                    "equipmentUpdated": bool(prepared and prepared.equipment_json is not _UNSET_TRACKER),
                    "xpSnapshot": bool(prepared.xp_snapshot) if prepared else False,
                },
                "warnings": payload.warnings,
                "syncId": payload.sync_id,
            }
            if payload.sync_id:
                self.db.update_sync_log_result(payload.sync_id, json.dumps(result, separators=(",", ":")))
            return result

    # ---------------------------------------------------------------- seeding
    def seed_snapshot(
        self,
        snapshot: Mapping[str, Any],
        *,
        username: str | None = None,
        extra_kill_counts: Mapping[str, int] | None = None,
        extra_personal_bests: Mapping[str, float] | None = None,
        created_at: str | None = None,
        updated_at: str | None = None,
        source: str = "seed",
        tracker_data: Mapping[str, Any] | None = None,
    ) -> str:
        """Import a RuneProfile-shaped snapshot without generating diff events.

        ``tracker_data`` optionally seeds loot history/events, bank history,
        equipment and XP snapshots (used by the Demo profile). Existing profiles
        are left alone; returns the stored username.
        """
        name = username or snapshot.get("username") or "Unknown"
        username_key = validate_seed_username(name)
        if self.db.get_profile(username_key) is not None:
            return name

        account_type_raw = snapshot.get("accountType", 0)
        if isinstance(account_type_raw, Mapping):
            account_type = int(account_type_raw.get("id", 0))
        else:
            account_type = int(account_type_raw or 0)
        account_type = self.game.resolve_account_type(
            account_type, int(snapshot.get("hardcoreMain", 0) or 0)
        )

        skills: dict[str, int] = {skill: 0 for skill in self.game.skills}
        for entry in snapshot.get("skills", []):
            if isinstance(entry, Mapping) and entry.get("name") in skills:
                skills[entry["name"]] = max(0, min(MAX_SKILL_XP, int(entry.get("xp", 0))))

        quests: dict[str, int] = {}
        for entry in snapshot.get("quests", []):
            if not isinstance(entry, Mapping):
                continue
            qid = int(entry.get("id", -1))
            state = int(entry.get("state", 0))
            if qid in self.game.quests_by_id and state in (0, 1, 2):
                quests[str(qid)] = state

        diaries: list[dict[str, int]] = []
        for entry in snapshot.get("achievementDiaryTiers", []):
            if not isinstance(entry, Mapping):
                continue
            area_id = int(entry.get("areaId", -1))
            tier_index = int(entry.get("tierIndex", -1))
            max_tasks = self.game.diary_tasks(area_id, tier_index)
            if max_tasks is None:
                continue
            diaries.append(
                {
                    "areaId": area_id,
                    "tierIndex": tier_index,
                    "completedCount": max(0, min(max_tasks, int(entry.get("completedCount", 0)))),
                }
            )

        ca_varps_raw = snapshot.get("combatAchievementVarps") or {}
        ca_varps: dict[str, int] = {str(varp): 0 for varp in self.game.ca_varps}
        if isinstance(ca_varps_raw, Mapping):
            for key, value in ca_varps_raw.items():
                if str(key) in ca_varps and isinstance(value, (int, float)):
                    ca_varps[str(key)] = int(value) & 0xFFFFFFFF

        now = self.clock()
        created = parse_timestamp(snapshot.get("createdAt"), now)
        updated = parse_timestamp(snapshot.get("updatedAt"), now)
        if created_at:
            created = created_at
        if updated_at:
            updated = updated_at

        items: dict[int, int] = {}
        item_dates: dict[int, str] = {}
        for entry in snapshot.get("items", []):
            if not isinstance(entry, Mapping):
                continue
            item_id = int(entry.get("id", -1))
            qty = int(entry.get("quantity", 0))
            if item_id not in self.game.clog_items or qty <= 0:
                continue
            items[item_id] = qty
            item_dates[item_id] = parse_timestamp(entry.get("createdAt"), created)

        activities: list[dict[str, Any]] = []
        for entry in snapshot.get("recentActivities", []):
            if isinstance(entry, Mapping) and entry.get("type") in KNOWN_ACTIVITY_TYPES:
                activities.append(
                    {
                        "type": entry["type"],
                        "data": dict(entry.get("data", {})),
                        "createdAt": parse_timestamp(entry.get("createdAt"), updated),
                    }
                )
        for entry in snapshot.get("recentItems", []):
            if not isinstance(entry, Mapping):
                continue
            data = entry.get("data") or {}
            item_id = int(data.get("itemId", 0)) if isinstance(data, Mapping) else 0
            if item_id not in self.game.clog_items:
                continue
            activities.append(
                {
                    "type": "new_item_obtained",
                    "data": {"itemId": item_id},
                    "createdAt": parse_timestamp(entry.get("createdAt"), item_dates.get(item_id, updated)),
                }
            )
        activities.sort(key=lambda a: a["createdAt"])
        # De-duplicate snapshot activities that describe the same event/time.
        seen_events: set[tuple[str, str, str]] = set()
        unique_activities: list[dict[str, Any]] = []
        for activity in activities:
            key = (activity["type"], json.dumps(activity["data"], sort_keys=True), activity["createdAt"])
            if key not in seen_events:
                seen_events.add(key)
                unique_activities.append(activity)

        kill_counts = dict(extra_kill_counts or {})
        snapshot_kc = snapshot.get("killCounts")
        if isinstance(snapshot_kc, Mapping):
            for key, value in snapshot_kc.items():
                if isinstance(value, (int, float)) and value > 0:
                    kill_counts[str(key).strip().lower()] = int(value)
        personal_bests = dict(extra_personal_bests or {})
        snapshot_pb = snapshot.get("personalBests")
        if isinstance(snapshot_pb, Mapping):
            for key, value in snapshot_pb.items():
                if isinstance(value, (int, float)) and value > 0:
                    personal_bests[str(key).strip().lower()] = round(float(value), 3)

        equipment_json: Any = _UNSET_TRACKER
        if tracker_data and isinstance(tracker_data.get("equipment"), list):
            eq_map: dict[str, dict[str, Any]] = {}
            for entry in tracker_data["equipment"]:
                if not isinstance(entry, Mapping):
                    continue
                slot = str(entry.get("slot", "")).lower()
                try:
                    item_id = int(entry.get("itemId", 0))
                except (TypeError, ValueError):
                    continue
                if slot in EQUIPMENT_SLOT_KEYS and item_id > 0:
                    eq_map[slot] = {"itemId": item_id, "name": entry.get("name")}
            equipment_json = json.dumps(eq_map, separators=(",", ":"))

        profile_id, _ = self.db.commit_sync(
            existing_profile_id=None,
            username=name,
            username_key=username_key,
            account_type=account_type,
            clan=snapshot.get("clan") if isinstance(snapshot.get("clan"), Mapping) else None,
            group_name=snapshot.get("groupName") or None,
            gim_group_size=int(snapshot["gimGroupSize"]) if snapshot.get("gimGroupSize") is not None else None,
            skills=skills,
            quests=quests,
            diaries=diaries,
            ca_varps=ca_varps,
            kill_counts=kill_counts,
            personal_bests=personal_bests,
            item_upserts=items,
            activities=unique_activities,
            sync_entry=None,
            now=now,
            source=source,
            created_at=created,
            updated_at=updated,
            last_sync_at=None,
            item_dates=item_dates,
            equipment_json=equipment_json,
        )
        if tracker_data and self.trackers is not None:
            prepared = self.trackers.build_seed_trackers(tracker_data, skills, final_at=updated, now=now)
            if prepared:
                self.db.seed_tracker_data(profile_id, now=now, **prepared)
        return name

    # --------------------------------------------------------------- building
    def _summary_from_row(self, row: Mapping[str, Any]) -> dict[str, Any]:
        profile = self._build_profile(dict(row))
        return {**profile["summary"], "username": profile["username"], "accountType": profile["accountType"]}

    def _build_profile(self, row: dict[str, Any]) -> dict[str, Any]:
        skills_raw = _loads(row["skills_json"], {})
        skills = [skill_entry(name, int(skills_raw.get(name, 0) or 0)) for name in self.game.skills]
        skill_xp = {entry["name"]: int(entry["xp"]) for entry in skills}
        levels = {entry["name"]: int(entry["level"]) for entry in skills}
        total_level = sum(levels.values())
        total_xp = sum(skill_xp.values())
        combat_lvl = combat_level(levels)
        combat_xp = sum(skill_xp.get(name, 0) for name in COMBAT_SKILLS)

        quests_raw = _loads(row["quests_json"], {})
        quests: list[dict[str, Any]] = []
        completed = started = 0
        earned_points = 0
        for quest in self.game.quests:
            qid = int(quest["id"])
            state = int(quests_raw.get(str(qid), 0) or 0)
            if state == 2:
                completed += 1
                earned_points += int(quest["points"])
            elif state == 1:
                started += 1
            quests.append(
                {
                    "id": qid,
                    "name": quest["name"],
                    "type": int(quest["type"]),
                    "points": int(quest["points"]),
                    "difficulty": int(quest.get("difficulty", 0)),
                    "state": state,
                }
            )
        quest_total = len(quests)
        quest_summary = {
            "completed": completed,
            "started": started,
            "notStarted": quest_total - completed - started,
            "total": quest_total,
            "earnedPoints": earned_points,
            "totalPoints": self.game.max_quest_points(),
        }

        diaries_raw = _loads(row["diaries_json"], [])
        diary_values = {
            (int(entry.get("areaId", -1)), int(entry.get("tierIndex", -1))): int(entry.get("completedCount", 0))
            for entry in diaries_raw
            if isinstance(entry, Mapping)
        }
        diary_tiers: list[dict[str, Any]] = []
        diaries_summary: list[dict[str, Any]] = []
        for diary in self.game.diaries:
            area_id = int(diary["id"])
            tiers = []
            for tier_index, task_count in enumerate(diary["tiers"]):
                tier = {
                    "areaId": area_id,
                    "area": diary["name"],
                    "tierIndex": tier_index,
                    "tierName": self.game.diary_tier_names[tier_index],
                    "completedCount": diary_values.get((area_id, tier_index), 0),
                    "tasksCount": int(task_count),
                }
                diary_tiers.append(tier)
                tiers.append(tier)
            diaries_summary.append(
                {
                    "areaId": area_id,
                    "name": diary["name"],
                    "completed": sum(t["completedCount"] for t in tiers),
                    "total": sum(t["tasksCount"] for t in tiers),
                }
            )

        account_type_id = int(row["account_type"])
        gim_group_size = row["gim_group_size"]
        varps_raw = _loads(row["ca_varps_json"], {})
        ca_varps = {str(varp): int(varps_raw.get(str(varp), 0) or 0) & 0xFFFFFFFF for varp in self.game.ca_varps}
        ca_progress = self.game.ca_progress(ca_varps, account_type_id, gim_group_size)

        items_rows = self.db.get_items(row["id"])
        items = [
            {
                "id": int(item["item_id"]),
                "name": self.game.clog_item_name(int(item["item_id"])),
                "quantity": int(item["quantity"]),
                "createdAt": item["first_obtained_at"],
            }
            for item in items_rows
            if int(item["quantity"]) > 0
        ]

        recent_activities = self.db.get_activities(row["id"], limit=RECENT_LIMIT)
        recent_items_rows = self.db.get_activities(row["id"], limit=RECENT_LIMIT, types=["new_item_obtained"])
        recent_items = [
            {"type": entry["type"], "data": entry["data"], "createdAt": entry["createdAt"]}
            for entry in recent_items_rows
        ]

        if self.trackers is not None:
            equipment, equipment_value = self.trackers.build_equipment(row)
            tracker_stats = self.trackers.summary_for_profile(row["id"], equipment_value)
        else:
            equipment, equipment_value = [], 0
            tracker_stats = {
                "lootValue": 0,
                "lootKills": 0,
                "lootSources": 0,
                "bankValue": 0,
                "bankAlch": 0,
                "bankUniqueItems": 0,
                "bankItems": 0,
                "equipmentValue": 0,
            }

        summary = {
            "totalLevel": total_level,
            "totalXp": total_xp,
            "combatLevel": combat_lvl,
            "combatXp": combat_xp,
            **tracker_stats,
            "questsCompleted": completed,
            "questsTotal": quest_total,
            "questPoints": earned_points,
            "maxQuestPoints": self.game.max_quest_points(),
            "diariesCompleted": sum(1 for d in diary_tiers if d["completedCount"] >= d["tasksCount"] and d["tasksCount"] > 0),
            "diariesTotal": len(diary_tiers),
            "caPoints": ca_progress["totalPoints"],
            "caTasksCompleted": len(ca_progress["completedIndices"]),
            "caTasksTotal": sum(t["tasksCount"] for t in ca_progress["tiers"]),
            "caTierReached": ca_progress["tierReached"],
            "clogObtained": len(items),
            "clogTotal": len(self.game.clog_items),
            "updatedAt": row["updated_at"],
            "createdAt": row["created_at"],
        }

        return {
            "username": row["username"],
            "nameContested": False,
            "accountType": self.game.account_type(account_type_id),
            "clan": _loads(row["clan_json"], None),
            "groupName": row["group_name"],
            "gimGroupSize": gim_group_size,
            "defaultClogPage": None,
            "createdAt": row["created_at"],
            "updatedAt": row["updated_at"],
            "lastSyncAt": row["last_sync_at"],
            "lastSyncSource": row["last_sync_source"],
            "source": row["source"],
            "skills": skills,
            "summary": summary,
            "quests": quests,
            "questSummary": quest_summary,
            "achievementDiaryTiers": diary_tiers,
            "diarySummary": diaries_summary,
            "combatAchievementTiers": ca_progress["tiers"],
            "combatAchievementVarps": ca_varps,
            "totalCombatAchievementPoints": ca_progress["totalPoints"],
            "combatAchievementTierReached": ca_progress["tierReached"],
            "combatAchievementThresholds": ca_progress["thresholds"],
            "items": items,
            "equipment": equipment,
            "equipmentValue": equipment_value,
            "recentItems": recent_items,
            "recentActivities": recent_activities,
            "collectionLog": {"obtained": len(items), "total": len(self.game.clog_items)},
            "killCounts": _loads(row["kill_counts_json"], {}),
            "personalBests": _loads(row["personal_bests_json"], {}),
        }


def validate_seed_username(name: str) -> str:
    from .validation import validate_username

    _, key = validate_username(name)
    return key
