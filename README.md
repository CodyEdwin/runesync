# RuneProgress

A **local-first Old School RuneScape progress tracker** with a RuneLite plugin that keeps everything in sync — skills, quests, achievement diaries, combat achievements, collection log, **every loot drop**, **your bank and its value**, **worn equipment**, and **XP gains over time**.

It looks and feels like an in-game OSRS interface: a two-column stone board with skills, quests, diaries, combat achievements and a collection log browser; plus dedicated Loot Tracker, Bank and XP Tracker pages.

Source, releases and the prebuilt plugin jar live on GitHub: **[CodyEdwin/runeprogress](https://github.com/CodyEdwin/runeprogress)**.

> **About the reference profile:** the site you were thinking of is **[runeprofile.com/Bakerisbeter](https://runeprofile.com/Bakerisbeter)** — `runeprogress.com` does not resolve. This project is an independent local tracker inspired by that profile. It is not affiliated with RuneProfile, RuneLite or Jagex Ltd.

![RuneProgress home dashboard](docs/screenshots/01-home-desktop.png)

## What it tracks

| Area | What you get |
| --- | --- |
| **Profile board** | RuneProfile-style skills, quests, achievement diaries and combat achievements tabs, collection log browser across Bosses / Raids / Clues / Minigames / Other, latest collections and latest activities |
| **Worn equipment** | Paper-doll gear view on the character card with all 12 equipment slots, item tooltips, GE gear value and a portrait/gear toggle |
| **Loot Tracker** `/Demo/loot` | Every `LootReceived` drop from RuneLite, grouped by monster/boss/event with total value, kills, average per kill, item breakdown, share bars and individual drop history. Existing RuneLite Loot Tracker history is imported on first sync. |
| **Bank** `/Demo/bank` | Full bank contents captured when you open/change your bank, total GE value, high-alch value, search/sort, top holdings and bank value history |
| **XP Tracker** `/Demo/xp` | Sync-based XP snapshots, gains for 24h / 7d / 30d / all time, XP per day, levels gained, top skill and total XP chart |
| **Activity feed** | Level-up milestones, XP milestones, quest completions, diary tiers, combat achievement tiers/tasks, new collection items, valuable drops (derived from live loot events) and maxed |
| **Hiscores** | Local rankings across profiles plus a link to the official OSRS hiscores |

### Screenshots

| Bakerisbeter (real imported profile) | Demo (showcase profile) |
| --- | --- |
| ![Bakerisbeter profile](docs/screenshots/02-baker-profile.png) | ![Demo profile with gear view](docs/screenshots/08-demo-profile.png) |

| Loot Tracker | Bank |
| --- | --- |
| ![Loot Tracker](docs/screenshots/10-demo-loot.png) | ![Bank](docs/screenshots/13-demo-bank.png) |

| XP Tracker | Activities drawer |
| --- | --- |
| ![XP Tracker](docs/screenshots/14-demo-xp.png) | ![Activities drawer](docs/screenshots/09-drawer-activities.png) |

| Sync Setup drawer (endpoint, key, plugin download) | Mobile layout (worn gear paper-doll) |
| --- | --- |
| ![Sync Setup drawer](docs/screenshots/07-drawer-setup.png) | ![RuneProgress on a phone](docs/screenshots/mobile-demo-profile.png) |

All screenshots are captured by the Playwright E2E suite (`tests/e2e/run.mjs`) from the running app.

## Quick start

Requirements: **Python 3.11+** (tested on 3.14). No pip packages, no Node, no internet connection required to run the site.

```sh
./scripts/start.sh          # start in the background, wait until healthy
./scripts/status.sh         # show process + health
# open http://127.0.0.1:8765/Bakerisbeter
./scripts/stop.sh
```

- `./run.sh` runs the server in the foreground instead.
- On first start the database is created in `data/runeprogress.db`, a sync key is generated in `data/config.json` (mode `0600`), and two profiles are seeded:
  - **Bakerisbeter** — the real public RuneProfile snapshot captured on 2026-12-21 (24 skills, total level 1791, combat 115, 94/211 quests, 182 quest points, 31 diary entries, 8 combat achievement tasks = 11 points). No bank, loot or gear data is invented for this profile; those fill in when your plugin syncs.
  - **Demo** — a separate showcase profile with synthetic loot history/events, a 105-item bank, 16 bank-value history points, worn equipment, 30 days of XP snapshots and richer collection data, so every page can be explored before connecting RuneLite.

The server binds to `127.0.0.1:8765` by default. To reach it from another device on your LAN, start with `RUNEPROGRESS_HOST=0.0.0.0 ./scripts/start.sh`; the sync key is never revealed to non-loopback clients.

## Connect RuneLite

1. Start the server and open the site.
2. Click **Sync Setup** in the right-hand rail (or on the home page).
3. Get `runeprogress.jar` — any of these works:
   - **Download runeprogress.jar** in the Sync Setup panel (the server serves `plugin/build/runeprogress.jar` if you built it, otherwise the committed release jar in `plugin/dist/runeprogress.jar`).
   - Direct from the repo: [`plugin/dist/runeprogress.jar`](plugin/dist/runeprogress.jar) (SHA-256 in `plugin/dist/runeprogress.jar.sha256`, also attached to the [v1.0.0 release](https://github.com/CodyEdwin/runeprogress/releases/tag/v1.0.0)).
   - On **RuneLite Mobile**: press **Ctrl+Shift+U** in game (or **Update** in the launcher) to pull `runeprogress.jar` from the [`custom-plugins` release](https://github.com/CodyEdwin/runelite-mobile/releases/tag/custom-plugins) into `/sdcard/RuneLite/plugins`, where it hot-reloads. It can also be imported with *Import plugin (.jar)*.
   Copy it into RuneLite's plugins folder for desktop (`~/.runelite/plugins/`).
4. In RuneLite open **Configuration → RuneProgress** and paste:
   - **Endpoint URL**: `http://127.0.0.1:8765`
   - **Sync key**: the key from Sync Setup (or `data/config.json`)
5. Log in. The plugin syncs on login, after milestones, after loot/bank/equipment changes and every 15 minutes, and exposes a **RuneProgress** sidebar panel with status and **Sync now**.

### Build the plugin

```sh
./plugin/build.sh            # -> plugin/build/runeprogress.jar (Java 11 bytecode)
```

It compiles against the RuneLite jar bundled in `../runelite-mobile` by default. For desktop RuneLite use `RL="$HOME/.runelite/runelite.jar" ./plugin/build.sh`.

A tested release build is committed at `plugin/dist/runeprogress.jar` (plus its SHA-256) so a fresh clone can offer the plugin download in Sync Setup without a JDK; rebuilding replaces only your local `plugin/build/runeprogress.jar`.

The plugin collects:

- Skills, quests, achievement diaries and combat achievements on every sync.
- Collection log: the plugin auto-reads every entry when you open the Collection Log once, and captures new items instantly from chat/popup notifications.
- Boss kill counts and personal bests that RuneLite's **Chat Commands** plugin already stores.
- Worn equipment from RuneLite's equipment container.
- Bank contents from RuneLite's bank container whenever it opens or changes.
- **Every loot drop** from RuneLite's built-in **Loot Tracker** (`LootReceived` events), with a durable on-disk retry queue; existing Loot Tracker history (config group `loottracker`) is imported on first sync.
- An XP snapshot whenever your total XP changes.

See [plugin/README.md](plugin/README.md) and [docs/PLUGIN.md](docs/PLUGIN.md) for the full guide, settings and troubleshooting.

## Using the site

- **Home `/`** — live preview, profile cards, local totals and quick links into the tracker pages.
- **Profile `/<name>`** — OSRS board. Tabs support arrow keys. `?tab=skills|quests|diaries|cas`, `?page=<Collection Log page>`, and Combat Achievement filters (`ca-view`, `ca-tier`, `ca-monster`, `ca-type`, `ca-completed`) are reflected in the URL, so views can be bookmarked/shared locally.
- **Loot Tracker `/<name>/loot`** — search/filter/sort sources, click any monster to see its item breakdown and live drops. `?source=zulrah` deep-links a source.
- **Bank `/<name>/bank`** — search/sort items, inspect per-item GE and high-alch values, see top holdings and bank value history. **Refresh prices** pulls the latest OSRS Wiki prices (falls back to the bundled snapshot offline).
- **XP Tracker `/<name>/xp?range=7d`** — `24h`, `7d`, `30d` or `all`; chart plus per-skill table.
- **Right-hand rail** — Search profiles, Hiscores, Activities feed, Sync Setup (endpoint, key reveal/copy, plugin download, checklist, recent sync log).
- **Bakerisbeter vs Demo** — Bakerisbeter reflects only real synced/captured data; Demo contains synthetic showcase data and is never mixed with real profiles.

## Configuration

Server environment variables:

| Variable | Default | Purpose |
| --- | --- | --- |
| `RUNEPROGRESS_HOST` | `127.0.0.1` | Bind address (`127.0.0.1`, `localhost`, `::1`, `0.0.0.0`) |
| `RUNEPROGRESS_PORT` | `8765` | Port |
| `RUNEPROGRESS_DATA_DIR` | `./data` | SQLite DB, config, price cache, item icon cache, pid/log files |
| `RUNEPROGRESS_SYNC_KEY` | generated | Override the generated sync key (useful for tests/automation; not persisted) |
| `RUNEPROGRESS_PLUGIN_JAR` | `./plugin/build/runeprogress.jar`, falling back to `./plugin/dist/runeprogress.jar` | Plugin jar offered by Sync Setup |
| `RUNEPROGRESS_PRICE_REFRESH` | `1` | Set to `0` to stay fully offline and never fetch prices in the background |

`run.py` also accepts `--host`, `--port`, `--data-dir`, `--plugin-jar`, `--no-seed` and `--log-level`.

### Data, backup and reset

Everything lives in `data/`:

- `runeprogress.db` — profiles, snapshots, collection items, activities, sync log, loot history/events, bank items/snapshots, XP snapshots
- `config.json` — generated sync key (keep private)
- `prices.json` — last successful price refresh cache (optional; the bundled offline snapshot is in `server/seed/prices.json`)
- `item-icons/` — cached icons for non-collection-log items

Back up the folder to keep your history. To start fresh, stop the server and remove the database (and optionally `config.json`); the next start reseeds Bakerisbeter and Demo and generates a new key. If you keep `config.json`, your plugin key stays valid.

## Architecture

```
run.py                     entry point (stdlib HTTP server)
server/
  app.py                   wiring (settings, prices, icons, trackers, service, API)
  api.py / http.py         JSON API + threaded HTTP server + SPA fallback
  static.py                safe static files, CSP/security headers
  db.py                    SQLite schema, transactions, all SQL
  game_data.py             quests, diaries, CA varps, collection log, manifest
  xp.py                    OSRS XP/level/combat math
  validation.py            strict sync payload validation
  progress.py              diffing -> activity events
  service.py               profile building, sync orchestration, hiscores, seeds
  trackers.py              loot aggregation, bank valuation, XP ranges, equipment
  prices.py / icons.py     offline-first GE prices + item icon cache
  seed.py                  Bakerisbeter + Demo seeding
web/                       dependency-free ES-module SPA (HTML/CSS/JS, local assets)
plugin/                    Java 11 RuneLite plugin (hot-load safe, manual EventBus)
tests/                     Python unittest, node:test, Java logic/harness, Playwright E2E
scripts/                   start/stop/status/logs/test + data import helpers
docs/                      architecture, plugin guide, attribution, screenshots
```

More detail: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md). API summary is in that document too. Runtime dependencies for serving: Python standard library only. Build/test tooling: JDK 17/21 + RuneLite jar (plugin), Node 20+ (JS/E2E tests only), Playwright Chromium (E2E only).

## Testing

```sh
./scripts/test.sh          # Python (72 tests) + JS node:test + plugin build & Java logic tests
./scripts/test.sh e2e      # above + Playwright browser E2E (26 checks + screenshots)
```

- `npm install` once and `npx playwright install chromium` for the browser tests. Node is only needed for JS/E2E tests.
- The Python suite includes a real threaded HTTP server, auth/size/validation/security checks, seed fidelity (`Bakerisbeter` 1791/115/94 quests/11 CA points), diff/idempotency tests, loot/bank/XP/equipment tests, and a **cross-language contract test** that compiles the actual Java plugin client classes (`SyncClient`, `PendingStore`, `LootHistoryImporter`) and syncs them to the live HTTP server.
- E2E covers every profile tab, collection log browsing, drawers, gear toggle, Loot Tracker, Bank, XP Tracker, empty states, a synced payload appearing in the UI, mobile layout (no horizontal overflow), keyboard tab navigation and console-error cleanliness.
- Test artifacts: screenshots go to `$E2E_ARTIFACTS` (default `<tmp>/runeprogress-e2e`).

## Security and privacy

- Everything stays local: no analytics, no CDN scripts, no external fonts at runtime. The only outbound requests are optional OSRS Wiki price refreshes and on-demand item icon fetches from RuneProfile's public icon CDN (cached locally).
- Sync is authenticated with a generated key via `X-API-Key` (constant-time compare); bodies are limited to 2 MiB and validated field-by-field.
- Sync Setup only reveals the key to loopback clients; if you bind to `0.0.0.0`, LAN clients get only a hint and must read `data/config.json` on the host. When bound to loopback, requests whose `Host` header is not a loopback name (for example a DNS-rebinding page pointing its own domain at `127.0.0.1`) are rejected with `403 host_not_allowed`.
- The SPA is served with a strict CSP (`script-src 'self'`), `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY` and no CORS headers.
- The plugin never logs the sync key or payloads and only sends data to the configured Endpoint URL.
- Auto-login or account actions are intentionally out of scope.

## Data attribution

Quest, diary, combat achievement and collection log definitions, item icons, fonts and textures were derived from the open-source [ReinhardtR/runeprofile](https://github.com/ReinhardtR/runeprofile) project; the separate `runeprofile-plugin` was used as a reference for which RuneLite events/scripts expose game data. GE prices come from the [OSRS Wiki Real-time Prices API](https://prices.runescape.wiki/). Old School RuneScape content and icons belong to Jagex Ltd. Full details: [docs/ATTRIBUTION.md](docs/ATTRIBUTION.md).

## License

Project code is MIT licensed (see [LICENSE](LICENSE)); third-party data/assets retain their own terms and are documented in `docs/ATTRIBUTION.md`.
