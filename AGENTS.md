# AGENTS.md

Guidance for AI coding agents working in this repository.

## What this project is

**RuneSync** is a self-contained RuneLite plugin (formerly RuneProgress) that runs a local OSRS progress tracker **inside RuneLite**. Inspired by [RuneProfile](https://runeprofile.com/Bakerisbeter):

- `plugin/` — Maven + **Quarkus 3.40.2** project producing one Java 17 uber-jar (`plugin/build/runesync.jar`, ~23 MB):
  - `plugin/src/main/java/net/runelite/client/plugins/runesync/server/` — embedded Quarkus application: REST API, static website serving from the jar, Host guard, H2 database, prices, icons, sync service, seeding. **Use Quarkus/Jakarta APIs here** (not `javax.*`).
  - `plugin/src/plugin/java/net/runelite/client/plugins/runesync/` — RuneLite plugin classes (`RuneSyncPlugin`, `RuneSyncPanel`, `RuneSyncConfig`, `PendingStore`, `LootHistoryImporter`, `ManifestParser`, `SyncResponse`, `RuneSyncBridge`), compiled separately against the RuneLite jar only and packaged as the outer plugin jar together with a nested `runesync-app.jar`. **RuneLite APIs use `javax.inject` / RuneLite classes — keep them out of `src/main/java`. The outer jar must contain only classes that load under RuneLite's sideloaded PluginClassLoader scan (it loads every class and aborts on any failure), so never put Quarkus/dependency classes at the top level of the outer jar.**
  - `plugin/pom.xml`, `plugin/build.sh`, `plugin/dist/runesync.jar` (+ `.sha256`) = committed release snapshot.
- `web/` — dependency-free ES-module SPA, bundled into the plugin jar (`runesync/web/`). **No build step.**
- `seed/` — `bakerisbeter.json` (real public snapshot, the only seeded profile), `prices.json` (OSRS Wiki snapshot), `icons/`. Bundled into the jar as `runesync/seed/`. Synthetic test-only fixtures live in `tests/fixtures/` and are never bundled or seeded.
- `tests/` — Java (`tests/java`: logic + embedded contract), JavaScript (`tests/js`: `node:test`), Playwright E2E (`tests/e2e/run.mjs`).
- `scripts/` — `test.sh`, `run-standalone.sh`, data import/dev helpers.

Not affiliated with RuneProfile, RuneLite or Jagex Ltd. See `docs/ATTRIBUTION.md`.

## Running

In normal use **RuneLite runs the plugin** (install `plugin/dist/runesync.jar` or update via the RuneLite Mobile `custom-plugins` release). For website development without RuneLite:

```sh
./scripts/run-standalone.sh [port] [data-dir]   # runs plugin/build/runesync.jar standalone
```

Runtime state lives in `~/.runelite/runesync/` (`db/runesync.mv.db`, `config.json` 0600, `prices.json`, `item-icons/`); pending loot is `~/.runelite/runesync-state.json`. System properties for tests/preview: `runesync.port`, `quarkus.http.port`, `runesync.data.dir`, `runesync.price.refresh=0` (offline prices).

**Never commit runtime state**, `plugin/build/`, `plugin/target/`, `plugin/.maven/`, `tests/build/`, `node_modules/`. The committed release snapshot is `plugin/dist/runesync.jar` (+ `.sha256`); refresh it after `./plugin/build.sh` when cutting a release.

## Build

```sh
./plugin/build.sh                                  # JDK 17+, Maven 3.9+ (auto-downloaded), RuneLite jar
RL="$HOME/.runelite/runelite.jar" ./plugin/build.sh
```

- Quarkus is pinned to **3.40.2** because RuneLite Mobile's runtime is Java 17 (Quarkus 4 class files need Java 21).
- `build.sh` installs the RuneLite jar into `~/.m2` as `net.runelite:runelite:1.13.9` (provided scope), runs `mvn package`, compiles `src/plugin/java`, merges with `jar uf`.
- Do not add RuneLite classes to `plugin/src/main/java`: Quarkus ArC rejects `javax.inject.Inject` on scanned classes.

## Routes and features

- `/` home dashboard; `/<username>` profile board; `/<username>/loot` Loot Tracker; `/<username>/bank` Bank; `/<username>/xp?range=24h|7d|30d|all` XP Tracker.
- Profile query state: `tab=skills|quests|diaries|cas`, `page=<clog page>`, `ca-view`, `ca-tier`, `ca-monster`, `ca-type`, `ca-completed`. Loot: `source=<key>`. XP: `range`. `/#setup` opens the Sync Setup drawer.
- `RuneSyncPlugin` collects skills, quests (script 4029), diaries (2200), CA varps, KCs/PBs (`killcount`/`personalbest` config groups), collection log (7797/2240/4100, notifications), equipment (`InventoryID.EQUIPMENT`), bank (`InventoryID.BANK`), every `LootReceived` event (durable `PendingStore`), RuneLite Loot Tracker history (`loottracker` `drops_*`), and XP snapshots. It calls `RuneSyncServer.syncJson(payload)` in-process; `POST /api/sync` (key auth) shares the same validation/service pipeline.

## Testing

```sh
./scripts/test.sh          # plugin build -> Java logic (85 checks) -> embedded contract (116 checks) -> JS unit (11)
./scripts/test.sh e2e      # plus Playwright E2E (26 checks) against the built plugin jar's website
```

- `tests/java/.../RuneSyncLogicTest.java` — plugin helpers + server logic (XP, validation, progress, prices, pending queue, importer, manifest, panel rendering).
- `tests/java/.../RuneSyncContractTest.java` — loads the built jar with RuneLite's real sideloaded `PluginClassLoader`, scans/loads every class and asserts `@PluginDescriptor(name="RuneSync")` is discoverable, boots the embedded Quarkus server through `RuneSyncBridge`, checks seeds/static/CSP/setup/Host guard/sync/auth/errors/loot/bank/XP/equipment/pagination, verifies `stop()` does not exit the JVM, and restarts in a child JVM process to verify persistence (116 checks).
- `tests/js/` — shared frontend pure logic (`web/js/xp.js`, `game.js`).
- `tests/e2e/run.mjs` — spawns `java -Drunesync.port=… -Drunesync.data.dir=<tmp> -Drunesync.price.refresh=0 -jar plugin/build/runesync.jar` (the outer jar's `RuneSyncBridge` main) and drives Chromium; screenshots in `$E2E_ARTIFACTS` (default `<tmp>/runesync-e2e`).
- Node 20+ is only for JS/E2E (`npm install` once; Playwright Chromium installed).

## Conventions

- **Server (Quarkus)**: Jakarta APIs, Jackson `JsonNode`/maps, no ORM (plain JDBC via `Database` with synchronized single connection + explicit transactions). All SQL lives in `Database.java`. Validation in `Validation.java`. Tracker aggregation in `Trackers.java`. Activity diffing in `Progress.java`. When changing sync payload fields update `Validation.java`, `Payload.java`, `Trackers.java`, `Service.java` and the plugin collector together.
- **Data integrity**: `Service.sync` holds `syncLock`; `syncId` replays return the cached result (`duplicate: true`); loot events carry UUIDs (`event_id UNIQUE`); bank snapshots dedupe by fingerprint; imported Loot Tracker history stores live baselines so re-imports never double count; `Database.commitSync` is one transaction. Keep these properties.
- **Frontend**: ES modules with explicit imports; no frameworks, no CDN/runtime third-party requests. Build DOM with `h()` / text nodes — never interpolate untrusted data into `innerHTML`. Reuse CSS variables/components. Shared pure logic belongs in `web/js/xp.js` or `web/js/game.js` so Node tests cover it.
- **Security**: server binds `127.0.0.1` only; `POST /api/sync` requires the generated key (constant time); `/api/setup` reveals the key only to loopback clients with a loopback `Host` header; never log the key or payloads; bound and validate all input; static resources resolved only inside `runesync/web`.
- **Plugin jar layout**: `plugin/build/runesync.jar` = RuneLite plugin classes + nested `runesync-app.jar` resource (Quarkus uber-jar). `plugin/build.sh` builds both; the outer jar is what RuneLite loads (and what `plugin/dist/runesync.jar` snapshots).
- **Embedded Quarkus**: never call Quarkus's default exit handler (`System.exit`); `RuneSyncServer` passes a custom `BiConsumer` to `Quarkus.run`. Starting the server must never block the RuneLite startup/EDT thread. Use the thread context classloader = plugin classloader when starting Quarkus.
- **Plugin config binding**: `RuneSyncPlugin` must declare `@Provides RuneSyncConfig provideConfig(ConfigManager)` (RuneLite builds a child Guice injector with the plugin as a module; injected config interfaces need an explicit provider or plugin startup fails with "No implementation for RuneSyncConfig was bound").
- **Server control**: the sidebar panel can stop/start the embedded Quarkus server. Stopping sets the `server-stopped` marker in the data dir (remembered across restarts), stops auto-sync, and releases the port; starting removes the marker and calls `RuneSyncBridge.start` again, which reloads `runesync-app.jar` in a fresh `URLClassLoader` (Quarkus cannot restart in the same classloader). Never create a synthetic/default showcase profile; only Bakerisbeter is seeded and legacy seeded Demo rows are deleted on startup.
- **Plugin / hot-load constraints (RuneLite Mobile 1.13.9)**: no `@Subscribe` (manual `eventBus.register(Class, consumer, 0)` in `startUp()`, unregister in `shutDown()`); no `net.runelite.api.gameval.*`; client APIs only on the client thread; network/disk/bridge work on the plugin's daemon scheduler; all panel mutations via `SwingUtilities.invokeLater`; Java 17 bytecode; never auto-login or touch account credentials.
- **Pricing/icons**: offline-first — the bundled snapshot in `seed/prices.json` and icons in `seed/icons/` must keep working without network; unknown item icons are fetched only by the server and cached.
- **Data**: `web/data/game.json` and icon maps are generated from RuneProfile's open-source data. Regenerate with `npm run export:game-data -- --source /path/to/runeprofile`; do not hand-edit the generated file. `tests/fixtures/rich-*.json` are test-only fixtures; never bundle or seed them.

## Docs to keep current

`README.md` (user guide), `CHANGELOG.md`, `docs/ARCHITECTURE.md` (design, schema, API, payload), `docs/PLUGIN.md` and `plugin/README.md`, `docs/ATTRIBUTION.md`, `AGENTS.md`. Update `scripts/test.sh` and tests when adding endpoints or plugin behaviour.
