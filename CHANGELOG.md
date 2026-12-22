# Changelog

All notable changes to RuneProgress are documented here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses [Semantic Versioning](https://semver.org/).

## [1.0.0] — 2026-12-22

First complete local release.

### Added

- **Local server** (`server/`, Python stdlib + SQLite): JSON API, authenticated sync endpoint, strict payload validation, activity diff engine, seeded profiles, price service and item icon cache.
- **RuneProfile-style profile page**: skills, quests (with status filters), achievement diaries (tier breakdown modal), combat achievements (tier grid + task/boss panel with filters and points bar), collection log browser across Bosses/Raids/Clues/Minigames/Other with page search, latest collections and latest activities, keyboard-accessible tabs and tooltips.
- **Worn equipment paper-doll**: 12-slot gear view with item icons, tooltips, GE gear value and portrait/gear toggle on the character card.
- **Loot Tracker** (`/<name>/loot`): every drop grouped by monster/event; totals (value, kills, average, sources, live drops, unique items); searchable/filterable/sortable source list; per-source item breakdown and recent drop timeline; empty states; RuneLite history reconciliation so re-imports never double-count.
- **Bank** (`/<name>/bank`): captured contents with live GE valuation, high-alch value, unique/quantity stats, search/sort/show-more grid, per-item tooltips, top holdings, bank value history chart and manual price refresh.
- **XP Tracker** (`/<name>/xp`): snapshot history, 24h/7d/30d/all-time ranges, gains stats, total XP chart and per-skill table; graceful no-history state.
- **Home dashboard**: hero with live profile preview, local aggregate stats, interactive profile search, profile cards and quick links.
- **Right-hand rail drawers**: profile search, local hiscores with official hiscores link, paginated/filterable activity feed, Sync Setup (endpoint, key reveal/copy, plugin download + SHA-256, checklist, recent sync log).
- **RuneLite plugin** (`plugin/`): Java 11 standalone hot-loadable jar; manual EventBus registration; skills, quests, diaries, combat achievement varps, boss KCs/PBs, collection log auto-read + notifications, worn equipment, bank snapshots, every `LootReceived` drop with durable UUID queue, RuneLite Loot Tracker history import, XP snapshots, rapid/periodic/manual sync, sidebar panel.
- **Offline-first pricing**: bundled OSRS Wiki price snapshot (~6,494 items with names/alch values), background refresh every 15 minutes, cache in `data/prices.json`, `RUNEPROGRESS_PRICE_REFRESH=0` offline switch.
- **Seeds**: real Bakerisbeter snapshot from runeprofile.com (2026-12-21) and a separate synthetic Demo profile with rich loot, bank, equipment and XP showcase data.
- **Ops tooling**: `run.py`, `run.sh`, `scripts/start.sh|stop.sh|status.sh|logs.sh|test.sh`, health-checked background start, pid file, log file, `0600` config.
- **Docs**: README, architecture/API reference, plugin guide, attribution, screenshots.
- **Tests**: 72 Python tests, 11 JS `node:test` unit tests, 65-check Java logic test, cross-language Java-client → live-server contract test, 26-check Playwright E2E suite with desktop/mobile screenshots.
- **Prebuilt plugin jar**: tested Java 11 `runeprogress.jar` committed at `plugin/dist/runeprogress.jar` (+ SHA-256), served automatically by Sync Setup on a fresh clone, attached to the GitHub `v1.0.0` release and published to the RuneLite Mobile `custom-plugins` release for in-game updates.

### Security

- Sync key generated on first start, constant-time compared; never revealed to non-loopback clients; stored with owner-only permissions.
- Loopback-bound servers reject non-loopback `Host` headers (`403 host_not_allowed`) to block DNS-rebinding reads of `/api/setup` and other APIs; the setup endpoint never reflects a foreign Host into URLs.
- Price refreshes preserve prior prices for items missing from `/latest` and reject empty payloads rather than wiping the offline cache.
- 2 MiB body limit, media-type check, field-level validation, safe static file resolution, CSP and security headers, no CORS.

### Known limitations

- Equipment is shown as a paper-doll rather than RuneProfile's 3D GLB model.
- Live loot capture relies on RuneLite's built-in Loot Tracker being enabled.
- Imported RuneLite loot history is aggregate-only (no per-drop timestamps).
