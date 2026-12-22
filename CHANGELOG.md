# Changelog

All notable changes to RuneSync (formerly RuneProgress) are documented here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses [Semantic Versioning](https://semver.org/).

## [2.1.0] — 2026-12-22

### Added

- **Stop/Start server in the RuneSync sidebar panel**: stopping shuts down the embedded Quarkus server and releases its port/memory immediately while RuneLite keeps running; the choice persists across RuneLite restarts via `~/.runelite/runesync/server-stopped` until you press **Start server**. While stopped, open/sync buttons are disabled and captured loot stays queued; auto-sync is skipped. Starting reloads `runesync-app.jar` in a fresh classloader and reopens the same H2 database (verified by a new stop → port release → restart contract test).
- **Flicker and layout fixes for RuneLite Mobile**: removed direct `paintImmediately` painting of the sidebar/window (it painted outside Swing's double buffer and the screen lock, so the Android blitter could copy half-drawn panels), stopped the 4 Hz blanket sidebar repaint and drag-event full-sidebar repaints by default, and synchronized the GPU canvas read-back draw with `CTCScreen.SCREEN_LOCK`.
- **Fixed RuneLite panel height leak**: the RuneSync sidebar panel now uses RuneLite's standard scrollable `PluginPanel` wrapper instead of a fixed 600 px panel height, so it can no longer inflate the sidebar/game panel by 15 px (game canvas back to 1200×600 instead of 1200×615 on a 1278×600 virtual screen).
- **Pages snapshot** (`scripts/build_pages.mjs`, `scripts/test_pages.mjs`) now bakes only the real Bakerisbeter profile into a static read-only snapshot; wording no longer calls it a demo.

### Removed

- **Synthetic Demo profile**: no longer seeded, bundled, shown on the home dashboard, or referenced by frontend/tests/docs. Existing databases have the legacy seeded `Demo` row (and all its tracker rows) deleted on startup; a real player who synced a character named Demo is left untouched. `seed/` now contains only `bakerisbeter.json`, `prices.json` and `icons/`; the old showcase data lives on only as test-only fixtures under `tests/fixtures/` used by JS/E2E tests.

### Changed

- Version 2.1.0 (plugin jar, embedded server, website endpoints/E2E fixture sync).
- RuneLite Mobile launcher build 0.6.12 (versionCode 30000612) carrying the sidebar flicker fixes; see the runelite-mobile repo/APK.
- Logic tests 85 checks; contract tests 116 checks (including stop/start/port-release and no-Demo assertions); 11 JS tests; 26 E2E checks with the API-synced "Adventurer" test fixture.

## [2.0.0] — 2026-12-22

RuneSync is now a single self-contained RuneLite plugin: the tracker website, API and database run **inside RuneLite** on an embedded **Quarkus 3.40.2** server. No separate Python/Node server is needed.

### Added

- **Config binding fix (plugin instantiation)**: `RuneSyncPlugin` now provides its config proxy with `@Provides RuneSyncConfig provideConfig(ConfigManager)` like RuneLite's core plugins. RuneLite instantiates plugins inside a child Guice injector with the plugin instance as a module; without the `@Provides` method startup failed with "No implementation for RuneSyncConfig was bound", so the plugin was loaded but never listed.
- **Nested app jar for reliable sideloading**: the outer `runesync.jar` now contains only the RuneLite-facing plugin classes (~15 classes) plus a nested `runesync-app.jar` resource that `RuneSyncBridge` extracts to `~/.runelite/runesync/cache/` and boots in its own classloader. RuneLite's sideloaded loader loads every class in a jar and aborts on any failure, which a flat Quarkus uber-jar triggers (optional Netty/SmallRye classes, multi-release `META-INF/versions` entries), so the plugin never appeared in the plugin list. The contract test now uses RuneLite's real `PluginClassLoader` to scan and load every class in the jar and asserts `@PluginDescriptor(name = "RuneSync")` is discoverable (120 checks).
- **Embedded Quarkus application inside the plugin jar** (`plugin/src/main/java/.../runesync/server/`): Quarkus REST + Jackson API, static website serving from the jar with SPA fallback, CSP and security headers, Host-header guard against DNS rebinding, embedded **H2** database, offline-first price service, icon cache and seeding — all started/stopped by the plugin.
- **RuneSync sidebar panel**: website status and URL, seeded profile summary, **Open RuneSync website**, **Open Sync Setup** (`/#setup`) and **Open my profile**, account/status card, last-sync summary, **Sync now**, and tracker rows (pending drops, bank snapshot, worn equipment, loot history).
- **In-process sync bridge**: the plugin's collector calls the embedded server's validation + service pipeline directly (same code path as `POST /api/sync`), while the HTTP endpoint remains for external clients with the loopback-only sync key.
- **Plugin jar download from the running plugin**: `GET /api/plugin/runesync.jar` and `.sha256` serve the running jar.
- **Plugin-only Maven build** (`plugin/pom.xml`, rewritten `plugin/build.sh`) with Quarkus uber-jar packaging, Java 17 bytecode (Quarkus 3.40.2 is pinned because RuneLite Mobile ships a Java 17 runtime; Quarkus 4 requires Java 21), and automatic Maven download into `plugin/.maven` when `mvn` is missing.
- **Standalone preview helper** `scripts/run-standalone.sh` for working on the website without RuneLite.
- `plugin/dist/runesync.jar` (+ `.sha256`) committed as the tested release snapshot; seed data moved to `seed/` and bundled as plugin resources with `web/`.
- **Static GitHub Pages demo** (`scripts/build_pages.mjs`, `scripts/test_pages.mjs`): bakes the seeded Demo + Bakerisbeter profiles into static JSON, copies the site with a `/runesync/` base path and a fetch/history shim, and verifies it with Playwright under a Pages-like server.
- Java test suites: `RuneSyncLogicTest` (79 checks) and `RuneSyncContractTest` (118 checks: built jar loaded in a RuneLite-like classloader, embedded Quarkus boot, HTTP contract, auth/validation/oversize errors, two-stage sync, persistence across a fresh JVM process, and embedded shutdown without `System.exit`). Playwright E2E (26 checks) now runs against the website served by the built plugin jar.

### Changed

- Renamed the plugin, panel, config group and site branding from RuneProgress to **RuneSync** (plugin descriptor name `RuneSync`, config group `runesync`, site title `RuneSync`).
- RuneLite plugin settings simplified: **Website port** (default 8765), auto-sync and tracker toggles. Endpoint URL and sync key are no longer needed in plugin config for normal use.
- Plugin data lives in `~/.runelite/runesync/` (`db/runesync.mv.db`, `config.json` with mode `0600`, `prices.json`, `item-icons/`); pending loot queue is `~/.runelite/runesync-state.json`.
- Removed the standalone Python server (`server/*.py`, `run.py`, `run.sh`, `scripts/start.sh|stop.sh|status.sh|logs.sh`) and its Python test-suite; the HTTP contract is now covered by the Java contract test and E2E.
- Quarkus shutdown uses a custom exit handler so stopping the embedded server never terminates RuneLite's JVM.

### Fixed (carried from 1.0.x)

- Foreign `Host` headers are rejected and never reveal the sync key or get reflected into setup URLs.
- Price refreshes preserve prior prices for items without fresh quotes and reject empty payloads instead of wiping the cache.
- Auto-sync backs off to the configured interval when an attempt fails (e.g. offline server).
- `/#setup` deep link opens the Sync Setup drawer and consumes the fragment.

### Known limitations

- Equipment is shown as a paper-doll rather than RuneProfile's 3D GLB model.
- Live loot capture relies on RuneLite's built-in Loot Tracker being enabled.
- Imported RuneLite loot history is aggregate-only (no per-drop timestamps).
- Quarkus cannot be restarted in the same classloader; changing the website port takes effect after restarting RuneLite.
- Plugin jar is ~23 MB (Quarkus + H2 + website + seeds) and jar bytes vary slightly per build due to zip timestamps.

## [1.0.0] — 2026-12-22

First complete local release: standalone Python stdlib + SQLite server, RuneProgress ES-module website (profile board, Collection Log, Loot Tracker, Bank, XP Tracker, paper-doll gear, drawers), Java 11 RuneLite plugin (hot-load safe, manual EventBus registration, loot/bank/equipment/XP capture, durable loot queue, loot history import), real Bakerisbeter seed + synthetic Demo profile, offline OSRS Wiki price snapshot, item icon cache, docs, screenshots and automated tests (Python, JS, Java, Playwright E2E).
