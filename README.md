# RuneSync

**RuneSync is a complete, local-first Old School RuneScape progress tracker that runs inside RuneLite.** One plugin gives you the website, the database, the sync and a sidebar panel — no separate server to start.

- Skills, quests, achievement diaries, combat achievements and collection log
- **Every loot drop** from RuneLite's Loot Tracker (live events + imported history)
- **Bank contents** with GE value, high-alch value and value history
- **Worn equipment** paper-doll view on your character card
- **XP tracking** with snapshots, 24h/7d/30d/all-time gains and charts
- A RuneProfile-style board plus Loot Tracker, Bank and XP Tracker pages

Source, releases and the prebuilt plugin jar live on GitHub: **[CodyEdwin/runesync](https://github.com/CodyEdwin/runesync)**.

> **About the reference profile:** the reference site is **[runeprofile.com/Bakerisbeter](https://runeprofile.com/Bakerisbeter)**. RuneSync is an independent local project inspired by it and is not affiliated with RuneProfile, RuneLite or Jagex Ltd.

![RuneSync home dashboard](docs/screenshots/01-home-desktop.png)

## How it works

```
RuneLite + RuneSync plugin jar (Java 17)
├─ RuneLite collectors (skills, quests, diaries, CA varps, clog, bank, gear, loot, KC/PB)
├─ Sidebar panel  ──  website status · start/stop server · open site / setup / profile · Sync now · tracker state
└─ Embedded Quarkus 3.40.2 application
   ├─ REST API (/api/...)  +  static website (this repo's web/ folder)
   ├─ H2 embedded database in ~/.runelite/runesync/db/
   ├─ bundled real Bakerisbeter seed, offline GE price snapshot, item icons
   └─ listens on http://127.0.0.1:8765 (configurable port)
```

Open **RuneSync** from RuneLite's plugin list to see the sidebar panel, then press **Open RuneSync website** (or open <http://127.0.0.1:8765>). The plugin syncs in-process through the same validation/service pipeline as `POST /api/sync`, so no key or endpoint setup is needed for normal use.

## What it tracks

| Area | What you get |
| --- | --- |
| **Profile board** `/<name>` | RuneProfile-style skills, quests, achievement diaries (breakdown modal), combat achievements (tiers, tasks, bosses, points bar), collection log browser across Bosses / Raids / Clues / Minigames / Other, latest collections and latest activities |
| **Worn equipment** | Paper-doll gear view on the character card: all 12 equipment slots, item icons, tooltips, GE gear value and a portrait/gear toggle |
| **Loot Tracker** `/<name>/loot` | Every `LootReceived` drop from RuneLite, grouped by monster/boss/event with total value, kills, average per kill, item breakdown, share bars and individual drop history. Existing RuneLite Loot Tracker history is imported on first sync and reconciled so retries never double-count |
| **Bank** `/<name>/bank` | Full bank contents captured when you open/change your bank, total GE value, high-alch value, search/sort, top holdings and bank value history |
| **XP Tracker** `/<name>/xp` | Sync-based XP snapshots, gains for 24h / 7d / 30d / all time, XP per day, levels gained, top skill and total XP chart |
| **Activity feed** | Level-up milestones, XP milestones, quest completions, diary tiers, combat achievement tiers/tasks, new collection items, valuable drops and maxed |
| **Hiscores** | Local rankings across profiles plus a link to the official OSRS hiscores |
| **Server control** | Stop/start the embedded website/server from the sidebar panel; stopping frees its port and memory and is remembered across RuneLite restarts |

### Screenshots

| Bakerisbeter (real imported profile) | Synced profile test fixture (gear paper-doll) |
| --- | --- |
| ![Bakerisbeter profile](docs/screenshots/02-baker-profile.png) | ![Synced profile with gear view](docs/screenshots/08-adventurer-profile.png) |

| Loot Tracker | Bank |
| --- | --- |
| ![Loot Tracker](docs/screenshots/10-adventurer-loot.png) | ![Bank](docs/screenshots/13-adventurer-bank.png) |

| XP Tracker | Activities drawer |
| --- | --- |
| ![XP Tracker](docs/screenshots/14-adventurer-xp.png) | ![Activities drawer](docs/screenshots/09-drawer-activities.png) |

| Sync Setup drawer (endpoint, key, plugin download) | Mobile layout (worn gear paper-doll) |
| --- | --- |
| ![Sync Setup drawer](docs/screenshots/07-drawer-setup.png) | ![RuneSync on a phone](docs/screenshots/mobile-adventurer-profile.png) |

All screenshots are captured by the Playwright E2E suite (`tests/e2e/run.mjs`) from the website served by the built plugin jar. The "Adventurer" profile in tracker screenshots is a test fixture created through the sync API by the E2E run (it is never seeded or shipped in the plugin).

## Install

1. **Get `runesync.jar`** — any of these works:
   - **RuneLite Mobile:** press **Ctrl+Shift+U** in game (or **Update** in the launcher) to download `runesync.jar` from the [`custom-plugins` release](https://github.com/CodyEdwin/runelite-mobile/releases/tag/custom-plugins) into `/sdcard/RuneLite/plugins`, where it hot-reloads. It can also be imported with *Import plugin (.jar)*.
   - **Desktop RuneLite:** copy [`plugin/dist/runesync.jar`](plugin/dist/runesync.jar) (or download it from the [GitHub release](https://github.com/CodyEdwin/runesync/releases)) into `~/.runelite/plugins/` and restart RuneLite.
   - Build it yourself (see below) or download it from the website's **Sync Setup** drawer.
2. Enable **RuneSync** in RuneLite's plugin list. Its sidebar panel shows the built-in website status and the site URL.
3. Click **Open RuneSync website** in the panel (or open <http://127.0.0.1:8765>). One real profile is seeded on first start:
   - **Bakerisbeter** — the real public RuneProfile snapshot captured 2026-12-21 (24 skills, total level 1791, combat 115, 94 completed + 5 in-progress quests, 182 quest points, 31 recorded diary tiers, 11 CA points). Tracker pages stay empty until your own plugin syncs — no data is invented for this profile.
   - No synthetic or demo profiles exist. Your own characters appear here automatically as soon as RuneLite syncs them. Older installs that still contain the legacy seeded `Demo` row have it removed on the next plugin start.
4. Log in with RuneLite. RuneSync syncs on login, after milestones, loot, bank/equipment changes and every 15 minutes; press **Sync now** in the panel at any time. Open your bank and Collection Log once so they can be captured. Enable RuneLite's **Loot Tracker** plugin for live drops.
5. Want the server off? Press **Stop server** in the sidebar panel. The embedded website/server stops immediately (freeing its memory and port), RuneLite keeps running, and the stopped state is remembered across restarts until you press **Start server**.

### RuneSync settings (Configuration → RuneSync)

| Setting | Default | Purpose |
| --- | --- | --- |
| Website port | `8765` | Local port for the built-in website (`http://127.0.0.1:<port>`). Restart RuneLite after changing it |
| Auto sync | on | Sync after login, milestones, loot, bank/equipment changes and on a timer |
| Auto sync interval | `15 min` | Background sync cadence while logged in |
| Track all loot drops | on | Capture every RuneLite `LootReceived` event |
| Import RuneLite loot history | on | Import existing aggregate history from RuneLite's Loot Tracker config |
| Track bank & value | on | Capture bank contents and build value history |
| Track worn equipment | on | Include worn gear for the paper-doll view |
| Include clan | on | Send clan name, rank and title when available |

### Sidebar panel

The **RuneSync** panel in RuneLite lets you manage everything from the game:

- **Website** card: running status, site URL, profile summary, **Open RuneSync website**, **Open Sync Setup** (`/#setup` deep link), **Open my profile** and **Stop server / Start server**. Stopping the server disables the open/sync buttons and persists until you start it again (marker file `~/.runelite/runesync/server-stopped`).
- **Account** card: logged-in character and current sync status.
- **Last sync** card: time, summary of what changed (activities, drops, items, bank/gear) and **Sync now**.
- **Trackers** card: pending drops, bank snapshot, worn equipment, loot history import state.

## Static read-only snapshot on GitHub Pages

A read-only build of RuneSync runs on GitHub Pages: **<https://codyedwin.github.io/runesync/>**. It contains the baked real Bakerisbeter profile so you can browse the profile board and tracker pages (empty until real syncs) without installing anything. No synthetic profile is included. GitHub Pages is static hosting only — live sync and your own profiles stay in the plugin on your machine.

```sh
node scripts/build_pages.mjs --out pages-dist   # bake the real Bakerisbeter profile + copy web/ with the /runesync/ base path
node scripts/test_pages.mjs --dir pages-dist     # Playwright check of the static build
```

The build adds a small `static-shim.js` (fetch/history base path + baked API responses) and publishes `pages-dist/` to the `gh-pages` branch (GitHub Pages → build from branch `gh-pages` / root).

## Using the site

- **Home `/`** — live preview, profile cards, local totals and quick links into the tracker pages.
- **Profile `/<name>`** — OSRS board. Tabs support arrow keys. `?tab=skills|quests|diaries|cas`, `?page=<Collection Log page>`, and Combat Achievement filters (`ca-view`, `ca-tier`, `ca-monster`, `ca-type`, `ca-completed`) are reflected in the URL.
- **Loot Tracker `/<name>/loot`** — search/filter/sort sources, click any monster to see its item breakdown and live drops. `?source=zulrah` deep-links a source.
- **Bank `/<name>/bank`** — search/sort items, inspect per-item GE and high-alch values, top holdings and bank value history.
- **XP Tracker `/<name>/xp?range=7d`** — `24h`, `7d`, `30d` or `all`; chart plus per-skill table.
- **Right-hand rail** — Search profiles, Hiscores, Activities feed, Sync Setup (endpoint, sync key for external API clients, plugin download, checklist, recent sync log).
- **Only real profiles** — Bakerisbeter is the real imported snapshot; every other profile comes from your own RuneLite sync. There is no synthetic showcase profile.

## Build the plugin

Requirements: **JDK 17+** (JDK 21 recommended), **Maven 3.9+** (`build.sh` downloads Apache Maven 3.9.16 into `plugin/.maven` on first use if `mvn` is not on PATH) and a **RuneLite client jar** (by default `../runelite-mobile/runelite/src/main/assets/components/runelite/runelite.jar`, or `~/.runelite/runelite.jar`).

```sh
./plugin/build.sh                                        # -> plugin/build/runesync.jar (~23 MB)
RL="$HOME/.runelite/runelite.jar" ./plugin/build.sh      # desktop RuneLite jar
```

What `build.sh` does:

1. `mvn package` builds the Quarkus 3.40.2 application as an uber-jar (`plugin/target/runesync-2.1.0-runner.jar`). Quarkus is pinned to **3.40.2** (Java 17 bytecode) because RuneLite Mobile's bundled runtime is Java 17; Quarkus 4 requires Java 21. The website (`web/`) and seed resources (`seed/`) are packaged as resources from the repo root.
2. The RuneLite plugin classes (`plugin/src/plugin/java`) are compiled with `javac --release 17` against the RuneLite jar only. They are packaged into the outer plugin jar together with the Quarkus app jar as a **nested** `runesync-app.jar` resource. RuneLite loads *every* class in a sideloaded jar and aborts if any fails, so the outer jar holds only the ~15 small RuneLite-facing classes; the bridge extracts `runesync-app.jar` to `~/.runelite/runesync/cache/` and boots it in its own classloader.
3. The result is copied to `plugin/build/runesync.jar` with its SHA-256 printed.

A tested release build is committed at `plugin/dist/runesync.jar` (+ `runesync.jar.sha256`); `plugin/build/` and `plugin/target/` are not tracked.

The outer plugin jar also has `Main-Class: ...RuneSyncBridge` for standalone preview.

### Preview without RuneLite

```sh
./scripts/run-standalone.sh            # serves plugin/build/runesync.jar on http://127.0.0.1:8765
./scripts/run-standalone.sh 8790 /tmp/runesync-preview
```

## Configuration, data and backup

Everything RuneSync stores lives under `~/.runelite/runesync/`:

| Path | Contents |
| --- | --- |
| `db/runesync.mv.db` | H2 embedded database: profiles, snapshots, collection items, activities, sync log, loot history/events, bank items/snapshots, XP snapshots |
| `config.json` | Generated sync key for external API clients (mode `0600`) |
| `prices.json` | Last successful OSRS Wiki price refresh cache (optional; bundled snapshot in `seed/prices.json`) |
| `item-icons/` | Cached icons for items outside the embedded seed set |
| `server-stopped` | Present when you stopped the server from the panel; remove it or press **Start server** to start the embedded server again |

The pending loot queue is kept in `~/.runelite/runesync-state.json`. Back up `~/.runelite/runesync/` to keep your history. Delete `db/` to start fresh (Bakerisbeter is reseeded; keep `config.json` if you use the external API key). Stopping/starting the server from the panel reloads Quarkus in a fresh classloader; changing the **Website port** setting still takes effect after restarting RuneLite.

On first start the database, key and the real Bakerisbeter profile are seeded from resources bundled inside the jar, so RuneSync works offline; only GE price refreshes and uncached item icons use the network.

## Architecture

```
plugin/
  pom.xml                 Quarkus 3.40.2 Maven project (uber-jar, Java 17)
  src/main/java/net/runelite/client/plugins/runesync/server/
    RuneSyncServer.java   start/stop the embedded Quarkus app from the plugin + in-process sync bridge
    AppContext.java       CDI wiring: config, game data, H2 DB, prices, icons, trackers, service, seeding
    ApiResource.java      REST API (/api/health, profiles, loot, bank, xp, manifest, setup, prices, items, sync, plugin jar)
    StaticRoutes.java     Host-header guard + static website from the jar with SPA fallback, CSP and security headers
    Service.java          profile view models, hiscores, activities, sync pipeline, seeding
    Trackers.java         loot reconciliation, bank valuation/history, XP ranges/timeline, equipment, summaries
    Progress.java         snapshot diff -> activity events
    Validation.java       strict sync payload validation
    Database.java         H2 schema, transactions and every SQL statement
    GameData.java / Xp.java / Prices.java / Icons.java / ConfigStore.java / Seeder.java
  src/plugin/java/net/runelite/client/plugins/runesync/
    RuneSyncPlugin.java   RuneLite plugin: collectors, scheduling, embedded server lifecycle, sync bridge
    RuneSyncPanel.java    sidebar panel    RuneSyncConfig.java    settings
    PendingStore.java / LootHistoryImporter.java / ManifestParser.java / SyncResponse.java
  src/main/resources/application.properties
web/                      dependency-free ES-module SPA, bundled into the plugin jar
seed/                     bakerisbeter.json, prices.json, icons/
tests/java/               Java logic tests + embedded-server contract test (RuneLite-like classloader)
tests/js/                 node:test unit tests for shared frontend logic
tests/fixtures/           test-only rich profile/tracker fixtures (never bundled or seeded)
tests/e2e/run.mjs         Playwright E2E against the website served by the built plugin jar
docs/                     architecture, plugin guide, attribution, screenshots
```

More detail (schema, API, sync payload, activity rules, security model): [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) and [docs/PLUGIN.md](docs/PLUGIN.md).

### HTTP API summary

| Method & path | Auth | Notes |
| --- | --- | --- |
| `GET /api/health` | – | status, version, profile count, DB check |
| `GET /api/profiles?q=`, `GET /api/search?q=&limit=` | – | profile summaries / search |
| `GET /api/profiles/<u>` | – | full profile payload |
| `GET /api/profiles/<u>/activities?limit=&cursor=&types=` | – | cursor pagination + type filter |
| `GET /api/profiles/<u>/hiscores` | – | local ranks |
| `GET /api/profiles/<u>/loot?source=&events=` | – | loot overview + selected source detail |
| `GET /api/profiles/<u>/bank` | – | current bank valued at current prices + history |
| `GET /api/profiles/<u>/xp?range=24h\|7d\|30d\|all` | – | XP gains, per-skill breakdown, timeline |
| `GET /api/manifest` | – | quest IDs, CA varps, diary task counts, item-name lookup |
| `GET /api/setup` | loopback only for key | endpoint, sync key (loopback only), plugin info/hash, recent syncs |
| `GET /api/plugin/runesync.jar`, `.sha256` | – | the running plugin jar / its hash |
| `GET /api/items/icon/<id>.png`, `GET /api/prices`, `POST /api/prices/refresh` | – | icon cache, price status/refresh |
| `POST /api/sync` | `X-API-Key` (or Bearer) | JSON sync payload; in-process plugin syncs share the same pipeline |

### Security and privacy

- Everything stays local: no analytics, no CDN scripts, no external fonts. Only optional OSRS Wiki price refreshes and on-demand item icon fetches use the network; results are cached.
- The plugin binds the embedded server to `127.0.0.1` only. Non-loopback `Host` headers are rejected by the HTTP layer and `/api/setup` never reflects a foreign `Host` or reveals the key to it (DNS-rebinding protection).
- `POST /api/sync` requires the generated key (constant-time compare); bodies are limited to 2 MiB and validated field-by-field. Error shape: `{"error": "...", "code": "...", "field": "..."}`.
- The SPA is served with a strict CSP (`script-src 'self'`), `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: same-origin`; no CORS headers.
- The plugin never logs payloads or the sync key and only listens locally.

## Testing

```sh
./scripts/test.sh          # build + 85 Java logic checks + 116 RuneLite-scan & embedded-server contract checks + 11 JS tests
./scripts/test.sh e2e      # above + 26 Playwright E2E checks against the built plugin jar's website
```

- `tests/java/.../RuneSyncLogicTest.java` — plugin helpers (pending queue, loot history import, sync response, manifest parser, panel rendering) and embedded server logic (XP math, validation, activity diffing, prices).
- `tests/java/.../RuneSyncContractTest.java` — loads the built `runesync.jar` with RuneLite's real sideloaded `PluginClassLoader`, verifies every class in the jar loads and `@PluginDescriptor(name = "RuneSync")` is found, starts the embedded Quarkus server through `RuneSyncBridge`, exercises health, the real seeded profile (and that no Demo profile exists), static site, CSP, setup, Host guard, auth/validation/oversize errors, a two-stage sync with activities/valuable drop/loot/bank/XP/equipment, idempotent replay, stop/start in the same plugin, and persistence across a fresh JVM process.
- `tests/js/` — shared frontend logic (XP/formatting, CA decoding, collection-log indexing, activity descriptors).
- `tests/e2e/run.mjs` — spawns the built plugin jar on a free port with a temp data dir, creates a rich test profile ("Adventurer") through the public sync API from `tests/fixtures/`, and drives Chromium through home, profile tabs/filters, collection log, drawers, `/#setup` deep link, gear paper-doll, Loot/Bank/XP pages, a synced JSON payload appearing in the UI, mobile layout checks and console-error checks; saves screenshots.
- Node 20+ is only needed for JS/E2E tests (`npm install` once, and Chromium for `npx playwright install chromium`). `E2E_ARTIFACTS` overrides the screenshot folder (default `<tmp>/runesync-e2e`).

## Data attribution

Quest, diary, combat achievement and collection log definitions, item icons, fonts and textures were derived from the open-source [ReinhardtR/runeprofile](https://github.com/ReinhardtR/runeprofile) project; the separate `runeprofile-plugin` was consulted as a reference for which RuneLite events/scripts expose game data. GE prices come from the [OSRS Wiki Real-time Prices API](https://prices.runescape.wiki/). Old School RuneScape content and icons belong to Jagex Ltd. Full details: [docs/ATTRIBUTION.md](docs/ATTRIBUTION.md).

## License

Project code is MIT licensed (see [LICENSE](LICENSE)); third-party data/assets retain their own terms and are documented in `docs/ATTRIBUTION.md`.
