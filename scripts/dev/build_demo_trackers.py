#!/usr/bin/env python3
"""Build the rich Demo tracker dataset (loot, bank, equipment, XP history).

Writes ``server/seed/demo_trackers.json`` and downloads item icons into
``server/seed/icons/`` so the Demo profile looks complete offline. The real
Bakerisbeter seed is never touched by this script.
"""

from __future__ import annotations

import json
import math
import random
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SEED = ROOT / "server" / "seed"
ICON_DIR = SEED / "icons"
CDN = "https://cdn.runeprofile.com/item/{item_id}.png"
UA = "RuneProgress/1.0 (local OSRS progress tracker; personal use)"

FINAL_AT = datetime(2026, 5, 16, 18, 13, 50, tzinfo=timezone.utc)


def iso(moment: datetime) -> str:
    return moment.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.") + f"{moment.microsecond // 1000:03d}Z"


def load_catalog() -> tuple[dict[str, dict], dict[str, int]]:
    prices = json.loads((SEED / "prices.json").read_text())["items"]
    by_name: dict[str, list[tuple[int, dict]]] = {}
    for key, entry in prices.items():
        by_name.setdefault(entry["n"].strip().lower(), []).append((int(key), entry))
    return prices, by_name


PRICES, BY_NAME = load_catalog()
WARNINGS: list[str] = []


def resolve(name: str, prefer_positive: bool = True) -> int | None:
    candidates = BY_NAME.get(name.strip().lower(), [])
    if not candidates:
        WARNINGS.append(f"unknown item name: {name}")
        return None
    positive = [c for c in candidates if c[1]["p"] > 0]
    if prefer_positive and positive:
        return max(positive, key=lambda c: c[1]["p"])[0]
    return max(candidates, key=lambda c: c[1]["p"])[0]


def items_from(pairs: list[tuple[str, int]]) -> list[dict]:
    merged: dict[int, int] = {}
    for name, qty in pairs:
        item_id = resolve(name)
        if item_id is None:
            continue
        merged[item_id] = merged.get(item_id, 0) + qty
    return [{"id": iid, "qty": qty} for iid, qty in merged.items()]


EQUIPMENT = [
    {"slot": "head", "itemId": 26382},
    {"slot": "cape", "itemId": 21295},
    {"slot": "amulet", "itemId": 19553},
    {"slot": "weapon", "itemId": 22486},
    {"slot": "body", "itemId": 26384},
    {"slot": "shield", "itemId": 22477},
    {"slot": "legs", "itemId": 26386},
    {"slot": "gloves", "itemId": 26235},
    {"slot": "boots", "itemId": 31088},
    {"slot": "ring", "itemId": 28307},
    {"slot": "ammo", "itemId": 11212},
]

BANK = [
    ("Coins", 2_847_391_552),
    ("Twisted bow", 1),
    ("Scythe of Vitur (uncharged)", 1),
    ("Tumeken's shadow (uncharged)", 1),
    ("Torva full helm", 1),
    ("Torva platebody", 1),
    ("Torva platelegs", 1),
    ("Masori body (f)", 1),
    ("Masori chaps (f)", 1),
    ("Masori mask (f)", 1),
    ("Virtus mask", 1),
    ("Virtus robe top", 1),
    ("Virtus robe bottom", 1),
    ("Ancestral hat", 1),
    ("Ancestral robe top", 1),
    ("Ancestral robe bottom", 1),
    ("Infernal cape", 1),
    ("Fire cape", 1),
    ("Necklace of anguish", 1),
    ("Amulet of torture", 1),
    ("Zaryte vambraces", 1),
    ("Avernic treads", 1),
    ("Primordial boots", 1),
    ("Pegasian boots", 1),
    ("Eternal boots", 1),
    ("Ultor ring", 1),
    ("Venator ring", 1),
    ("Magus ring", 1),
    ("Bellator ring", 1),
    ("Osmumten's fang", 1),
    ("Elidinis' ward", 1),
    ("Dragon defender", 1),
    ("Avernic defender hilt", 3),
    ("Dragon warhammer", 1),
    ("Venator bow (uncharged)", 1),
    ("Dragon hunter crossbow", 1),
    ("Dinh's bulwark", 1),
    ("Kodai insignia", 1),
    ("Elder maul", 1),
    ("Dragon claws", 1),
    ("Ghrazi rapier", 1),
    ("Justiciar faceguard", 1),
    ("Justiciar chestguard", 1),
    ("Justiciar legguards", 1),
    ("Bandos chestplate", 1),
    ("Bandos tassets", 1),
    ("Bandos boots", 1),
    ("Nihil horn", 1),
    ("Zaryte crossbow", 1),
    ("Occult necklace", 1),
    ("Trident of the Seas (full)", 1),
    ("Toxic blowpipe (empty)", 1),
    ("Ahrim's robetop", 1),
    ("Ahrim's robeskirt", 1),
    ("Dharok's platebody", 1),
    ("Dharok's platelegs", 1),
    ("Verac's plateskirt", 1),
    ("Guthan's platebody", 1),
    ("Karil's leathertop", 1),
    ("Karil's leatherskirt", 1),
    ("Saradomin brew(4)", 420),
    ("Super restore(4)", 380),
    ("Prayer potion(4)", 260),
    ("Super combat potion(4)", 90),
    ("Ranging potion(4)", 75),
    ("Stamina potion(4)", 110),
    ("Cooked karambwan", 1240),
    ("Manta ray", 860),
    ("Shark", 2300),
    ("Anglerfish", 540),
    ("Death rune", 48000),
    ("Blood rune", 32000),
    ("Soul rune", 14500),
    ("Nature rune", 22000),
    ("Law rune", 12000),
    ("Cosmic rune", 9500),
    ("Astral rune", 16000),
    ("Wrath rune", 8500),
    ("Fire rune", 85000),
    ("Water rune", 72000),
    ("Earth rune", 61000),
    ("Air rune", 93000),
    ("Chaos rune", 38000),
    ("Magic logs", 4200),
    ("Redwood logs", 3100),
    ("Yew logs", 6800),
    ("Dragon bones", 1400),
    ("Superior dragon bones", 620),
    ("Hydra bones", 430),
    ("Raw shark", 850),
    ("Runite ore", 310),
    ("Adamantite ore", 1250),
    ("Coal", 8400),
    ("Gold ore", 3600),
    ("Uncut dragonstone", 85),
    ("Onyx", 6),
    ("Zenyte", 12),
    ("Celastrus bark", 720),
    ("Snapdragon", 460),
    ("Grimy torstol", 290),
    ("Torstol", 310),
    ("Dragon arrow", 12500),
    ("Diamond dragon bolts (e)", 8400),
    ("Ruby dragon bolts (e)", 5200),
    ("Steel cannonball", 25000),
]


HISTORY = [
    ("Zulrah", 412, [
        ("Magic fang", 2), ("Serpentine visage", 1), ("Tanzanite fang", 3), ("Tanzanite mutagen", 1),
        ("Onyx", 12), ("Zulrah's scales", 58400), ("Uncut dragonstone", 86), ("Runite ore", 320),
        ("Magic logs", 420), ("Raw shark", 510), ("Coal", 1100), ("Dragon bones", 180),
    ]),
    ("Vorkath", 327, [
        ("Draconic visage", 2), ("Skeletal visage", 1), ("Dragonbone necklace", 1),
        ("Superior dragon bones", 310), ("Dragon bones", 480), ("Uncut dragonstone", 64),
        ("Magic logs", 360), ("Runite ore", 270), ("Coal", 980), ("Onyx", 4),
    ]),
    ("Alchemical Hydra", 327, [
        ("Hydra's claw", 1), ("Ikkle Hydra", 1), ("Hydra bones", 1840), ("Dragon bones", 220),
        ("Uncut dragonstone", 38), ("Magic logs", 190), ("Coal", 760), ("Runite ore", 180),
    ]),
    ("Cerberus", 388, [
        ("Primordial crystal", 2), ("Pegasian crystal", 1), ("Eternal crystal", 1), ("Smouldering stone", 2),
        ("Hellpuppy", 1), ("Jar of Souls", 2), ("Superior dragon bones", 780), ("Dragon bones", 560),
        ("Uncut dragonstone", 45), ("Onyx", 2),
    ]),
    ("General Graardor", 231, [
        ("Bandos chestplate", 1), ("Bandos tassets", 2), ("Bandos hilt", 3), ("Bandos boots", 2),
        ("Nature rune", 6400), ("Coal", 2400), ("Dragon bones", 110), ("Ranging potion(4)", 36),
    ]),
    ("Chambers of Xeric", 87, [
        ("Dexterous prayer scroll", 2), ("Arcane prayer scroll", 2), ("Twisted bow", 1), ("Kodai insignia", 1),
        ("Elder maul", 1), ("Dragon claws", 3), ("Ancestral robe top", 1), ("Ancestral robe bottom", 1),
        ("Ancestral hat", 1), ("Onyx", 4), ("Dragon arrow", 3200), ("Ruby dragon bolts (e)", 1400),
    ]),
    ("Theatre of Blood", 34, [
        ("Scythe of Vitur (uncharged)", 1), ("Avernic defender hilt", 2), ("Justiciar faceguard", 1),
        ("Justiciar chestguard", 1), ("Justiciar legguards", 1), ("Ghrazi rapier", 1), ("Onyx", 8),
        ("Death rune", 12000),
    ]),
    ("Tombs of Amascut", 46, [
        ("Osmumten's fang", 2), ("Elidinis' ward", 2), ("Masori mask (f)", 1), ("Masori body (f)", 1),
        ("Masori chaps (f)", 1), ("Tumeken's shadow (uncharged)", 1), ("Thread of Elidinis", 3),
        ("Onyx", 3), ("Death rune", 12000), ("Soul rune", 3600),
    ]),
    ("Nex", 41, [
        ("Torva full helm", 1), ("Torva platebody", 1), ("Torva platelegs", 1), ("Nihil horn", 2),
        ("Zaryte vambraces", 1), ("Ancient hilt", 1), ("Onyx", 2), ("Super restore(4)", 180),
    ]),
    ("Abyssal Sire", 143, [
        ("Abyssal orphan", 1), ("Unsired", 3), ("Abyssal head", 2), ("Bludgeon spine", 1), ("Bludgeon claw", 1),
        ("Bludgeon axon", 2), ("Jar of Miasma", 1), ("Abyssal dagger", 2), ("Abyssal whip", 3),
        ("Superior dragon bones", 140), ("Onyx", 2),
    ]),
    ("Kraken", 275, [
        ("Kraken tentacle", 4), ("Trident of the Seas (full)", 2), ("Jar of Dirt", 1),
        ("Superior dragon bones", 210), ("Onyx", 1), ("Coins", 1850000),
    ]),
    ("Phantom Muspah", 94, [
        ("Venator shard", 5), ("Venator bow (uncharged)", 1), ("Onyx", 2),
        ("Superior dragon bones", 120), ("Ranging potion(4)", 24),
    ]),
    ("Vardorvis", 118, [
        ("Ultor vestige", 1), ("Onyx", 3), ("Superior dragon bones", 90), ("Dragon bones", 140),
    ]),
    ("Wintertodt", 187, [
        ("Magic logs", 620), ("Yew logs", 840), ("Redwood logs", 180), ("Uncut dragonstone", 16),
        ("Onyx", 1), ("Coins", 214000),
    ]),
]

LIVE_EVENTS = [
    ("Zulrah", "NPC", 725, 1, "2026-05-16T17:42:10Z", [("Tanzanite fang", 1), ("Zulrah's scales", 180), ("Onyx", 1), ("Uncut dragonstone", 2), ("Magic logs", 12)]),
    ("Alchemical Hydra", "NPC", 426, 1, "2026-05-16T16:08:44Z", [("Hydra's claw", 1), ("Hydra bones", 2), ("Dragon bones", 1), ("Coal", 84), ("Runite ore", 4)]),
    ("Vorkath", "NPC", 732, 1, "2026-05-16T00:42:19Z", [("Draconic visage", 1), ("Superior dragon bones", 2), ("Dragon bones", 12), ("Uncut dragonstone", 1), ("Magic logs", 24)]),
    ("Cerberus", "NPC", 318, 1, "2026-05-15T22:15:33Z", [("Primordial crystal", 1), ("Superior dragon bones", 4), ("Dragon bones", 6), ("Uncut dragonstone", 1), ("Coal", 48)]),
    ("General Graardor", "NPC", 624, 1, "2026-05-15T20:31:05Z", [("Bandos tassets", 1), ("Bandos boots", 1), ("Nature rune", 120), ("Coal", 40), ("Ranging potion(4)", 1)]),
    ("Theatre of Blood", "EVENT", 0, 1, "2026-05-14T23:18:02Z", [("Avernic defender hilt", 1), ("Justiciar legguards", 1), ("Onyx", 2), ("Death rune", 1800)]),
    ("Zulrah", "NPC", 725, 1, "2026-05-14T21:04:12Z", [("Magic fang", 1), ("Zulrah's scales", 160), ("Uncut dragonstone", 1), ("Runite ore", 8), ("Raw shark", 20)]),
    ("Chambers of Xeric", "EVENT", 0, 1, "2026-05-13T22:48:55Z", [("Dexterous prayer scroll", 1), ("Onyx", 1), ("Dragon arrow", 240), ("Ruby dragon bolts (e)", 96)]),
    ("Tombs of Amascut", "EVENT", 0, 1, "2026-05-12T19:22:40Z", [("Osmumten's fang", 1), ("Thread of Elidinis", 1), ("Onyx", 1), ("Soul rune", 360)]),
    ("Nex", "NPC", 1001, 1, "2026-05-11T18:05:27Z", [("Nihil horn", 1), ("Ancient hilt", 1), ("Onyx", 1), ("Super restore(4)", 18)]),
    ("Abyssal Sire", "NPC", 350, 1, "2026-05-10T15:37:49Z", [("Abyssal whip", 1), ("Abyssal dagger", 1), ("Bludgeon axon", 1), ("Onyx", 1), ("Coal", 42)]),
    ("Kraken", "NPC", 291, 1, "2026-05-09T14:11:08Z", [("Kraken tentacle", 1), ("Trident of the Seas (full)", 1), ("Coins", 28400), ("Onyx", 1)]),
    ("Wintertodt", "EVENT", 0, 1, "2026-05-08T23:50:31Z", [("Magic logs", 18), ("Yew logs", 22), ("Redwood logs", 6), ("Uncut dragonstone", 1)]),
    ("Master Farmer", "PICKPOCKET", 0, 1, "2026-05-07T18:20:16Z", [("Snapdragon", 3), ("Grimy torstol", 2), ("Torstol", 1), ("Coins", 4200)]),
]


def bank_items() -> tuple[list[dict], int, int]:
    pairs = []
    missing = []
    for name, qty in BANK:
        item_id = resolve(name)
        if item_id is None:
            missing.append(name)
            continue
        pairs.append({"id": item_id, "qty": qty})
    total_value = sum(PRICES[str(item["id"])]["p"] * item["qty"] for item in pairs)
    total_alch = sum(PRICES[str(item["id"])]["a"] * item["qty"] for item in pairs)
    print(f"bank: {len(pairs)} items, value={total_value:,}, alch={total_alch:,}; missing={missing}")
    return pairs, total_value, total_alch


def bank_history(items: list[dict], total_value: int, total_alch: int) -> list[dict]:
    rng = random.Random(117)
    history = []
    unique = len(items)
    item_count = sum(item["qty"] for item in items)
    points = 16
    for index in range(points - 1):
        days_ago = (points - 1 - index) * 3
        t = index / (points - 1)
        growth = 0.70 + 0.30 * t + 0.022 * math.sin(index * 1.7) + rng.uniform(-0.012, 0.012)
        value = int(total_value * growth)
        alch = int(total_alch * (0.82 + 0.18 * t + 0.01 * math.sin(index * 2.3)))
        history.append({
            "capturedAt": iso(FINAL_AT - timedelta(days=days_ago)),
            "totalValue": value,
            "totalAlch": alch,
            "uniqueItems": max(40, int(unique * (0.72 + 0.28 * t))),
            "itemCount": int(item_count * (0.7 + 0.3 * t)),
        })
    history.append({
        "capturedAt": iso(FINAL_AT),
        "items": [{"id": item["id"], "quantity": item["qty"]} for item in items],
    })
    return history


def xp_snapshots() -> list[dict]:
    demo = json.loads((SEED / "demo.json").read_text())
    current = {skill["name"]: int(skill["xp"]) for skill in demo["skills"]}
    base = {}
    for index, (name, xp) in enumerate(current.items()):
        if xp >= 200_000_000:
            base[name] = xp
        elif xp >= 14_000_000:
            gain = max(0, int((xp - 13_034_431) * (0.07 + (index % 5) * 0.006)))
            base[name] = xp - gain
        else:
            gain = max(0, int(xp * (0.045 + (index % 4) * 0.008)))
            base[name] = max(0, xp - gain)
    days = 30
    snapshots = []
    for d in range(days):
        skills = {}
        for index, (name, xp) in enumerate(current.items()):
            start = base[name]
            progress = d / (days - 1)
            # Slight per-skill curve so the timeline looks like real play sessions.
            curved = progress ** (1.0 + ((index % 4) * 0.06))
            gained = xp - start
            wobble = int(gained * 0.03 * math.sin(d * 0.8 + index))
            value = start + int(gained * curved) + (wobble if 0 < d < days - 1 else 0)
            skills[name] = max(start, min(xp, value))
        snapshots.append({"recordedAt": iso(FINAL_AT - timedelta(days=days - 1 - d)), "skills": skills})
    snapshots[-1]["skills"] = dict(current)
    total_gain = sum(current[k] - base[k] for k in current)
    print(f"xp: {len(snapshots)} daily snapshots, 30d gain={total_gain:,}")
    return snapshots


def fetch_icon(item_id: int) -> tuple[int, bool]:
    path = ICON_DIR / f"{item_id}.png"
    if path.exists() and path.stat().st_size > 80:
        return item_id, True
    try:
        request = urllib.request.Request(CDN.format(item_id=item_id), headers={"User-Agent": UA, "Accept": "image/png"})
        with urllib.request.urlopen(request, timeout=15) as response:
            data = response.read(200_000)
        if not data.startswith(b"\x89PNG"):
            return item_id, False
        path.write_bytes(data)
        return item_id, True
    except Exception:
        return item_id, False


def main() -> None:
    ICON_DIR.mkdir(parents=True, exist_ok=True)
    items, total_value, total_alch = bank_items()
    bank = bank_history(items, total_value, total_alch)

    loot_history = []
    for index, (source, kills, pairs) in enumerate(HISTORY):
        first = FINAL_AT - timedelta(days=180 - index * 7)
        last = FINAL_AT - timedelta(days=18 + index % 5)
        loot_history.append({
            "source": source,
            "sourceType": "EVENT" if source in ("Wintertodt", "Theatre of Blood", "Tombs of Amascut", "Chambers of Xeric") else "NPC",
            "kills": kills,
            "firstAt": iso(first),
            "lastAt": iso(last),
            "items": items_from(pairs),
        })

    loot_events = []
    for index, (source, source_type, combat, amount, when, pairs) in enumerate(LIVE_EVENTS):
        parsed = datetime.fromisoformat(when.replace("Z", "+00:00"))
        loot_events.append({
            "eventId": f"demo-loot-{index:04d}",
            "source": source,
            "sourceType": source_type,
            "combatLevel": combat,
            "amount": amount,
            "createdAt": iso(parsed),
            "items": items_from(pairs),
        })

    out = {
        "note": "Synthetic showcase data for the Demo profile only. Not real player data.",
        "equipment": EQUIPMENT,
        "bankHistory": bank,
        "lootHistory": loot_history,
        "lootEvents": loot_events,
        "xpSnapshots": xp_snapshots(),
    }
    (SEED / "demo_trackers.json").write_text(json.dumps(out, separators=(",", ":")))
    print("wrote demo_trackers.json", (SEED / "demo_trackers.json").stat().st_size, "bytes")
    if WARNINGS:
        print("warnings:", sorted(set(WARNINGS)))

    # Download icons for everything referenced (including equipment, bank, loot).
    ids: set[int] = set()
    for entry in EQUIPMENT:
        ids.add(entry["itemId"])
    for snap in bank:
        for item in snap.get("items", []):
            ids.add(item["id"])
    for section in ("lootHistory", "lootEvents"):
        for source in out[section]:
            for item in source["items"]:
                ids.add(item["id"])
    existing = {int(p.stem) for p in ICON_DIR.glob("*.png")}
    todo = sorted(ids - existing)
    print(f"icons: {len(ids)} referenced, {len(existing)} cached, fetching {len(todo)}")
    if todo:
        with ThreadPoolExecutor(max_workers=10) as pool:
            results = list(pool.map(fetch_icon, todo))
        failures = [iid for iid, ok in results if not ok]
        print(f"icons fetched: {sum(1 for _, ok in results if ok)}/{len(results)}; unavailable: {len(failures)}")


if __name__ == "__main__":
    main()
