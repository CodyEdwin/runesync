"""Loot, bank, XP and equipment tracking services.

Reads stored snapshots, applies live GE prices and produces the payloads used
by the Loot Tracker, Bank, XP Tracker and character equipment views.
"""

from __future__ import annotations

import hashlib
import json
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from typing import Any, Callable, Iterable, Mapping, Sequence

from .db import UNSET, Database
from .errors import NotFoundError, ValidationError
from .game_data import GameData
from .prices import PriceService
from .util import format_utc, parse_timestamp, utc_now
from .xp import level_from_xp, skill_entry

EQUIPMENT_SLOTS: tuple[tuple[str, str], ...] = (
    ("head", "Head"),
    ("cape", "Cape"),
    ("amulet", "Neck"),
    ("weapon", "Weapon"),
    ("body", "Body"),
    ("shield", "Shield"),
    ("arms", "Arms"),
    ("legs", "Legs"),
    ("gloves", "Hands"),
    ("boots", "Feet"),
    ("ring", "Ring"),
    ("ammo", "Ammo"),
)
EQUIPMENT_SLOT_KEYS = frozenset(key for key, _ in EQUIPMENT_SLOTS)
SOURCE_TYPES = frozenset({"NPC", "EVENT", "PICKPOCKET", "PLAYER", "UNKNOWN"})
XP_RANGES: dict[str, int | None] = {"24h": 86400, "7d": 7 * 86400, "30d": 30 * 86400, "all": None}
MAX_TIMELINE_POINTS = 60


def source_key(name: str) -> str:
    return " ".join(str(name).strip().casefold().split())


def _items_add(target: dict[int, int], items: Iterable[Mapping[str, Any]]) -> None:
    for item in items:
        item_id = int(item.get("id", item.get("itemId", 0)))
        qty = int(item.get("quantity", item.get("qty", 0)))
        if item_id > 0 and qty > 0:
            target[item_id] = target.get(item_id, 0) + qty


def _items_to_qty(items: Iterable[Mapping[str, Any]]) -> dict[int, int]:
    out: dict[int, int] = {}
    _items_add(out, items)
    return out


def _parse_dt(value: str | None) -> datetime:
    if not value:
        return datetime.now(timezone.utc)
    text = value.strip().replace(" ", "T")
    if text.endswith("Z"):
        text = text[:-1] + "+00:00"
    if "+" not in text[10:] and "-" not in text[10:]:
        text += "+00:00"
    try:
        dt = datetime.fromisoformat(text)
    except ValueError:
        return datetime.now(timezone.utc)
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc)


def _normalize_items(raw_items: Any) -> list[dict[str, Any]]:
    result: list[dict[str, Any]] = []
    if isinstance(raw_items, Mapping):
        for item_id, qty in raw_items.items():
            try:
                iid, q = int(item_id), int(qty)
            except (TypeError, ValueError):
                continue
            if iid > 0 and q > 0:
                result.append({"id": iid, "quantity": q})
        return result
    if isinstance(raw_items, Sequence) and not isinstance(raw_items, (str, bytes)):
        for item in raw_items:
            if not isinstance(item, Mapping):
                continue
            try:
                iid = int(item.get("id", item.get("itemId", 0)))
                qty = int(item.get("quantity", item.get("qty", 0)))
            except (TypeError, ValueError):
                continue
            if iid > 0 and qty > 0:
                result.append({"id": iid, "quantity": qty})
    return result


def aggregate_live_events(events: Sequence[Mapping[str, Any]]) -> dict[str, dict[str, Any]]:
    """Aggregate live loot events per source: kills, item quantities, first/last timestamps."""
    totals: dict[str, dict[str, Any]] = {}
    for event in events:
        key = event["source_key"]
        entry = totals.get(key)
        if entry is None:
            entry = {
                "source": event["source"],
                "source_type": event.get("source_type", "NPC"),
                "kills": 0,
                "items": {},
                "first_at": event.get("created_at"),
                "last_at": event.get("created_at"),
                "live_events": 0,
            }
            totals[key] = entry
        entry["kills"] += max(0, int(event.get("amount", 1)))
        entry["live_events"] += 1
        _items_add(entry["items"], event.get("items", []))
        created = event.get("created_at")
        if created:
            if not entry["first_at"] or created < entry["first_at"]:
                entry["first_at"] = created
            if not entry["last_at"] or created > entry["last_at"]:
                entry["last_at"] = created
    return totals


@dataclass
class PreparedTrackers:
    loot_events: list[dict[str, Any]]
    loot_history: list[dict[str, Any]]
    bank_snapshot: dict[str, Any] | None
    xp_snapshot: dict[str, Any] | None
    equipment_json: str | None | object


class TrackerService:
    def __init__(self, db: Database, game: GameData, prices: PriceService, clock: Callable[[], str] = utc_now):
        self.db = db
        self.game = game
        self.prices = prices
        self.clock = clock

    # ------------------------------------------------------------- item helpers
    def _known_item_name(self, item_id: int, fallback: str | None = None) -> str:
        if item_id in self.game.clog_items:
            return self.game.clog_items[item_id]
        entry = self.prices.entry(item_id)
        if entry and entry.get("n"):
            return str(entry["n"])
        if fallback:
            return str(fallback)
        return self.game.clog_item_name(item_id)

    def resolve_item(
        self,
        item_id: int,
        quantity: int,
        *,
        name_fallback: str | None = None,
        unit_fallback: int = 0,
        alch_fallback: int = 0,
    ) -> dict[str, Any]:
        unit_value = self.prices.price(item_id, unit_fallback)
        alch_value = self.prices.alch(item_id, alch_fallback)
        return {
            "id": int(item_id),
            "name": self._known_item_name(item_id, name_fallback),
            "quantity": int(quantity),
            "unitValue": int(unit_value),
            "value": int(unit_value) * int(quantity),
            "alchValue": int(alch_value),
            "alchTotal": int(alch_value) * int(quantity),
            "priceKnown": int(unit_value) > 0,
        }

    def _resolve_event(self, event: Mapping[str, Any]) -> dict[str, Any]:
        items = []
        for item in event.get("items", []):
            resolved = self.resolve_item(
                int(item["id"]),
                int(item["quantity"]),
                name_fallback=item.get("name"),
                unit_fallback=int(item.get("unitValue", 0) or 0),
                alch_fallback=int(item.get("alch", 0) or 0),
            )
            items.append(resolved)
        items.sort(key=lambda item: (-item["value"], -item["quantity"], item["name"]))
        total_value = sum(item["value"] for item in items)
        return {
            "id": event.get("id"),
            "eventId": event.get("event_id"),
            "source": event["source"],
            "sourceKey": event["source_key"],
            "sourceType": event.get("source_type", "NPC"),
            "combatLevel": int(event.get("combat_level", 0) or 0),
            "amount": int(event.get("amount", 1) or 1),
            "createdAt": event.get("created_at"),
            "value": total_value,
            "items": items,
        }

    # ---------------------------------------------------------- sync preparation
    def prepare_for_sync(self, profile_id: int | None, payload: Any, now: str) -> PreparedTrackers:
        """Normalize tracker data from a validated SyncPayload before commit."""
        live_before = aggregate_live_events(self.db.get_loot_events(profile_id)) if profile_id is not None else {}

        # Live loot events already stored are skipped (idempotent retries).
        incoming_events: list[dict[str, Any]] = []
        candidate_ids = [event.get("event_id") for event in payload.loot_events if event.get("event_id")]
        existing_ids = self.db.existing_loot_event_ids(candidate_ids)
        for event in payload.loot_events:
            event_id = event.get("event_id")
            if event_id and event_id in existing_ids:
                continue
            incoming_events.append(
                {
                    "event_id": event_id,
                    "source": event["source"],
                    "source_key": source_key(event["source"]),
                    "source_type": event.get("source_type", "NPC"),
                    "combat_level": int(event.get("combat_level", 0)),
                    "amount": int(event.get("amount", 1)),
                    "items": _normalize_items(event.get("items", [])),
                    "created_at": event.get("created_at") or now,
                }
            )

        # RuneLite aggregate history: new snapshots replace the imported totals and
        # record the live totals already accumulated so they are never double-counted.
        history_rows: list[dict[str, Any]] = []
        for hist in payload.loot_history:
            key = source_key(hist["source"])
            prior = live_before.get(key, {})
            history_rows.append(
                {
                    "source": hist["source"],
                    "source_key": key,
                    "source_type": hist.get("source_type", "NPC"),
                    "kills": int(hist.get("kills", 0)),
                    "items": _normalize_items(hist.get("items", [])),
                    "first_at": hist.get("first_at"),
                    "last_at": hist.get("last_at"),
                    "baseline_live_kills": int(prior.get("kills", 0)),
                    "baseline_live_items": {str(k): int(v) for k, v in prior.get("items", {}).items()},
                    "imported_at": now,
                }
            )

        bank_snapshot = None
        if payload.bank is not None:
            bank_items_raw = payload.bank["items"]
            fingerprint = self.bank_fingerprint(bank_items_raw)
            latest = self.db.get_latest_bank_snapshot(profile_id) if profile_id is not None else None
            if latest is None or latest["fingerprint"] != fingerprint:
                bank_snapshot = self.build_bank_snapshot(
                    bank_items_raw, payload.bank.get("captured_at") or now, fingerprint
                )

        xp_snapshot = None
        if profile_id is not None:
            existing_xp = self.db.get_xp_snapshots(profile_id)
            total_xp = sum(int(payload.skills.get(skill, 0)) for skill in self.game.skills)
            total_level = sum(level_from_xp(int(payload.skills.get(skill, 0))) for skill in self.game.skills)
            should_record = True
            if existing_xp:
                last = existing_xp[-1]
                if int(last["total_xp"]) == total_xp:
                    should_record = (_parse_dt(now) - _parse_dt(last["recorded_at"])) >= timedelta(hours=1)
            if should_record:
                xp_snapshot = {
                    "recorded_at": now,
                    "total_xp": total_xp,
                    "total_level": total_level,
                    "skills": {skill: int(payload.skills.get(skill, 0)) for skill in self.game.skills},
                    "source": "plugin",
                }
        else:
            total_xp = sum(int(payload.skills.get(skill, 0)) for skill in self.game.skills)
            total_level = sum(level_from_xp(int(payload.skills.get(skill, 0))) for skill in self.game.skills)
            xp_snapshot = {
                "recorded_at": now,
                "total_xp": total_xp,
                "total_level": total_level,
                "skills": {skill: int(payload.skills.get(skill, 0)) for skill in self.game.skills},
                "source": "plugin",
            }

        equipment_json: Any = _UNSET_TRACKER
        if payload.equipment is not None:
            equipment_map: dict[str, dict[str, Any]] = {}
            for slot, entry in payload.equipment.items():
                equipment_map[slot] = {
                    "itemId": int(entry["itemId"]),
                    "name": entry.get("name") or self._known_item_name(int(entry["itemId"])),
                    "unitValue": int(entry.get("unitValue", 0) or 0),
                    "alch": int(entry.get("alch", 0) or 0),
                }
            equipment_json = json.dumps(equipment_map, separators=(",", ":"))

        return PreparedTrackers(
            loot_events=incoming_events,
            loot_history=history_rows,
            bank_snapshot=bank_snapshot,
            xp_snapshot=xp_snapshot,
            equipment_json=equipment_json,
        )

    # -------------------------------------------------------------------- seeding
    def build_seed_trackers(
        self,
        seed_data: Mapping[str, Any] | None,
        skills: Mapping[str, int],
        *, final_at: str,
        now: str,
    ) -> dict[str, Any]:
        """Build tracker rows for a freshly seeded profile (Demo showcase data)."""
        if not seed_data:
            return {}
        loot_events: list[dict[str, Any]] = []
        for index, event in enumerate(seed_data.get("lootEvents", [])):
            if not isinstance(event, Mapping):
                continue
            source = str(event.get("source") or "Unknown")
            loot_events.append(
                {
                    "event_id": event.get("eventId") or f"seed-{index}",
                    "source": source,
                    "source_key": source_key(source),
                    "source_type": event.get("sourceType", "NPC"),
                    "combat_level": int(event.get("combatLevel", 0) or 0),
                    "amount": int(event.get("amount", 1) or 1),
                    "items": _normalize_items(event.get("items", [])),
                    "created_at": parse_timestamp(event.get("createdAt"), final_at),
                }
            )
        loot_history: list[dict[str, Any]] = []
        for hist in seed_data.get("lootHistory", []):
            if not isinstance(hist, Mapping):
                continue
            source = str(hist.get("source") or "Unknown")
            loot_history.append(
                {
                    "source": source,
                    "source_key": source_key(source),
                    "source_type": hist.get("sourceType", "NPC"),
                    "kills": int(hist.get("kills", 0) or 0),
                    "items": _normalize_items(hist.get("items", [])),
                    "first_at": parse_timestamp(hist.get("firstAt"), final_at),
                    "last_at": parse_timestamp(hist.get("lastAt"), final_at),
                    "baseline_live_kills": 0,
                    "baseline_live_items": {},
                    "imported_at": now,
                }
            )
        bank_history: list[dict[str, Any]] = []
        for index, snap in enumerate(seed_data.get("bankHistory", [])):
            if not isinstance(snap, Mapping):
                continue
            captured_at = parse_timestamp(snap.get("capturedAt"), final_at)
            if "items" in snap:
                items = _normalize_items(snap.get("items", []))
                bank_history.append(self.build_bank_snapshot(items, captured_at, self.bank_fingerprint(items)))
            elif "totalValue" in snap:
                # Value-only historical point (used for showcase bank charts).
                bank_history.append(
                    {
                        "captured_at": captured_at,
                        "fingerprint": str(snap.get("fingerprint") or f"seed-point-{index}"),
                        "items": [],
                        "total_value": int(snap.get("totalValue", 0) or 0),
                        "total_alch": int(snap.get("totalAlch", 0) or 0),
                        "item_count": int(snap.get("itemCount", 0) or 0),
                        "unique_items": int(snap.get("uniqueItems", 0) or 0),
                    }
                )
        xp_snapshots: list[dict[str, Any]] = []
        for snap in seed_data.get("xpSnapshots", []):
            if not isinstance(snap, Mapping):
                continue
            snap_skills = {skill: int(snap.get("skills", {}).get(skill, 0)) for skill in self.game.skills}
            xp_snapshots.append(
                {
                    "recorded_at": parse_timestamp(snap.get("recordedAt"), final_at),
                    "total_xp": sum(snap_skills.values()),
                    "total_level": sum(level_from_xp(xp) for xp in snap_skills.values()),
                    "skills": snap_skills,
                    "source": "seed",
                }
            )
        return {"loot_events": loot_events, "loot_history": loot_history, "bank_history": bank_history, "xp_snapshots": xp_snapshots}

    # ----------------------------------------------------------------------- loot
    def get_loot(self, username: str, *, selected_source: str | None = None, event_limit: int = 25) -> dict[str, Any]:
        row = self.db.get_profile(username.casefold())
        if row is None:
            raise NotFoundError(f"No profile found for {username}")
        profile_id = int(row["id"])
        events = self.db.get_loot_events(profile_id)
        history_rows = self.db.get_loot_history(profile_id)
        live_totals = aggregate_live_events(events)
        history_by_key = {h["source_key"]: h for h in history_rows}

        keys = set(live_totals) | set(history_by_key)
        sources: list[dict[str, Any]] = []
        source_lookup: dict[str, dict[str, Any]] = {}

        for key in keys:
            hist = history_by_key.get(key)
            live = live_totals.get(key)
            kills = 0
            name = ""
            src_type = "UNKNOWN"
            first_at: str | None = None
            last_at: str | None = None
            effective_items: dict[int, int] = {}
            imported = False

            if hist is not None:
                name = hist["source"]
                src_type = hist.get("source_type") or "NPC"
                kills = int(hist["kills"])
                hist_qty = _items_to_qty(hist.get("items", []))
                base_kills = int(hist.get("baseline_live_kills", 0))
                base_items = {int(k): int(v) for k, v in (hist.get("baseline_live_items") or {}).items()}
                live_qty = live["items"] if live else {}
                delta_items: dict[int, int] = {}
                for item_id in set(live_qty) | set(base_items):
                    delta = int(live_qty.get(item_id, 0)) - int(base_items.get(item_id, 0))
                    if delta > 0:
                        delta_items[item_id] = delta
                kills += max(0, int(live["kills"] if live else 0) - base_kills)
                for item_id, qty in hist_qty.items():
                    effective_items[item_id] = effective_items.get(item_id, 0) + qty
                for item_id, qty in delta_items.items():
                    effective_items[item_id] = effective_items.get(item_id, 0) + qty
                first_at = hist.get("first_at")
                last_at = hist.get("last_at")
                imported = bool(kills > 0 or effective_items)

            if live is not None:
                if not name:
                    name = live["source"]
                    src_type = live.get("source_type", "NPC")
                    kills = int(live["kills"])
                    effective_items = dict(live["items"])
                first_at = min([d for d in (first_at, live.get("first_at")) if d], default=None)
                last_at = max([d for d in (last_at, live.get("last_at")) if d], default=None)

            resolved_items = [self.resolve_item(item_id, qty) for item_id, qty in effective_items.items()]
            resolved_items.sort(key=lambda item: (-item["value"], -item["quantity"], item["name"]))
            total_value = sum(item["value"] for item in resolved_items)
            entry = {
                "key": key,
                "name": name or "Unknown",
                "type": src_type if src_type in SOURCE_TYPES else "UNKNOWN",
                "kills": int(kills),
                "totalValue": int(total_value),
                "avgValue": int(total_value / kills) if kills > 0 else 0,
                "firstAt": first_at,
                "lastAt": last_at,
                "historyIncluded": imported,
                "uniqueItems": len(resolved_items),
                "itemQuantity": sum(item["quantity"] for item in resolved_items),
                "liveEvents": int(live["live_events"]) if live else 0,
                "items": resolved_items,
            }
            sources.append(entry)
            source_lookup[key] = entry

        sources.sort(key=lambda src: (-src["totalValue"], -src["kills"], src["name"].casefold()))

        # Resolve all events newest-first (for the timeline and source detail).
        resolved_events = [self._resolve_event(event) for event in events]
        resolved_events.sort(key=lambda ev: (ev["createdAt"] or "", ev["id"] or 0), reverse=True)

        total_value = sum(src["totalValue"] for src in sources)
        total_kills = sum(src["kills"] for src in sources)
        total_events = len(resolved_events)
        unique_item_ids: set[int] = set()
        for src in sources:
            unique_item_ids.update(item["id"] for item in src["items"])

        selected = None
        if selected_source:
            wanted = source_key(selected_source)
            src = source_lookup.get(wanted)
            if src is not None:
                selected_events = [ev for ev in resolved_events if ev["sourceKey"] == wanted]
                selected = {
                    **src,
                    "events": selected_events[:event_limit],
                    "eventCount": len(selected_events),
                    "hasMoreEvents": len(selected_events) > event_limit,
                }
        if selected is None and sources:
            # Default to the most valuable source when none is explicitly selected.
            src = sources[0]
            selected_events = [ev for ev in resolved_events if ev["sourceKey"] == src["key"]]
            selected = {
                **src,
                "events": selected_events[:event_limit],
                "eventCount": len(selected_events),
                "hasMoreEvents": len(selected_events) > event_limit,
            }

        public_sources = [{k: v for k, v in src.items() if k != "items"} | {"items": src["items"]} for src in sources]
        response = {
            "username": row["username"],
            "hasData": bool(sources),
            "totals": {
                "value": int(total_value),
                "kills": int(total_kills),
                "avgValue": int(total_value / total_kills) if total_kills > 0 else 0,
                "sources": len(sources),
                "liveEvents": total_events,
                "uniqueItems": len(unique_item_ids),
            },
            "sources": public_sources,
            "recentEvents": resolved_events[:8],
            "selected": selected,
            "prices": self.prices.status(),
        }
        return response

    # ----------------------------------------------------------------------- bank
    def bank_fingerprint(self, items: Sequence[Mapping[str, Any]]) -> str:
        merged: dict[int, int] = {}
        for item in items:
            merged[int(item["id"])] = merged.get(int(item["id"]), 0) + int(item["quantity"])
        canonical = ",".join(f"{iid}:{merged[iid]}" for iid in sorted(merged))
        return hashlib.sha256(canonical.encode("utf-8")).hexdigest()[:32]

    def build_bank_snapshot(self, raw_items: Sequence[Mapping[str, Any]], captured_at: str, fingerprint: str) -> dict[str, Any]:
        merged: dict[int, int] = {}
        meta: dict[int, Mapping[str, Any]] = {}
        for item in raw_items:
            iid = int(item["id"])
            merged[iid] = merged.get(iid, 0) + int(item["quantity"])
            meta[iid] = item
        items: list[dict[str, Any]] = []
        total_value = 0
        total_alch = 0
        total_count = 0
        for iid, qty in sorted(merged.items()):
            incoming = meta.get(iid, {})
            resolved = self.resolve_item(
                iid,
                qty,
                name_fallback=incoming.get("name"),
                unit_fallback=int(incoming.get("unitValue", 0) or 0),
                alch_fallback=int(incoming.get("alch", 0) or 0),
            )
            total_value += resolved["value"]
            total_alch += resolved["alchTotal"]
            total_count += qty
            items.append(
                {
                    "item_id": iid,
                    "quantity": qty,
                    "name": resolved["name"],
                    "unit_value": resolved["unitValue"],
                    "alch_value": resolved["alchValue"],
                }
            )
        return {
            "captured_at": captured_at,
            "fingerprint": fingerprint,
            "items": items,
            "total_value": int(total_value),
            "total_alch": int(total_alch),
            "item_count": int(total_count),
            "unique_items": len(items),
        }

    def get_bank(self, username: str) -> dict[str, Any]:
        row = self.db.get_profile(username.casefold())
        if row is None:
            raise NotFoundError(f"No profile found for {username}")
        profile_id = int(row["id"])
        raw_items = self.db.get_bank_items(profile_id)
        snapshots = self.db.get_bank_snapshots(profile_id)
        latest = snapshots[-1] if snapshots else None

        items: list[dict[str, Any]] = []
        total_value = 0
        total_alch = 0
        total_quantity = 0
        for item in raw_items:
            resolved = self.resolve_item(
                int(item["item_id"]),
                int(item["quantity"]),
                name_fallback=item.get("name"),
                unit_fallback=int(item.get("unit_value", 0) or 0),
                alch_fallback=int(item.get("alch_value", 0) or 0),
            )
            items.append(resolved)
            total_value += resolved["value"]
            total_alch += resolved["alchTotal"]
            total_quantity += resolved["quantity"]
        items.sort(key=lambda it: (-it["value"], it["name"].casefold()))
        top_holdings = [
            {
                "id": item["id"],
                "name": item["name"],
                "quantity": item["quantity"],
                "value": item["value"],
                "share": round((item["value"] / total_value) * 100, 2) if total_value > 0 else 0.0,
            }
            for item in items[:6]
        ]
        history = [
            {
                "capturedAt": snap["captured_at"],
                "totalValue": int(snap["total_value"]),
                "totalAlch": int(snap["total_alch"]),
                "uniqueItems": int(snap["unique_items"]),
                "itemCount": int(snap["item_count"]),
            }
            for snap in snapshots
        ]
        return {
            "username": row["username"],
            "exists": bool(items),
            "updatedAt": latest["captured_at"] if latest else None,
            "totals": {
                "value": int(total_value),
                "alch": int(total_alch),
                "items": int(total_quantity),
                "uniqueItems": len(items),
                "slots": len(items),
            },
            "items": items,
            "topHoldings": top_holdings,
            "history": history,
            "prices": self.prices.status(),
        }

    # ------------------------------------------------------------------- XP
    def get_xp(self, username: str, range_key: str = "7d") -> dict[str, Any]:
        if range_key not in XP_RANGES:
            raise ValidationError("range must be one of 24h, 7d, 30d, all", field="range")
        row = self.db.get_profile(username.casefold())
        if row is None:
            raise NotFoundError(f"No profile found for {username}")
        profile_id = int(row["id"])
        snapshots = self.db.get_xp_snapshots(profile_id)
        raw_skills = json.loads(row["skills_json"] or "{}")
        current_skills = {skill: int(raw_skills.get(skill, 0) or 0) for skill in self.game.skills}
        current_total_xp = sum(current_skills.values())
        current_total_level = sum(level_from_xp(xp) for xp in current_skills.values())
        current_at = row["updated_at"]

        current_dt = _parse_dt(current_at)
        range_seconds = XP_RANGES[range_key]
        cutoff_dt = current_dt - timedelta(seconds=range_seconds) if range_seconds is not None else None

        has_history = bool(snapshots)
        eligible = [snap for snap in snapshots if _parse_dt(snap["recorded_at"]) <= current_dt]
        baseline = None
        if eligible:
            if cutoff_dt is None:
                baseline = eligible[0]
            else:
                before = [snap for snap in eligible if _parse_dt(snap["recorded_at"]) <= cutoff_dt]
                baseline = before[-1] if before else eligible[0]
        baseline_skills = {skill: int(baseline["skills"].get(skill, 0)) for skill in self.game.skills} if baseline else dict(current_skills)
        baseline_at = baseline["recorded_at"] if baseline else current_at
        baseline_dt = _parse_dt(baseline_at)
        tracked_seconds = max(0.0, (current_dt - baseline_dt).total_seconds())

        per_skill_gain: dict[str, int] = {}
        per_skill_level_gain: dict[str, int] = {}
        skills_out: list[dict[str, Any]] = []
        total_gain = 0
        total_level_gain = 0
        for skill in self.game.skills:
            cur_xp = current_skills[skill]
            base_xp = baseline_skills[skill]
            gain = max(0, cur_xp - base_xp)
            base_level = level_from_xp(base_xp)
            cur_level = level_from_xp(cur_xp)
            level_gain = max(0, cur_level - base_level)
            per_skill_gain[skill] = gain
            per_skill_level_gain[skill] = level_gain
            total_gain += gain
            total_level_gain += level_gain
            skills_out.append(
                {
                    "name": skill,
                    "xp": cur_xp,
                    "level": cur_level,
                    "virtualLevel": skill_entry(skill, cur_xp)["virtualLevel"],
                    "baselineXp": base_xp,
                    "gainedXp": gain,
                    "gainedLevels": level_gain,
                    "share": 0.0,
                    "perDay": int(gain / (tracked_seconds / 86400)) if tracked_seconds > 0 else 0,
                }
            )
        for entry in skills_out:
            entry["share"] = round((entry["gainedXp"] / total_gain) * 100, 2) if total_gain > 0 else 0.0
        top_skill = max(skills_out, key=lambda s: (s["gainedXp"], s["xp"])) if skills_out else None

        # Timeline: snapshots inside the window plus baseline and current.
        points: list[dict[str, Any]] = []
        seen_times: set[str] = set()
        for snap in eligible:
            recorded = _parse_dt(snap["recorded_at"])
            if cutoff_dt is not None and recorded < cutoff_dt and snap is not baseline:
                continue
            if snap is baseline or (cutoff_dt is None) or recorded >= cutoff_dt:
                if snap["recorded_at"] not in seen_times:
                    points.append({"at": snap["recorded_at"], "totalXp": int(snap["total_xp"]), "totalLevel": int(snap["total_level"])})
                    seen_times.add(snap["recorded_at"])
        if baseline is not None and baseline["recorded_at"] not in seen_times:
            points.insert(0, {"at": baseline["recorded_at"], "totalXp": int(baseline["total_xp"]), "totalLevel": int(baseline["total_level"])})
            seen_times.add(baseline["recorded_at"])
        if current_at not in seen_times or points:
            points.append({"at": current_at, "totalXp": current_total_xp, "totalLevel": current_total_level})
        # Ensure chronological order and downsample for the chart.
        points.sort(key=lambda p: p["at"])
        if len(points) > MAX_TIMELINE_POINTS:
            step = (len(points) - 1) / (MAX_TIMELINE_POINTS - 1)
            points = [points[round(i * step)] for i in range(MAX_TIMELINE_POINTS)]
        # De-duplicate consecutive identical timestamps while keeping the last value.
        deduped: list[dict[str, Any]] = []
        for point in points:
            if deduped and deduped[-1]["at"] == point["at"]:
                deduped[-1] = point
            else:
                deduped.append(point)

        days = tracked_seconds / 86400
        return {
            "username": row["username"],
            "range": range_key,
            "hasHistory": has_history and tracked_seconds > 0,
            "effectiveSince": baseline_at,
            "currentAt": current_at,
            "trackedSeconds": int(tracked_seconds),
            "baseline": {"totalXp": sum(baseline_skills.values()), "totalLevel": sum(level_from_xp(xp) for xp in baseline_skills.values())},
            "current": {"totalXp": current_total_xp, "totalLevel": current_total_level},
            "gains": {
                "totalXp": total_gain,
                "totalLevels": total_level_gain,
                "perDay": int(total_gain / days) if days > 0 else 0,
                "perHour": int(total_gain / (tracked_seconds / 3600)) if tracked_seconds > 0 else 0,
                "topSkill": top_skill["name"] if top_skill and top_skill["gainedXp"] > 0 else None,
            },
            "skills": skills_out,
            "timeline": deduped,
            "snapshotCount": len(snapshots),
        }

    # -------------------------------------------------------------- equipment
    def build_equipment(self, row: Mapping[str, Any]) -> tuple[list[dict[str, Any]], int]:
        raw = {}
        try:
            raw = json.loads(row.get("equipment_json") or "{}")
        except (TypeError, ValueError):
            raw = {}
        if not isinstance(raw, dict):
            raw = {}
        slots: list[dict[str, Any]] = []
        total_value = 0
        for key, label in EQUIPMENT_SLOTS:
            entry = raw.get(key)
            item_id = None
            resolved = None
            if isinstance(entry, Mapping):
                item_id = int(entry.get("itemId") or entry.get("item_id") or 0) or None
                fallback_name = entry.get("name")
                fallback_unit = int(entry.get("unitValue", 0) or 0)
                fallback_alch = int(entry.get("alch", 0) or 0)
            elif isinstance(entry, (int, float)):
                item_id = int(entry) or None
                fallback_name, fallback_unit, fallback_alch = None, 0, 0
            else:
                fallback_name, fallback_unit, fallback_alch = None, 0, 0
            if item_id:
                resolved = self.resolve_item(
                    item_id,
                    1,
                    name_fallback=fallback_name,
                    unit_fallback=fallback_unit,
                    alch_fallback=fallback_alch,
                )
                total_value += resolved["value"]
            slots.append(
                {
                    "slot": key,
                    "label": label,
                    "itemId": item_id,
                    "name": resolved["name"] if resolved else None,
                    "unitValue": resolved["unitValue"] if resolved else 0,
                    "value": resolved["value"] if resolved else 0,
                    "alchValue": resolved["alchValue"] if resolved else 0,
                    "priceKnown": resolved["priceKnown"] if resolved else False,
                }
            )
        return slots, int(total_value)

    # ---------------------------------------------------------- summary helpers
    def summary_for_profile(self, profile_id: int, equipment_value: int = 0) -> dict[str, int]:
        events = self.db.get_loot_events(profile_id)
        history_rows = self.db.get_loot_history(profile_id)
        live_totals = aggregate_live_events(events)
        history_by_key = {h["source_key"]: h for h in history_rows}
        keys = set(live_totals) | set(history_by_key)
        loot_value = 0
        loot_kills = 0
        for key in keys:
            hist = history_by_key.get(key)
            live = live_totals.get(key)
            kills = int(hist["kills"]) if hist else 0
            items_qty: dict[int, int] = {}
            if hist:
                _items_add(items_qty, hist.get("items", []))
                base_kills = int(hist.get("baseline_live_kills", 0))
                base_items = {int(k): int(v) for k, v in (hist.get("baseline_live_items") or {}).items()}
                if live:
                    kills += max(0, int(live["kills"]) - base_kills)
                    for item_id in set(live["items"]) | set(base_items):
                        delta = int(live["items"].get(item_id, 0)) - int(base_items.get(item_id, 0))
                        if delta > 0:
                            items_qty[item_id] = items_qty.get(item_id, 0) + delta
            elif live:
                kills = int(live["kills"])
                for item_id, qty in live["items"].items():
                    items_qty[item_id] = items_qty.get(item_id, 0) + qty
            loot_kills += kills
            loot_value += sum(self.prices.price(iid, 0) * qty for iid, qty in items_qty.items())

        bank_items = self.db.get_bank_items(profile_id)
        bank_value = 0
        bank_alch = 0
        for item in bank_items:
            iid = int(item["item_id"])
            qty = int(item["quantity"])
            bank_value += self.prices.price(iid, int(item.get("unit_value", 0) or 0)) * qty
            bank_alch += self.prices.alch(iid, int(item.get("alch_value", 0) or 0)) * qty
        return {
            "lootValue": int(loot_value),
            "lootKills": int(loot_kills),
            "lootSources": len([k for k in keys if k]),
            "bankValue": int(bank_value),
            "bankAlch": int(bank_alch),
            "bankUniqueItems": len(bank_items),
            "bankItems": sum(int(item["quantity"]) for item in bank_items),
            "equipmentValue": int(equipment_value),
        }


_UNSET_TRACKER = UNSET
