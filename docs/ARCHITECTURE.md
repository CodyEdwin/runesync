# Architecture

RuneProgress is split into three independent parts with one small contract between them:

```
RuneLite (plugin/) ──JSON POST /api/sync (X-API-Key)──▶ Python server (server/) ──SQLite──▶ data/runeprogress.db
                                                               │
                                                               └── static SPA + JSON API ──▶ Browser (web/)
```

- **Server**: Python 3.11+ standard library only. No pip packages at runtime.
- **Browser app**: static HTML/CSS/ES modules; no framework, no bundler, no runtime CDN requests.
- **Plugin**: Java 11 bytecode, compiled against a RuneLite client jar, hot-load safe.

## Server modules

| Module | Responsibility |
| --- | --- |
| `server/app.py` | Wires settings, game data, DB, config store, price service, icon store, tracker service, profile service, static site and API. Seeds profiles on first start. |
| `server/config.py` | Settings from environment/CLI and `ConfigStore` (creates `data/config.json` atomically with `0600`; generates 256-bit sync key once). |
| `server/xp.py` | OSRS XP table, real/virtual levels, XP to next level, combat level formula. |
| `server/game_data.py` | Loads `web/data/game.json`; indexes quests, diaries, CA tasks/tiers/varps, collection-log tabs/pages/items; CA varp decoding, eligibility (GIM exemptions), tier counts/points/thresholds; builds plugin manifest. |
| `server/validation.py` | Strict, bounded validation of every sync field and tracker collection. Unknown game IDs are ignored gracefully with warnings; type confusion, out-of-range values and oversized lists are rejected with `400 validation_error`. |
| `server/progress.py` | Pure diff from old snapshot → new snapshot into activity events. |
| `server/trackers.py` | Tracker-specific logic: loot aggregation/reconciliation, bank valuation + fingerprints, XP range/gains/timeline, equipment slots, tracker summary stats. |
| `server/prices.py` | Offline-first GE prices: bundled `server/seed/prices.json`, runtime cache `data/prices.json`, refresh from `prices.runescape.wiki` at most every 15 minutes, graceful fallback. |
| `server/icons.py` | Item icon cache for items outside the collection-log atlas: seed icons → runtime cache → RuneProfile icon CDN. PNG-validated, size-limited, per-key single flight, returns `None` on failure. |
| `server/db.py` | Every SQL statement; schema creation and additive migrations; single connection guarded by an `RLock`; WAL mode; all multi-write operations in one transaction. |
| `server/service.py` | `ProfileService`: profile view models, hiscores, activities pagination, sync orchestration, seeding, search. |
| `server/seed.py` + `server/seed/` | Seed loader. `bakerisbeter.json` = real RuneProfile API snapshot; `demo.json` + `demo_trackers.json` = synthetic showcase; `prices.json` = bundled price snapshot; `icons/` = icons for Demo/reference items. |
| `server/api.py` | Transport-independent JSON API: routes, auth, status codes, headers. |
| `server/http.py` | `ThreadingHTTPServer` adapter, body size limit, SPA fallback, safe error handling, logging. |
| `server/static.py` | Safe file resolution under `web/` and cache/security headers including CSP. |

## Database schema (SQLite)

| Table | Rows / purpose |
| --- | --- |
| `profiles` | One row per OSRS profile keyed by `username_key` (casefolded). Stores account type, clan, isolated JSON maps for skills, quests, diaries, CA varps, kill counts, personal bests and equipment, plus source/timestamps. |
| `profile_items` | Collection log items acquired: `(profile_id, item_id) → quantity, first_obtained_at, updated_at`. Merged upward (`MAX`) on syncs. |
| `activities` | Activity feed events: `type`, `data_json`, `created_at`. Paginated newest-first with id cursor. |
| `sync_log` | One row per plugin sync: source, client version, sync id (unique → idempotent retries), counts, duration, status, cached result JSON. |
| `loot_history` | Aggregate totals imported from RuneLite's Loot Tracker config per source (kills, item totals, first/last), with baseline live totals captured at import time. |
| `loot_events` | Individual live loot drops (`event_id UNIQUE`, source, type, combat level, amount, items JSON, timestamps). |
| `bank_items` | Current bank snapshot: `(profile_id, item_id) → quantity, name, unit_value, alch_value, updated_at`. |
| `bank_snapshots` | Bank value history points (captured_at, total value/alch, item counts, fingerprint). Identical fingerprints are not re-recorded. |
| `xp_snapshots` | XP snapshot per sync when total XP changed (or an hour passed): per-skill XP map, total XP/level, source. |

## Sync pipeline

1. Plugin `POST /api/sync` with `Content-Type: application/json`, `X-API-Key`, and a payload (below).
2. HTTP layer enforces ≤ 2 MiB, then `validate_sync_payload` normalizes everything into a `SyncPayload`.
3. Under a service-level sync lock:
   - If `syncId` already exists in `sync_log` with a cached result, return it with `duplicate: true` (no writes).
   - Load old profile + items. `TrackerService.prepare_for_sync`:
     - Filters live loot events against existing `event_id`s (idempotent retries).
     - Builds imported history rows, recording the live totals accumulated so far as baselines.
     - Captures a bank snapshot only if its fingerprint differs from the latest snapshot.
     - Adds an XP snapshot if the profile is new, total XP changed, or ≥ 1 hour passed.
     - Serializes equipment only when the payload included the `equipment` field.
   - `derive_activities` computes feed events (no events for a brand-new profile — that sync is the baseline).
   - Valuable drops are derived server-side from **newly accepted** live loot events using the current price service; retries never duplicate them.
   - One SQLite transaction writes the profile row, item merges, activities, new loot/history/bank/XP rows, and the sync log.
4. Response includes summary counts, new activities, tracker counters and warnings. The plugin acknowledges the exact loot events it sent and keeps any newer ones queued.

### Activity rules

- **Level up**: milestones `10, 20, …, 90, 95, 99`; only the highest milestone crossed in one sync per skill.
- **XP milestone**: every 5M XP from 15M; only the highest crossed.
- **Quest completed**: state becomes finished; ID 9643 (auto-completed tutorial quest) ignored.
- **Achievement diary tier**: completed count reaches the tier task count.
- **Combat achievements**: decode 21 varps as 32-bit bitmasks → completed task indices. If 1–20 new tasks in a sync, emit task events; if more, suppress individual tasks (likely catch-up). Emit `tier_reached` when cumulative points cross a tier threshold (thresholds are cumulative *all-task* points: 41 / 169 / 436 / 1100 / 1965 / 2697).
- **New collection item**: newly obtained items; suppressed when existing items < 10 and > 10 arrive in one sync (initial bulk import).
- **Maxed**: any new level-99 skill when total level reaches `24 × 99`.
- **Valuable drop**: any accepted live loot item whose GE unit value is ≥ 1,000,000 gp (stack quantity recorded).
- Repeated identical snapshots create no activities.

### Loot reconciliation (why totals do not double-count)

RuneLite stores per-source aggregate history (`kills`, cumulative item quantities). Live drops are also recorded individually. When history is imported, RuneProgress stores `baseline_live_kills` and `baseline_live_items` = live totals already received for that source. Effective totals at read time are:

```
kills = history.kills + max(0, live.kills - baseline_live_kills)
qty(item) = history.qty(item) + max(0, live.qty(item) - baseline_qty(item))
```

When a newer history snapshot arrives (e.g. next session, after RuneLite flushed the previous session's drops into its config), the baseline resets to current live totals, so the history replaces the already-known live contributions. Individual live events remain listed for the drop timeline.

## Sync payload (plugin → server)

```jsonc
{
  "username": "Bakerisbeter",
  "accountType": 0,              // IRONMAN varbit; hardcoreMain + 0 becomes accountType 7 server-side
  "hardcoreMain": 0,
  "gimGroupSize": null,
  "clan": { "name": "...", "rank": 0, "icon": -1, "title": "..." },
  "skills": { "Attack": 9103031, "Hitpoints": 8551312, "...": 0 },        // all 24 skills
  "quests": { "0": 2, "4": 1 },                                          // state 0/1/2
  "achievementDiaryTiers": [{ "areaId": 0, "tierIndex": 0, "completedCount": 5 }],
  "combatAchievementVarps": { "3116": 0, "3117": 3 },                    // signed ints accepted; masked to uint32
  "killCounts": { "zulrah": 509 }, "personalBests": { "zulrah": 58.4 },
  "items": { "4151": 1 },                                                // collection log delta/observations
  "equipment": [{ "slot": "head", "itemId": 26382, "name": "Torva full helm" }],
  "bank": { "items": [{ "id": 995, "quantity": 2500000 }], "capturedAt": "..." },
  "lootEvents": [{ "eventId": "uuid", "source": "Zulrah", "sourceType": "NPC", "combatLevel": 725,
                   "amount": 1, "createdAt": "...", "items": [{ "id": 12932, "quantity": 1, "unitValue": 2200000 }] }],
  "lootHistory": [{ "source": "Zulrah", "sourceType": "NPC", "kills": 412,
                    "firstAt": "...", "lastAt": "...", "items": [{ "id": 12932, "quantity": 2 }] }],
  "valuableDrops": [{ "itemId": 4151, "value": 2500000, "quantity": 1 }], // optional legacy path; plugin derives server-side
  "eventSource": "login|loot-received|bank-change|equipment-change|manual|auto-sync|...",
  "clientVersion": "1.0.0",
  "syncId": "uuid"
}
```

- Omitted `equipment` preserves stored equipment; `equipment: []` clears it.
- Omitted/empty `bank` preserves the stored bank.
- `items` is merged (never replaces); empty map is fine when the log wasn't opened.
- `lootHistory` replaces imported totals for each included source and resets its baseline.
- Limits: body 2 MiB; ≤ 200 loot events (≤ 80 items each, ≤ 2000 total); ≤ 500 history entries; ≤ 1500 bank items; ≤ 100 valuable drops; ≤ 50 top-level fields.

## HTTP API

All JSON endpoints send `Cache-Control: no-store` and `X-Content-Type-Options: nosniff`.

| Method & path | Auth | Notes |
| --- | --- | --- |
| `GET /api/health` | – | status, version, profile count, DB check |
| `GET /api/profiles?q=` | – | summaries sorted by total level |
| `GET /api/search?q=&limit=` | – | profile search (1–25) |
| `GET /api/profiles/<u>` | – | full profile payload (skills enriched with level/virtual/XP-to-next, all quests, 48 diary tiers, CA progress, items, equipment, recent items/activities, summaries) |
| `GET /api/profiles/<u>/activities?limit=&cursor=&types=` | – | cursor pagination, type filter (comma-separated) |
| `GET /api/profiles/<u>/hiscores` | – | local ranks for overall + 24 skills + combat |
| `GET /api/profiles/<u>/loot?source=&events=` | – | overview (totals, sources, recent live drops, selected source detail) |
| `GET /api/profiles/<u>/bank` | – | current bank re-valued at current prices, top holdings, value history |
| `GET /api/profiles/<u>/xp?range=24h\|7d\|30d\|all` | – | gains, per-skill breakdown, downsampled timeline (≤ 61 points) |
| `GET /api/manifest` | – | plugin manifest: quest IDs, CA varps, diary task counts, unique item-name lookup, threshold |
| `GET /api/setup` | loopback only for key | endpoint, sync key (loopback only), plugin info/hash, recent syncs |
| `GET /api/plugin/runeprogress.jar` / `.sha256` | – | plugin download; 404 if not built |
| `GET /api/items/icon/<id>.png` | – | cached/local icon proxy; 404 when unavailable |
| `GET /api/prices` | – | price cache status |
| `POST /api/prices/refresh` | – | synchronous forced refresh from OSRS Wiki; returns `{refreshed, prices}` |
| `POST /api/sync` | `X-API-Key` (or Bearer) | plugin sync; requires `application/json`; 401/400/413/415 errors |

Error shape: `{"error": "message", "code": "code", "field": "optional.field"}`.

### Static routes

`/`, `/<username>`, `/<username>/loot`, `/<username>/bank`, `/<username>/xp` all serve `web/index.html`; the client router reads `location.pathname`/query. `/assets/*`, `/css/*`, `/js/*`, `/data/*` are served directly from `web/` with path-traversal protection.

## Frontend

- `web/js/app.js` boots data (`/data/game.json`, icon maps, atlas), builds the persistent rail, installs link interception, and routes with `history.pushState` + `popstate`.
- Views: `views/home.js`, `views/profile.js`, `views/trackers.js`, `views/error.js`.
- Components: `character-card.js` (portrait/gear paper-doll), `skills.js`, `quests.js`, `diaries.js`, `combat-achievements.js`, `ca-panel.js`, `collection-log.js`, `recent.js`, `tracker-nav.js`, `shell.js` (rail + search/hiscores/activities/setup drawers + about), `chart.js` (SVG line/area chart).
- Pure logic shared with Node tests: `xp.js` (levels/combat/formatting) and `game.js` (CA decoding/progress, clog indexing/counters, activity descriptions, rank/icons).
- `item-icon.js` renders collection-log items from the bundled 36×32 sprite atlas and everything else through `/api/items/icon/<id>.png` with a neutral fallback.
- Tooltips, drawers, modals and toasts are custom, keyboard accessible (focus/Escape/arrow keys on tabs) and respect `prefers-reduced-motion`.
- Profile tab/page/CA filter state is reflected in query parameters (`tab`, `page`, `ca-view`, `ca-tier`, `ca-monster`, `ca-type`, `ca-completed`), while Loot uses `source` and XP uses `range`.

## Security model

- Single-user, local-first: one shared sync key protects all write access (`POST /api/sync`); read APIs and static files are unauthenticated.
- Binding to loopback is the default. On a loopback bind, the HTTP layer rejects any request whose `Host` header hostname is not `localhost`, `::1`, `127.0.0.0/8` or the configured bind host with `403 host_not_allowed` (and `/api/setup` independently ignores foreign Host headers), which blocks DNS-rebinding pages that resolve their own domain to `127.0.0.1`. On `0.0.0.0`, `/api/setup` reveals the key only if the peer address is loopback; real LAN clients receive `apiKey: null` and a 4-char hint. They can still view the site; writes still require the key.
- No CORS headers; browsers on other origins cannot read API responses. CSP blocks inline/remote scripts.
- The plugin stores the key in RuneLite config as a secret item and sends it only in the `X-API-Key` header to the configured endpoint; logs never include it or payloads.
- HTML is built with DOM text nodes (no interpolation of untrusted data into `innerHTML`).

## Testing architecture

- `tests/python/` (unittest): `test_xp`, `test_game_data`, `test_validation`, `test_progress`, `test_trackers`, `test_prices`, `test_api`, `test_scripts`, `test_plugin_contract`, `test_plugin_static`.
- `tests/js/` (`node:test`): pure XP/format helpers, CA decoding/eligibility, collection-log indexing/counters, activity descriptors.
- `tests/java/...`: `PluginLogicTest` (pure plugin helpers), `PluginSyncHarness` (uses the real plugin `SyncClient`/`PendingStore`/`LootHistoryImporter` to sync to a temp server during the Python contract test).
- `tests/e2e/run.mjs`: starts an isolated temp server (`RUNEPROGRESS_PRICE_REFRESH=0`), drives Chromium through every page, drawer, tab, filter, empty state, sync-to-UI flow, mobile layout check and console-error check; saves screenshots.

## Known limits / deliberate choices

- **No 3D model renderer.** Worn equipment is shown as an interactive 12-slot paper-doll with gear value rather than RuneProfile's GLB mesh rendering.
- **Loot Tracker plugin required.** Live drops depend on RuneLite's built-in Loot Tracker emitting `LootReceived`; if it is disabled, existing history import still works but new live drops are not seen.
- **Collection log auto-read is best-effort across game updates.** Numeric widget/script IDs are pinned in `RuneProgressPlugin.java`; if Jagex changes them, browsing pages manually or notifications still capture items. The gamevals in the code are documented with names for easy updating.
- **Imported loot history is aggregate only.** RuneLite's saved history doesn't contain individual event timestamps, so it contributes to totals/item breakdown while live events populate the drop timeline.
- **Prices:** GE "value" uses the high price when available, else low, else 0 (coins = 1 gp); untradeables with no GE price show "No GE value" but keep alch value. A refresh keeps the previous price/alch for items with no current quote and rejects empty API payloads instead of wiping the cache. Values are refreshed automatically when online; use **Refresh prices** for an immediate update.
- **Bakerisbeter seed** is the real public snapshot; tracker pages stay empty until your own plugin syncs (by design — no fabricated data on the real profile).
