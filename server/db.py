"""SQLite persistence layer.

All SQL in the project lives here. A single connection is guarded by a
re-entrant lock so the threaded HTTP server can serve requests concurrently
without sharing transactions; SQLite WAL mode keeps reads fast.
"""

from __future__ import annotations

import json
import sqlite3
import threading
from contextlib import contextmanager
from pathlib import Path
from typing import Any, Iterator, Mapping, Sequence

SCHEMA_VERSION = 2

SCHEMA = """
CREATE TABLE IF NOT EXISTS settings_meta (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS profiles (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    username TEXT NOT NULL,
    username_key TEXT NOT NULL UNIQUE,
    account_type INTEGER NOT NULL DEFAULT 0,
    clan_json TEXT,
    group_name TEXT,
    gim_group_size INTEGER,
    skills_json TEXT NOT NULL DEFAULT '{}',
    quests_json TEXT NOT NULL DEFAULT '{}',
    diaries_json TEXT NOT NULL DEFAULT '[]',
    ca_varps_json TEXT NOT NULL DEFAULT '{}',
    kill_counts_json TEXT NOT NULL DEFAULT '{}',
    personal_bests_json TEXT NOT NULL DEFAULT '{}',
    equipment_json TEXT,
    source TEXT NOT NULL DEFAULT 'plugin',
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    last_sync_at TEXT,
    last_sync_source TEXT
);

CREATE TABLE IF NOT EXISTS profile_items (
    profile_id INTEGER NOT NULL REFERENCES profiles(id) ON DELETE CASCADE,
    item_id INTEGER NOT NULL,
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    first_obtained_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    PRIMARY KEY (profile_id, item_id)
);

CREATE TABLE IF NOT EXISTS activities (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    profile_id INTEGER NOT NULL REFERENCES profiles(id) ON DELETE CASCADE,
    type TEXT NOT NULL,
    data_json TEXT NOT NULL,
    created_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_activities_profile_id ON activities(profile_id, id DESC);
CREATE INDEX IF NOT EXISTS idx_activities_profile_type ON activities(profile_id, type);

CREATE TABLE IF NOT EXISTS sync_log (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    profile_id INTEGER,
    username TEXT NOT NULL,
    synced_at TEXT NOT NULL,
    event_source TEXT,
    client_version TEXT,
    sync_id TEXT UNIQUE,
    items_received INTEGER NOT NULL DEFAULT 0,
    items_added INTEGER NOT NULL DEFAULT 0,
    activities_count INTEGER NOT NULL DEFAULT 0,
    duration_ms INTEGER NOT NULL DEFAULT 0,
    ok INTEGER NOT NULL DEFAULT 1,
    message TEXT,
    result_json TEXT
);
CREATE INDEX IF NOT EXISTS idx_sync_log_synced_at ON sync_log(id DESC);

-- Loot Tracker: aggregate history imported from RuneLite's own Loot Tracker config
-- plus individually recorded live loot events.
CREATE TABLE IF NOT EXISTS loot_history (
    profile_id INTEGER NOT NULL REFERENCES profiles(id) ON DELETE CASCADE,
    source_key TEXT NOT NULL,
    source TEXT NOT NULL,
    source_type TEXT NOT NULL DEFAULT 'NPC',
    kills INTEGER NOT NULL DEFAULT 0,
    items_json TEXT NOT NULL DEFAULT '[]',
    first_at TEXT,
    last_at TEXT,
    baseline_live_kills INTEGER NOT NULL DEFAULT 0,
    baseline_live_items_json TEXT NOT NULL DEFAULT '{}',
    imported_at TEXT NOT NULL,
    PRIMARY KEY (profile_id, source_key)
);

CREATE TABLE IF NOT EXISTS loot_events (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    profile_id INTEGER NOT NULL REFERENCES profiles(id) ON DELETE CASCADE,
    event_id TEXT UNIQUE,
    source TEXT NOT NULL,
    source_key TEXT NOT NULL,
    source_type TEXT NOT NULL DEFAULT 'NPC',
    combat_level INTEGER NOT NULL DEFAULT 0,
    amount INTEGER NOT NULL DEFAULT 1,
    items_json TEXT NOT NULL,
    created_at TEXT NOT NULL,
    received_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_loot_events_profile_source ON loot_events(profile_id, source_key, id DESC);
CREATE INDEX IF NOT EXISTS idx_loot_events_profile_created ON loot_events(profile_id, created_at DESC);

-- Bank snapshots and the current bank contents.
CREATE TABLE IF NOT EXISTS bank_items (
    profile_id INTEGER NOT NULL REFERENCES profiles(id) ON DELETE CASCADE,
    item_id INTEGER NOT NULL,
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    name TEXT,
    unit_value INTEGER NOT NULL DEFAULT 0,
    alch_value INTEGER NOT NULL DEFAULT 0,
    updated_at TEXT NOT NULL,
    PRIMARY KEY (profile_id, item_id)
);

CREATE TABLE IF NOT EXISTS bank_snapshots (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    profile_id INTEGER NOT NULL REFERENCES profiles(id) ON DELETE CASCADE,
    captured_at TEXT NOT NULL,
    total_value INTEGER NOT NULL,
    total_alch INTEGER NOT NULL,
    item_count INTEGER NOT NULL,
    unique_items INTEGER NOT NULL,
    fingerprint TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_bank_snapshots_profile ON bank_snapshots(profile_id, id DESC);

-- XP snapshots recorded on plugin syncs for the XP tracker.
CREATE TABLE IF NOT EXISTS xp_snapshots (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    profile_id INTEGER NOT NULL REFERENCES profiles(id) ON DELETE CASCADE,
    recorded_at TEXT NOT NULL,
    total_xp INTEGER NOT NULL,
    total_level INTEGER NOT NULL,
    skills_json TEXT NOT NULL,
    source TEXT NOT NULL DEFAULT 'plugin',
    UNIQUE (profile_id, recorded_at)
);
CREATE INDEX IF NOT EXISTS idx_xp_snapshots_profile ON xp_snapshots(profile_id, id DESC);
"""

PROFILE_COLUMNS = (
    "id, username, username_key, account_type, clan_json, group_name, gim_group_size, "
    "skills_json, quests_json, diaries_json, ca_varps_json, kill_counts_json, "
    "personal_bests_json, equipment_json, source, created_at, updated_at, last_sync_at, last_sync_source"
)

UNSET = object()


class Database:
    def __init__(self, path: Path):
        self.path = Path(path)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        self._conn = sqlite3.connect(str(self.path), check_same_thread=False, timeout=10.0)
        self._conn.row_factory = sqlite3.Row
        with self._lock:
            self._conn.execute("PRAGMA journal_mode=WAL")
            self._conn.execute("PRAGMA foreign_keys=ON")
            self._conn.execute("PRAGMA busy_timeout=5000")
            self._conn.executescript(SCHEMA)
            self._migrate()
            self._conn.execute(
                "INSERT OR REPLACE INTO settings_meta(key, value) VALUES('schema_version', ?)",
                (str(SCHEMA_VERSION),),
            )
            self._conn.commit()

    def _migrate(self) -> None:
        """Additive migrations for databases created by earlier builds."""
        columns = {row["name"] for row in self._conn.execute("PRAGMA table_info(profiles)").fetchall()}
        if "equipment_json" not in columns:
            self._conn.execute("ALTER TABLE profiles ADD COLUMN equipment_json TEXT")

    def close(self) -> None:
        with self._lock:
            self._conn.close()

    @contextmanager
    def _transaction(self) -> Iterator[sqlite3.Connection]:
        with self._lock:
            try:
                self._conn.execute("BEGIN IMMEDIATE")
                yield self._conn
                self._conn.commit()
            except BaseException:
                self._conn.rollback()
                raise

    # ------------------------------------------------------------------ reads
    def ping(self) -> bool:
        with self._lock:
            row = self._conn.execute("SELECT 1 AS ok").fetchone()
            return bool(row and row["ok"] == 1)

    def count_profiles(self) -> int:
        with self._lock:
            row = self._conn.execute("SELECT COUNT(*) AS n FROM profiles").fetchone()
            return int(row["n"])

    def get_profile(self, username_key: str) -> dict[str, Any] | None:
        with self._lock:
            row = self._conn.execute(
                f"SELECT {PROFILE_COLUMNS} FROM profiles WHERE username_key = ?",
                (username_key,),
            ).fetchone()
            return dict(row) if row else None

    def get_profile_by_id(self, profile_id: int) -> dict[str, Any] | None:
        with self._lock:
            row = self._conn.execute(
                f"SELECT {PROFILE_COLUMNS} FROM profiles WHERE id = ?", (profile_id,)
            ).fetchone()
            return dict(row) if row else None

    def list_profiles(self) -> list[dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute(
                f"SELECT {PROFILE_COLUMNS} FROM profiles ORDER BY id ASC"
            ).fetchall()
            return [dict(row) for row in rows]

    def get_items(self, profile_id: int) -> list[dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute(
                "SELECT item_id, quantity, first_obtained_at, updated_at "
                "FROM profile_items WHERE profile_id = ? ORDER BY item_id ASC",
                (profile_id,),
            ).fetchall()
            return [dict(row) for row in rows]

    def get_activities(
        self,
        profile_id: int,
        *,
        limit: int = 20,
        before_id: int | None = None,
        types: Sequence[str] | None = None,
        newest_first: bool = True,
    ) -> list[dict[str, Any]]:
        clauses = ["profile_id = ?"]
        params: list[Any] = [profile_id]
        if before_id is not None:
            clauses.append("id < ?")
            params.append(before_id)
        if types:
            placeholders = ",".join("?" for _ in types)
            clauses.append(f"type IN ({placeholders})")
            params.extend(types)
        order = "DESC" if newest_first else "ASC"
        params.append(limit)
        sql = (
            "SELECT id, type, data_json, created_at FROM activities "
            f"WHERE {' AND '.join(clauses)} ORDER BY id {order} LIMIT ?"
        )
        with self._lock:
            rows = self._conn.execute(sql, params).fetchall()
        result = []
        for row in rows:
            try:
                data = json.loads(row["data_json"])
            except ValueError:
                data = {}
            result.append(
                {
                    "id": int(row["id"]),
                    "type": row["type"],
                    "data": data,
                    "createdAt": row["created_at"],
                }
            )
        return result

    def get_recent_item_dates(self, profile_id: int) -> dict[int, str]:
        """Earliest recorded obtain time per item, used for first-obtained labels."""
        with self._lock:
            rows = self._conn.execute(
                "SELECT item_id, first_obtained_at FROM profile_items WHERE profile_id = ?",
                (profile_id,),
            ).fetchall()
            return {int(row["item_id"]): row["first_obtained_at"] for row in rows}

    def get_sync_by_id(self, sync_id: str) -> dict[str, Any] | None:
        with self._lock:
            row = self._conn.execute(
                "SELECT * FROM sync_log WHERE sync_id = ?", (sync_id,)
            ).fetchone()
            return dict(row) if row else None

    def list_sync_log(self, limit: int = 20) -> list[dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute(
                "SELECT id, profile_id, username, synced_at, event_source, client_version, "
                "sync_id, items_received, items_added, activities_count, duration_ms, ok, message "
                "FROM sync_log ORDER BY id DESC LIMIT ?",
                (limit,),
            ).fetchall()
            return [dict(row) for row in rows]

    # ----------------------------------------------------------------- writes
    def delete_profile(self, username_key: str) -> bool:
        with self._transaction() as conn:
            cursor = conn.execute("DELETE FROM profiles WHERE username_key = ?", (username_key,))
            return cursor.rowcount > 0

    def commit_sync(
        self,
        *,
        existing_profile_id: int | None,
        username: str,
        username_key: str,
        account_type: int,
        clan: dict[str, Any] | None,
        group_name: str | None,
        gim_group_size: int | None,
        skills: Mapping[str, int],
        quests: Mapping[str, int],
        diaries: Sequence[Mapping[str, int]],
        ca_varps: Mapping[str, int],
        kill_counts: Mapping[str, int],
        personal_bests: Mapping[str, float],
        item_upserts: Mapping[int, int],
        activities: Sequence[Mapping[str, Any]],
        sync_entry: Mapping[str, Any] | None,
        now: str,
        source: str,
        created_at: str | None = None,
        updated_at: str | None = None,
        last_sync_at: str | None = None,
        item_dates: Mapping[int, str] | None = None,
        equipment_json: Any = UNSET,
        loot_events: Sequence[Mapping[str, Any]] | None = None,
        loot_history: Sequence[Mapping[str, Any]] | None = None,
        bank_snapshot: Mapping[str, Any] | None = None,
        xp_snapshot: Mapping[str, Any] | None = None,
    ) -> tuple[int, list[int]]:
        """Atomically persist a profile snapshot, merged items, activities and sync log.

        Returns ``(profile_id, activity_ids)`` where ``activity_ids`` follows the
        order of ``activities``.
        """
        with self._transaction() as conn:
            if existing_profile_id is None:
                cursor = conn.execute(
                    "INSERT INTO profiles(username, username_key, account_type, clan_json, group_name, "
                    "gim_group_size, skills_json, quests_json, diaries_json, ca_varps_json, "
                    "kill_counts_json, personal_bests_json, equipment_json, source, created_at, updated_at, "
                    "last_sync_at, last_sync_source) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    (
                        username,
                        username_key,
                        account_type,
                        json.dumps(clan) if clan else None,
                        group_name,
                        gim_group_size,
                        json.dumps(skills, separators=(",", ":")),
                        json.dumps(quests, separators=(",", ":")),
                        json.dumps(list(diaries), separators=(",", ":")),
                        json.dumps(ca_varps, separators=(",", ":")),
                        json.dumps(kill_counts, separators=(",", ":")),
                        json.dumps(personal_bests, separators=(",", ":")),
                        None if equipment_json is UNSET else equipment_json,
                        source,
                        created_at or now,
                        updated_at or now,
                        last_sync_at if last_sync_at is not None else now,
                        (sync_entry or {}).get("event_source"),
                    ),
                )
                profile_id = int(cursor.lastrowid)
            else:
                profile_id = existing_profile_id
                conn.execute(
                    "UPDATE profiles SET username = ?, account_type = ?, clan_json = ?, group_name = ?, "
                    "gim_group_size = ?, skills_json = ?, quests_json = ?, diaries_json = ?, "
                    "ca_varps_json = ?, kill_counts_json = ?, personal_bests_json = ?, source = ?, "
                    "updated_at = ?, last_sync_at = ?, last_sync_source = ? WHERE id = ?",
                    (
                        username,
                        account_type,
                        json.dumps(clan) if clan else None,
                        group_name,
                        gim_group_size,
                        json.dumps(skills, separators=(",", ":")),
                        json.dumps(quests, separators=(",", ":")),
                        json.dumps(list(diaries), separators=(",", ":")),
                        json.dumps(ca_varps, separators=(",", ":")),
                        json.dumps(kill_counts, separators=(",", ":")),
                        json.dumps(personal_bests, separators=(",", ":")),
                        source,
                        updated_at or now,
                        last_sync_at if last_sync_at is not None else now,
                        (sync_entry or {}).get("event_source"),
                        profile_id,
                    ),
                )
                if equipment_json is not UNSET:
                    conn.execute(
                        "UPDATE profiles SET equipment_json = ? WHERE id = ?",
                        (equipment_json, profile_id),
                    )

            for item_id, quantity in sorted(item_upserts.items()):
                conn.execute(
                    "INSERT INTO profile_items(profile_id, item_id, quantity, first_obtained_at, updated_at) "
                    "VALUES (?,?,?,?,?) "
                    "ON CONFLICT(profile_id, item_id) DO UPDATE SET "
                    "quantity = MAX(profile_items.quantity, excluded.quantity), updated_at = excluded.updated_at",
                    (
                        profile_id,
                        int(item_id),
                        int(quantity),
                        (item_dates or {}).get(int(item_id), now),
                        now,
                    ),
                )

            activity_ids: list[int] = []
            for activity in activities:
                cursor = conn.execute(
                    "INSERT INTO activities(profile_id, type, data_json, created_at) VALUES (?,?,?,?)",
                    (
                        profile_id,
                        activity["type"],
                        json.dumps(activity.get("data", {}), separators=(",", ":")),
                        activity.get("createdAt", now),
                    ),
                )
                activity_ids.append(int(cursor.lastrowid))

            self._write_tracker_rows(
                conn,
                profile_id=profile_id,
                now=now,
                loot_events=loot_events or [],
                loot_history=loot_history or [],
                bank_snapshot=bank_snapshot,
                xp_snapshot=xp_snapshot,
            )

            if sync_entry is not None:
                result_json = sync_entry.get("result_json")
                conn.execute(
                    "INSERT INTO sync_log(profile_id, username, synced_at, event_source, client_version, "
                    "sync_id, items_received, items_added, activities_count, duration_ms, ok, message, result_json) "
                    "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    (
                        profile_id,
                        username,
                        sync_entry.get("synced_at", now),
                        sync_entry.get("event_source"),
                        sync_entry.get("client_version"),
                        sync_entry.get("sync_id"),
                        int(sync_entry.get("items_received", 0)),
                        int(sync_entry.get("items_added", 0)),
                        int(sync_entry.get("activities_count", len(activities))),
                        int(sync_entry.get("duration_ms", 0)),
                        1 if sync_entry.get("ok", True) else 0,
                        sync_entry.get("message"),
                        result_json,
                    ),
                )
            return profile_id, activity_ids

    # ------------------------------------------------------------ tracker reads
    def existing_loot_event_ids(self, event_ids: Sequence[str]) -> set[str]:
        ids = [e for e in event_ids if e]
        if not ids:
            return set()
        found: set[str] = set()
        with self._lock:
            for start in range(0, len(ids), 400):
                chunk = ids[start : start + 400]
                placeholders = ",".join("?" for _ in chunk)
                rows = self._conn.execute(
                    f"SELECT event_id FROM loot_events WHERE event_id IN ({placeholders})", chunk
                ).fetchall()
                found.update(row["event_id"] for row in rows)
        return found

    def get_loot_events(self, profile_id: int, source_key: str | None = None) -> list[dict[str, Any]]:
        sql = (
            "SELECT id, event_id, source, source_key, source_type, combat_level, amount, items_json, "
            "created_at, received_at FROM loot_events WHERE profile_id = ?"
        )
        params: list[Any] = [profile_id]
        if source_key is not None:
            sql += " AND source_key = ?"
            params.append(source_key)
        sql += " ORDER BY id ASC"
        with self._lock:
            rows = self._conn.execute(sql, params).fetchall()
        result = []
        for row in rows:
            item = dict(row)
            item["items"] = _json_loads(item.pop("items_json"), [])
            item["id"] = int(item["id"])
            result.append(item)
        return result

    def get_loot_history(self, profile_id: int) -> list[dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute(
                "SELECT source_key, source, source_type, kills, items_json, first_at, last_at, "
                "baseline_live_kills, baseline_live_items_json, imported_at FROM loot_history WHERE profile_id = ?",
                (profile_id,),
            ).fetchall()
        result = []
        for row in rows:
            item = dict(row)
            item["items"] = _json_loads(item.pop("items_json"), [])
            item["baseline_live_items"] = _json_loads(item.pop("baseline_live_items_json"), {})
            result.append(item)
        return result

    def get_bank_items(self, profile_id: int) -> list[dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute(
                "SELECT item_id, quantity, name, unit_value, alch_value, updated_at FROM bank_items "
                "WHERE profile_id = ? ORDER BY item_id ASC",
                (profile_id,),
            ).fetchall()
        return [dict(row) for row in rows]

    def get_latest_bank_snapshot(self, profile_id: int) -> dict[str, Any] | None:
        with self._lock:
            row = self._conn.execute(
                "SELECT id, captured_at, total_value, total_alch, item_count, unique_items, fingerprint "
                "FROM bank_snapshots WHERE profile_id = ? ORDER BY id DESC LIMIT 1",
                (profile_id,),
            ).fetchone()
        return dict(row) if row else None

    def get_bank_snapshots(self, profile_id: int, limit: int = 400) -> list[dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute(
                "SELECT id, captured_at, total_value, total_alch, item_count, unique_items, fingerprint "
                "FROM (SELECT id, captured_at, total_value, total_alch, item_count, unique_items, fingerprint "
                "FROM bank_snapshots WHERE profile_id = ? ORDER BY id DESC LIMIT ?) ORDER BY id ASC",
                (profile_id, limit),
            ).fetchall()
        return [dict(row) for row in rows]

    def get_xp_snapshots(self, profile_id: int) -> list[dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute(
                "SELECT id, recorded_at, total_xp, total_level, skills_json, source FROM xp_snapshots "
                "WHERE profile_id = ? ORDER BY recorded_at ASC, id ASC",
                (profile_id,),
            ).fetchall()
        result = []
        for row in rows:
            item = dict(row)
            item["skills"] = _json_loads(item.pop("skills_json"), {})
            result.append(item)
        return result

    # ----------------------------------------------------------- tracker writes
    def _write_tracker_rows(
        self,
        conn: sqlite3.Connection,
        *,
        profile_id: int,
        now: str,
        loot_events: Sequence[Mapping[str, Any]],
        loot_history: Sequence[Mapping[str, Any]],
        bank_snapshot: Mapping[str, Any] | None,
        xp_snapshot: Mapping[str, Any] | None,
    ) -> None:
        for event in loot_events:
            conn.execute(
                "INSERT OR IGNORE INTO loot_events(profile_id, event_id, source, source_key, source_type, "
                "combat_level, amount, items_json, created_at, received_at) VALUES (?,?,?,?,?,?,?,?,?,?)",
                (
                    profile_id,
                    event.get("event_id"),
                    event["source"],
                    event["source_key"],
                    event.get("source_type", "NPC"),
                    int(event.get("combat_level", 0)),
                    int(event.get("amount", 1)),
                    json.dumps(event.get("items", []), separators=(",", ":")),
                    event.get("created_at", now),
                    now,
                ),
            )
        for hist in loot_history:
            conn.execute(
                "INSERT INTO loot_history(profile_id, source_key, source, source_type, kills, items_json, "
                "first_at, last_at, baseline_live_kills, baseline_live_items_json, imported_at) "
                "VALUES (?,?,?,?,?,?,?,?,?,?,?) "
                "ON CONFLICT(profile_id, source_key) DO UPDATE SET source = excluded.source, "
                "source_type = excluded.source_type, kills = excluded.kills, items_json = excluded.items_json, "
                "first_at = excluded.first_at, last_at = excluded.last_at, "
                "baseline_live_kills = excluded.baseline_live_kills, "
                "baseline_live_items_json = excluded.baseline_live_items_json, imported_at = excluded.imported_at",
                (
                    profile_id,
                    hist["source_key"],
                    hist["source"],
                    hist.get("source_type", "NPC"),
                    int(hist.get("kills", 0)),
                    json.dumps(hist.get("items", []), separators=(",", ":")),
                    hist.get("first_at"),
                    hist.get("last_at"),
                    int(hist.get("baseline_live_kills", 0)),
                    json.dumps(hist.get("baseline_live_items", {}), separators=(",", ":")),
                    hist.get("imported_at", now),
                ),
            )
        if xp_snapshot is not None:
            conn.execute(
                "INSERT OR IGNORE INTO xp_snapshots(profile_id, recorded_at, total_xp, total_level, skills_json, source) "
                "VALUES (?,?,?,?,?,?)",
                (
                    profile_id,
                    xp_snapshot["recorded_at"],
                    int(xp_snapshot["total_xp"]),
                    int(xp_snapshot["total_level"]),
                    json.dumps(xp_snapshot.get("skills", {}), separators=(",", ":")),
                    xp_snapshot.get("source", "plugin"),
                ),
            )
        if bank_snapshot is not None:
            latest = conn.execute(
                "SELECT fingerprint FROM bank_snapshots WHERE profile_id = ? ORDER BY id DESC LIMIT 1",
                (profile_id,),
            ).fetchone()
            if latest is None or latest["fingerprint"] != bank_snapshot["fingerprint"]:
                self._insert_bank_snapshot(conn, profile_id, bank_snapshot)

    @staticmethod
    def _insert_bank_snapshot(conn: sqlite3.Connection, profile_id: int, snapshot: Mapping[str, Any]) -> None:
        conn.execute("DELETE FROM bank_items WHERE profile_id = ?", (profile_id,))
        for item in snapshot.get("items", []):
            conn.execute(
                "INSERT INTO bank_items(profile_id, item_id, quantity, name, unit_value, alch_value, updated_at) "
                "VALUES (?,?,?,?,?,?,?)",
                (
                    profile_id,
                    int(item["item_id"]),
                    int(item["quantity"]),
                    item.get("name"),
                    int(item.get("unit_value", 0)),
                    int(item.get("alch_value", 0)),
                    snapshot.get("captured_at"),
                ),
            )
        conn.execute(
            "INSERT INTO bank_snapshots(profile_id, captured_at, total_value, total_alch, item_count, unique_items, fingerprint) "
            "VALUES (?,?,?,?,?,?,?)",
            (
                profile_id,
                snapshot["captured_at"],
                int(snapshot.get("total_value", 0)),
                int(snapshot.get("total_alch", 0)),
                int(snapshot.get("item_count", 0)),
                int(snapshot.get("unique_items", 0)),
                snapshot["fingerprint"],
            ),
        )

    def seed_tracker_data(
        self,
        profile_id: int,
        *,
        loot_events: Sequence[Mapping[str, Any]] = (),
        loot_history: Sequence[Mapping[str, Any]] = (),
        bank_history: Sequence[Mapping[str, Any]] = (),
        xp_snapshots: Sequence[Mapping[str, Any]] = (),
        now: str,
    ) -> None:
        """Import pre-built tracker data for a freshly seeded profile."""
        with self._transaction() as conn:
            self._write_tracker_rows(
                conn,
                profile_id=profile_id,
                now=now,
                loot_events=loot_events,
                loot_history=loot_history,
                bank_snapshot=None,
                xp_snapshot=None,
            )
            if bank_history:
                conn.execute("DELETE FROM bank_items WHERE profile_id = ?", (profile_id,))
                conn.execute("DELETE FROM bank_snapshots WHERE profile_id = ?", (profile_id,))
                for snapshot in bank_history:
                    self._insert_bank_snapshot(conn, profile_id, snapshot)
            for snapshot in xp_snapshots:
                conn.execute(
                    "INSERT OR IGNORE INTO xp_snapshots(profile_id, recorded_at, total_xp, total_level, skills_json, source) "
                    "VALUES (?,?,?,?,?,?)",
                    (
                        profile_id,
                        snapshot["recorded_at"],
                        int(snapshot["total_xp"]),
                        int(snapshot["total_level"]),
                        json.dumps(snapshot.get("skills", {}), separators=(",", ":")),
                        snapshot.get("source", "seed"),
                    ),
                )

    def update_sync_log_result(self, sync_id: str, result_json: str) -> None:
        with self._transaction() as conn:
            conn.execute(
                "UPDATE sync_log SET result_json = ? WHERE sync_id = ?", (result_json, sync_id)
            )


def _json_loads(text: str | None, fallback: Any) -> Any:
    if not text:
        return fallback
    try:
        return json.loads(text)
    except ValueError:
        return fallback
