"""Seed the local database with Bakerisbeter's real snapshot and a rich Demo profile."""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any

from .game_data import GameData
from .service import ProfileService

SEED_DIR = Path(__file__).resolve().parent / "seed"

# Showcase kill counts / personal bests for the Demo profile only. They are
# applied to the matching collection log page counters (keys come from the
# game data) so the demo exercises KC/PB display without touching real data.
_DEMO_KC = {
    "Abyssal Sire": 143,
    "Alchemical Hydra": 327,
    "Amoxliatl": 12,
    "Araxxor": 54,
    "Barrows Chests": 212,
    "Brutus": 21,
    "Bryophyta": 19,
    "Callisto and Artio": 47,
    "Cerberus": 388,
    "Chaos Elemental": 36,
    "Chaos Fanatic": 42,
    "Commander Zilyana": 198,
    "Corporeal Beast": 120,
    "Crazy Archaeologist": 25,
    "Dagannoth Kings": 604,
    "Deranged Archaeologist": 17,
    "Doom of Mokhaiotl": 8,
    "Duke Sucellus": 63,
    "The Fight Caves": 11,
    "Fortis Colosseum": 27,
    "The Gauntlet": 221,
    "General Graardor": 231,
    "Giant Mole": 250,
    "Grotesque Guardians": 164,
    "Hespori": 58,
    "The Hueycoatl": 17,
    "The Inferno": 4,
    "Kalphite Queen": 95,
    "King Black Dragon": 310,
    "Kraken": 275,
    "Kree'arra": 176,
    "K'ril Tsutsaroth": 202,
    "The Leviathan": 72,
    "Maggot King": 15,
    "Moons of Peril": 76,
    "Nex": 41,
    "The Nightmare": 57,
    "Obor": 14,
    "Phantom Muspah": 94,
    "Royal Titans": 22,
    "Sarachnis": 221,
    "Scorpia": 33,
    "Scurrius": 33,
    "Shellbane Gryphon": 6,
    "Skotizo": 27,
    "Tempoross": 142,
    "The Mad Angel": 5,
    "Thermonuclear Smoke Devil": 188,
    "Vardorvis": 118,
    "Venenatis and Spindel": 64,
    "Vet'ion and Calvar'ion": 59,
    "Vorkath": 412,
    "The Whisperer": 81,
    "Wintertodt": 187,
    "Yama": 9,
    "Zalcano": 65,
    "Zulrah": 509,
    "Chambers of Xeric": 87,
    "Chambers of Xeric: Challenge Mode": 12,
    "Theatre of Blood": 34,
    "Tombs of Amascut": 46,
    "Tombs of Amascut: Expert Mode": 7,
}

_DEMO_PB = {
    "Abyssal Sire": 71.4,
    "Alchemical Hydra": 64.8,
    "Araxxor": 118.2,
    "Cerberus": 52.6,
    "Commander Zilyana": 58.1,
    "Duke Sucellus": 79.3,
    "The Gauntlet": 412.5,
    "General Graardor": 54.9,
    "The Inferno": 4021.7,
    "Kree'arra": 61.2,
    "K'ril Tsutsaroth": 67.3,
    "The Leviathan": 96.4,
    "Phantom Muspah": 123.7,
    "The Fight Caves": 1987.2,
    "Theatre of Blood": 1342.8,
    "Tombs of Amascut": 1560.2,
    "Vardorvis": 104.1,
    "Vorkath": 91.2,
    "The Whisperer": 88.6,
    "Zulrah": 58.4,
    "Chambers of Xeric": 1622.9,
    "Chambers of Xeric: Challenge Mode": 2114.3,
}


def _collect_demo_counters(game: GameData) -> tuple[dict[str, int], dict[str, float]]:
    kill_counts: dict[str, int] = {}
    personal_bests: dict[str, float] = {}
    for tab in game.clog_tabs:
        for page in tab["pages"]:
            name = page["name"]
            for counter in page.get("counters") or []:
                keys = counter.get("keys") or []
                if not keys:
                    continue
                if counter.get("type") == "kc" and name in _DEMO_KC:
                    kill_counts[keys[0]] = int(_DEMO_KC[name])
                elif counter.get("type") == "pb" and name in _DEMO_PB:
                    personal_bests[keys[0]] = float(_DEMO_PB[name])
    return kill_counts, personal_bests


def ensure_seeded(service: ProfileService, game: GameData, seed_dir: Path | None = None) -> list[str]:
    """Import missing seed profiles. Idempotent; returns usernames added."""
    directory = seed_dir or SEED_DIR
    added: list[str] = []

    baker_path = directory / "bakerisbeter.json"
    if baker_path.exists() and service.db.get_profile("bakerisbeter") is None:
        snapshot: dict[str, Any] = json.loads(baker_path.read_text(encoding="utf-8"))
        added.append(service.seed_snapshot(snapshot, username="Bakerisbeter", source="seed"))

    demo_path = directory / "demo.json"
    if demo_path.exists() and service.db.get_profile("demo") is None:
        snapshot = json.loads(demo_path.read_text(encoding="utf-8"))
        kc, pb = _collect_demo_counters(game)
        tracker_data = None
        tracker_path = directory / "demo_trackers.json"
        if tracker_path.exists():
            tracker_data = json.loads(tracker_path.read_text(encoding="utf-8"))
        added.append(
            service.seed_snapshot(
                snapshot,
                username="Demo",
                extra_kill_counts=kc,
                extra_personal_bests=pb,
                source="seed",
                tracker_data=tracker_data,
            )
        )
    return added
