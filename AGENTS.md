# AGENTS.md

Guidance for AI coding agents working in this repository.

## What this project is

**RuneProgress** is a local-first Old School RuneScape progress tracker:

- `server/` — Python 3.12+ standard-library HTTP server + SQLite storage. No pip dependencies.
- `web/` — dependency-free ES-module SPA styled like an in-game OSRS interface. No build step.
- `plugin/` — Java 11 RuneLite plugin that posts character snapshots to the local server.
- `tests/` — Python (`unittest`), JavaScript (`node:test`), Java, and browser (Playwright) tests.
- `web/data/game.json` + `web/assets/` — derived game data, fonts, textures and icon sprites.

The UI is modeled on [RuneProfile](https://runeprofile.com). This project is not affiliated
with RuneProfile, RuneLite or Jagex.

## Running

```sh
./run.sh                 # start in foreground on http://127.0.0.1:8765
./scripts/start.sh       # start in background
./scripts/status.sh
./scripts/stop.sh
```

Runtime state lives in `data/` (`runeprogress.db`, `config.json` holding the generated sync key).
Never commit anything under `data/`.

## Testing

```sh
./scripts/test.sh        # everything that does not need a browser
./scripts/test.sh e2e    # Playwright browser tests (needs npm install + browser install)
./plugin/build.sh        # build plugin/build/runeprogress.jar
```

Run checks from a clean environment; the production server must keep working with Python's
standard library only.

## Conventions

- **Backend**: Python 3.12+ style, type hints, dataclasses, small modules with explicit
  responsibilities. All SQL lives in `server/db.py`. All validation lives in
  `server/validation.py`. HTTP routing lives in `server/http.py`.
- **Frontend**: ES modules with explicit imports; no frameworks, no CDN calls at runtime.
  Keep DOM creation safe (no unescaped interpolation of player-controlled text). Use existing
  CSS variables and components in `web/css/`.
- **Plugin**: Java 11 source level, tabs, Allman braces. Build against the installed RuneLite jar
  (see `plugin/build.sh`). Because plugins are hot-loaded on RuneLite Mobile, register EventBus
  consumers manually with `eventBus.register(Class, consumer, 0)` in `startUp()` and unregister
  them in `shutDown()`; do not use `@Subscribe` in hot-loaded classes. Never call client APIs off
  the client thread and never block it on network or disk I/O.
- **Security**: the server binds to `127.0.0.1` by default. `POST /api/sync` and all write/admin
  endpoints require the generated sync key. Never log the key or include it in error messages.
  Validate and bound everything that comes from HTTP.
- **Data**: `web/data/game.json` and the icon maps are derived from RuneProfile's open-source
  game data. Regenerate with `scripts/import/export_game_data.mjs`; do not hand-edit the large
  generated file. Keep attribution in `docs/ATTRIBUTION.md`.

## Plugin hot-load notes (RuneLite Mobile 1.13.9)

- No `net.runelite.api.gameval.*` classes are present in the installed jar; use numeric
  constants with named fields and document where they come from.
- `@Inject` fields work. `@PluginDescriptor(enabledByDefault = true)` is recommended.
- Side panels follow the dark palette (`#1E1E1E`, `#2B2B2B`, accent `#FF981F`).
- The classpath used for compilation is
  `runelite-mobile/runelite/src/main/assets/components/runelite/runelite.jar`; override with `RL=`.
