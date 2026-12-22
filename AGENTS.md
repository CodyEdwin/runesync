# AGENTS.md

Guidance for AI coding agents working in this repository.

## What this project is

**RuneProgress** is a local-first Old School RuneScape progress tracker inspired by
[RuneProfile](https://runeprofile.com/Bakerisbeter):

- `server/` — Python 3.11+ standard-library HTTP server + SQLite. **No pip dependencies.**
- `web/` — dependency-free ES-module SPA styled like an in-game OSRS interface. **No build step.**
- `plugin/` — Java 11 RuneLite plugin that syncs profile, gear, bank and loot to the local server.
- `tests/` — Python (`unittest`), JavaScript (`node:test`), Java logic/harness, Playwright E2E.
- `server/seed/` — Bakerisbeter (real snapshot), Demo (synthetic showcase + trackers), bundled
  OSRS Wiki price snapshot and Demo item icons.

Not affiliated with RuneProfile, RuneLite or Jagex Ltd. See `docs/ATTRIBUTION.md`.

## Running

```sh
./scripts/start.sh       # background, health-checked, logs in data/server.log
./scripts/status.sh
./scripts/logs.sh
./scripts/stop.sh
./run.sh                 # foreground
```

Runtime state lives in `data/` (SQLite DB, generated sync key, price/icon caches, pid/log files).
**Never commit anything under `data/` or `plugin/build/`.** The tested release snapshot of the
plugin jar is committed separately at `plugin/dist/runeprogress.jar` (+ `.sha256`); rebuild it with
`./plugin/build.sh` and copy `plugin/build/runeprogress.jar` there when cutting a release. Sync
Setup serves the build jar when present, otherwise the committed `plugin/dist` jar.

Useful env vars: `RUNEPROGRESS_HOST`, `RUNEPROGRESS_PORT`, `RUNEPROGRESS_DATA_DIR`,
`RUNEPROGRESS_SYNC_KEY`, `RUNEPROGRESS_PLUGIN_JAR`, `RUNEPROGRESS_PRICE_REFRESH=0` (fully offline
prices). See README for all options.

## Routes and features

- `/` home dashboard; `/<username>` profile board; `/<username>/loot` Loot Tracker;
  `/<username>/bank` Bank; `/<username>/xp?range=24h|7d|30d|all` XP Tracker.
- Profile query state: `tab=skills|quests|diaries|cas`, `page=<clog page>`, `ca-view`, `ca-tier`,
  `ca-monster`, `ca-type`, `ca-completed`. Loot: `source=<key>`. XP: `range`.
- `RuneProgressPlugin` collects skills, quests (script 4029), diaries (script 2200), CA varps,
  KCs/PBs (`killcount`/`personalbest` config groups), collection log (scripts 7797/2240/4100,
  notifications), equipment (`InventoryID.EQUIPMENT`), bank (`InventoryID.BANK`), every
  `LootReceived` event (durable queue), RuneLite Loot Tracker history (`loottracker` config keys
  `drops_*`), and XP snapshots via the server's `POST /api/sync`.

## Testing

```sh
./scripts/test.sh          # Java plugin tests/build -> Python tests -> JS unit tests
./scripts/test.sh e2e      # plus Playwright browser E2E (needs npm install + chromium)
sh plugin/test.sh          # build jar + Java logic tests only
python3 -m unittest discover -s tests/python -p 'test_*.py' -v
node --test tests/js/
node tests/e2e/run.mjs
```

- Node 20+ is required for JS/E2E tests (`NODE=/path/to/node ./scripts/test.sh` if not on PATH).
  Install JS dev deps once with `npm install` and `npx playwright install chromium`.
- E2E starts its own temp server with `RUNEPROGRESS_PRICE_REFRESH=0`, so it is deterministic and
  does not touch `data/`.
- `tests/python/test_plugin_contract.py` compiles the real plugin client classes and
  `tests/java/.../PluginSyncHarness.java` against the RuneLite jar and syncs them through live HTTP.

## Conventions

- **Backend**: Python 3.11+ style, type hints, dataclasses, small modules with explicit
  responsibilities. **All SQL lives in `server/db.py`.** Validation lives in
  `server/validation.py`. Tracker aggregation lives in `server/trackers.py`. When changing sync
  payload fields update both `server/validation.py` and the plugin collector.
- **Data integrity**: sync writes are atomic in one SQLite transaction (`Database.commit_sync`).
  `syncId` makes retries idempotent; loot events carry UUIDs (`event_id UNIQUE`); bank snapshots
  dedupe by fingerprint; imported Loot Tracker history stores live baselines so re-imports never
  double-count. Keep these properties when extending.
- **Frontend**: ES modules with explicit imports; no frameworks, no CDN/runtime third-party
  requests. Build DOM with `h()` / text nodes — never interpolate untrusted data into `innerHTML`.
  Reuse CSS variables and components in `web/css/`. Shared pure logic belongs in `web/js/xp.js` or
  `web/js/game.js` so Node tests can cover it.
- **Security**: server binds to `127.0.0.1` by default. `POST /api/sync` requires the generated
  sync key. `/api/setup` reveals the key only to loopback clients. Never log the key or sync
  payloads. Validate and bound all HTTP input; static files must stay inside `web/`.
- **Pricing/icons**: offline-first. The bundled snapshot in `server/seed/prices.json` must keep
  working without network. Unknown item icons are fetched only by the server and cached.
- **Data**: `web/data/game.json` and icon maps are generated from RuneProfile's open-source data.
  Regenerate with `npm run export:game-data -- --source /path/to/runeprofile`; do not hand-edit the
  generated file. Keep attribution current.

## Plugin / hot-load notes (RuneLite Mobile 1.13.9)

- **No `@Subscribe`** in plugin classes: hot-loaded subscriber methods fail with
  `LambdaConversionException`. Register consumers manually in `startUp()` via
  `eventBus.register(Class, consumer, 0)` and unregister in `shutDown()`.
- **No `net.runelite.api.gameval.*`** classes: the installed jar lacks them. Use the named numeric
  constants at the top of `RuneProgressPlugin.java` (scripts 4029, 2200, 4100, 7797, 2240, 3346,
  3347; search toggle `0x026d_004c`; varbits 11959, 12061, 1777, 16684, 13049; varcstr 387/388;
  bank widget group 12; quest scroll group 153; equipment container 94; bank container 95).
- Client API calls belong on the client thread (`ClientThread.invokeLater`, event handlers).
  Network/disk work belongs on the plugin's daemon scheduler. Never block the client thread.
- Every player-visible panel mutation must go through `runOnUi` / `SwingUtilities.invokeLater`.
- Build with `./plugin/build.sh` (defaults to `../runelite-mobile/.../runelite.jar`; override
  `RL=`). Plugin jar is compiled with `--release 11`.
- Loot events must be saved to `~/.runelite/runeprogress-state.json` (via `PendingStore`) and
  removed only after the server acknowledges a sync. Never clear the queue on failure.
- Do not add a dependency on third-party libraries beyond what RuneLite's client jar exposes
  (Gson, Guava, SLF4J are available).
- Account safety: never auto-login, read browser tokens or perform account actions.

## Docs to keep current

`README.md` (user guide), `docs/ARCHITECTURE.md` (design, API, payload), `docs/PLUGIN.md` and
`plugin/README.md`, `CHANGELOG.md`, `docs/ATTRIBUTION.md`. Update `scripts/test.sh` help text and
tests when adding endpoints or plugin behavior.
