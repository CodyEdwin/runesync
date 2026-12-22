# Architecture

RuneSync 2.x runs entirely **inside RuneLite**: one plugin jar embeds a Quarkus web application that serves the tracker website, JSON API and an H2 database, and syncs the player's account in-process.

```
RuneLite client (Java 17+)
  ├─ RuneSyncPlugin   (plugin/src/plugin/java/net/runelite/client/plugins/runesync)
  │    ├─ collectors: skills, quests (script 4029), diaries (2200), CA varps, KC/PB, collection log
  │    │  (7797/2240/4100 + notifications), equipment (InventoryID.EQUIPMENT), bank (InventoryID.BANK),
  │    │  every LootReceived event (durable queue), RuneLite Loot Tracker history import
  │    ├─ RuneSyncPanel (sidebar) + RuneSyncConfig (config group "runesync")
  │    └─ RuneSyncBridge → extracts nested runesync-app.jar, loads it in its own URLClassLoader,
  │       calls the app's RuneSyncServer.start(port, dataDir)  ── daemon "runesync-server" thread
  └─ Embedded Quarkus 3.40.2 uber-jar application
       ├─ ApiResource (/api/...)  +  StaticRoutes (web/ bundled as resources)
       ├─ AppContext (CDI wiring, seeding, price refresh)
       ├─ Service / Validation / Progress / Trackers / GameData / Xp / Prices / Icons / ConfigStore
       ├─ Database → H2 file ~/.runelite/runesync/db/runesync.mv.db
       └─ HTTP 127.0.0.1:<port> (default 8765)
```

## Build layout

- `plugin/pom.xml` — Quarkus 3.40.2 platform BOM, Java 17 (`maven.compiler.release=17`), dependencies `quarkus-rest`, `quarkus-rest-jackson`, `quarkus-arc`, `com.h2database:h2`; `net.runelite:runelite:1.13.9` is `provided` (installed into the local Maven repo from the RuneLite jar by `plugin/build.sh`). `web/` and `seed/` are copied into the uber-jar as `runesync/web/...` and `runesync/seed/...`.
- `plugin/src/main/java/.../server/` — the Quarkus application (compiled and augmented by Maven).
- `plugin/src/plugin/java/.../runesync/` — RuneLite plugin classes, compiled separately with `javac --release 17` against the RuneLite jar only and packaged as the **outer** `runesync.jar`: ~15 plugin classes + a **nested** `runesync-app.jar` resource. RuneLite's `loadSideLoadPlugins()` does `ClassPath.from(pluginClassLoader).getAllClasses().map(ClassInfo::load)` and aborts on any failure, so the outer jar must contain only classes that load; the bridge extracts the nested app jar to `<dataDir>/cache/runesync-app.jar` and boots it in a `URLClassLoader` with platform parent. This split also keeps RuneLite's `javax.inject` annotations out of Quarkus ArC's bean archive.
- Quarkus is pinned to **3.40.2** (class-file major 61 / Java 17) because RuneLite Mobile's runtime is Java 17; Quarkus 4.x class files require Java 21.
- `plugin/build.sh` — installs the RuneLite jar as a Maven artifact if needed, runs `mvn package`, compiles the plugin classes, merges them and writes `plugin/build/runesync.jar`.

## Embedded server lifecycle

1. `RuneSyncPlugin.startUp()` registers manual `EventBus` consumers, creates the panel, and (unless `~/.runelite/runesync/server-stopped` exists) calls `RuneSyncBridge.start(port, ~/.runelite/runesync, true)` on a background thread (never blocking RuneLite's startup thread). The bridge extracts the nested app jar, creates a fresh classloader and sets `runesync.plugin.jar` so `/api/plugin/runesync.jar` serves the real outer plugin jar.
2. `RuneSyncServer.start` sets system properties (`quarkus.http.port`, `quarkus.http.host=127.0.0.1`, `runesync.port`, `runesync.data.dir`, `runesync.price.refresh`), spawns the `runesync-server` thread, sets the thread context classloader to the plugin's classloader and calls `Quarkus.run(null, exitHandler, args)` with a **custom exit handler** (Quarkus's default handler calls `System.exit`, which would kill RuneLite when the server stops). It waits for `AppContext` to initialise and for the port to accept connections.
3. The `StartupEvent` observer in `AppContext` initialises `ConfigStore` (creates the sync key), loads `GameData` from the bundled `web/data/game.json`, opens H2, creates `Prices`, `Icons`, `Trackers`, `Service`, seeds the real `Bakerisbeter` profile when missing, removes the legacy seeded `Demo` row from older databases, and optionally kicks off a background price refresh. No synthetic showcase profile is seeded.
4. `RuneSyncServer.syncJson(payload)` validates and syncs in-process for the plugin collector. `manifestJson()` exposes the manifest for the collector. `stop()` calls `Quarkus.asyncExit(0)` and joins the server thread.
5. The sidebar **Stop server / Start server** button toggles the embedded server without disabling RuneLite. Stopping writes `server-stopped` in the data dir (remembered across restarts), releases the port, closes the app classloader and skips auto-sync; starting removes the marker, reloads `runesync-app.jar` in a **fresh** `URLClassLoader` (Quarkus keeps static runtime state per classloader, so a stopped server cannot restart in the old loader) and reconnects to the same H2 database. Changing the website **port** still requires a RuneLite restart.
6. `RuneSyncPanel` polls nothing; the plugin pushes status updates through `SwingUtilities.invokeLater` (respecting the EDT). While the server is stopped the open/sync buttons are disabled and captured loot stays queued on disk until the server is started again.

## Server modules

| Class | Responsibility |
| --- | --- |
| `RuneSyncServer` | Static launcher: start (checks `AppContext` + listening port), stop (`Quarkus.asyncExit`), `isRunning`, `syncJson`, `manifestJson`, `profiles`, `version`, `baseUrl`. |
| `AppContext` | CDI `@ApplicationScoped` holder initialised on `StartupEvent`, closed on `ShutdownEvent`; builds and exposes all services. |
| `ApiResource` | Jakarta REST resource for `/api/*` (profiles, activities, hiscores, loot, bank, xp, manifest, setup, prices, item icons, plugin jar, sync). |
| `StaticRoutes` | Vert.x router observer: global Host-header guard, static files from `runesync/web/` with SPA fallback, CSP/security headers, 404/405 handling. |
| `ApiMappers` | `ExceptionMapper<ApiException>` (JSON error shape) and response filter adding `Cache-Control: no-store` + `nosniff`. |
| `ConfigStore` | Generates/loads the 43-char URL-safe sync key in `<dataDir>/config.json` (POSIX mode `0600`). |
| `GameData` | Indexes `game.json` (skills, 211 quests, 12 diaries/48 tiers, 655 CA tasks, 21 CA varps, 5 clog tabs/126 pages/1,738 items); CA varp bitmask decoding, GIM exemptions, tier thresholds, item-name lookup, manifest. |
| `Xp` | OSRS XP table, real/virtual levels, XP to next level, combat level formula, enriched skill entry. |
| `Validation` | Strict payload validation into `Payload` (bounded sizes, integer ranges, control-char stripping, unknown IDs tolerated with warnings, type confusion rejected with `400 validation_error` and `field`). |
| `Progress` | Snapshot diff → activity events (rules below). |
| `Database` | H2 schema (same tables as 1.0), single connection guarded by `synchronized`, explicit transactions for `commitSync`/`seedTrackerData`/`updateSyncLogResult`, identity keys via `getGeneratedKeys`. |
| `Trackers` | Loot aggregation + baseline reconciliation, bank fingerprint/valuation/history, XP ranges/timeline downsampling, equipment slots, profile tracker summary. |
| `Prices` | Offline-first GE prices: bundled `prices.json`, runtime cache, OSRS Wiki mapping + latest refresh via `java.net.http.HttpClient`, prior-price preservation for missing quotes, rejects empty payloads. |
| `Icons` | Runtime icon cache → bundled seed icons → RuneProfile CDN fetch (PNG validated, ≤200 KB, in-flight dedupe). |
| `Service` | Profile view models, list/search, activities pagination, hiscores, sync orchestration (`syncLock`, duplicate `syncId` cache, valuable-drop derivation from newly accepted live loot events, one transaction), seed import. |
| `Seeder` | Seeds the real `Bakerisbeter` snapshot and removes a legacy seeded `Demo` row from older databases. Never seeds a synthetic profile. |

## Database schema (H2)

Same logical schema as 1.0, with H2 types (`BIGINT GENERATED BY DEFAULT AS IDENTITY`, `VARCHAR` for JSON strings, ISO timestamps as `VARCHAR(40)`):

| Table | Purpose |
| --- | --- |
| `profiles` | One row per profile keyed by `username_key`; JSON columns for skills, quests, diaries, CA varps, kill counts, personal bests, equipment. |
| `profile_items` | Collection log items `(profile_id, item_id) → quantity, first_obtained_at, updated_at` (merged upward). |
| `activities` | Activity feed events (`type`, `data_json`, `created_at`), newest-first with id cursor. |
| `sync_log` | One row per sync with `sync_id UNIQUE` and cached `result_json` for idempotent retries. |
| `loot_history` | Imported aggregate RuneLite Loot Tracker totals per source + `baseline_live_kills`/`baseline_live_items_json` captured at import time. |
| `loot_events` | Live drops (`event_id UNIQUE`, source, type, combat level, amount, items JSON, timestamps). |
| `bank_items` | Current bank snapshot `(profile_id, item_id) → quantity, name, unit_value, alch_value`. |
| `bank_snapshots` | Bank value history points; identical fingerprints are not re-recorded. |
| `xp_snapshots` | XP snapshot per sync when total XP changed (or ≥1 h passed); `UNIQUE (profile_id, recorded_at)`. |
| `settings_meta` | Schema version. |

`Database.commitSync` runs in one transaction: profile insert/update (optional equipment update), item upserts, activity inserts (capturing generated ids), tracker rows (loot events/history, XP snapshot, bank snapshot replacing `bank_items` when the fingerprint changed) and the sync-log entry.

## Sync pipeline

1. `POST /api/sync` (external clients) checks `X-API-Key`/Bearer key, the 2 MiB limit, `Content-Type: application/json`, parses JSON and validates it. The plugin's `RuneSyncServer.syncJson` shares steps 2–4 without HTTP.
2. Under `Service.syncLock`: if `syncId` already exists with a cached result, return it with `duplicate: true`.
3. Load the old profile/items; derive activities (`Progress`) against the stored state (a brand-new profile is baseline → no events); `Trackers.prepareForSync` filters already-stored loot event ids, builds imported history rows with live baselines, fingerprints the bank (only changed banks create a snapshot), decides on an XP snapshot, serialises equipment only when the `equipment` field was present.
4. Valuable drops (GE unit value ≥ 1,000,000 gp) are derived from **newly accepted** live loot events for existing profiles.
5. Commit in one transaction; build the result (summary, new activities with ids, tracker counts, warnings) and cache it on the sync-log row.

### Activity rules

- **Level up**: milestones 10, 20, …, 90, 95, 99; only the highest crossed milestone per skill per sync.
- **XP milestone**: every 5M XP from 15M; highest crossed only.
- **Quest completed**: state becomes 2 (quest 9643 ignored).
- **Achievement diary tier**: completed count reaches the tier's task count.
- **Combat achievements**: bit-packed varps decoded to completed task indices; 1–20 new tasks emit task events (more are treated as catch-up); `combat_achievement_tier_reached` when cumulative points pass a tier threshold (41 / 169 / 436 / 1100 / 1965 / 2697).
- **New collection item**: newly obtained items, suppressed when <10 existed and >10 arrive at once (initial bulk import).
- **Maxed**: any new level-99 when total level reaches 24×99.
- **Valuable drop**: accepted live loot item with unit value ≥ 1M.
- Repeated identical syncs create no activities (and replays of a `syncId` return the cached result).

### Loot reconciliation

```
kills = history.kills + max(0, live.kills - baseline_live_kills)
qty(item) = history.qty(item) + max(0, live.qty(item) - baseline_qty(item))
```

When newer history arrives the baseline resets to the live totals known at that moment. Live events stay listed for the drop timeline.

## Sync payload (plugin → server)

```jsonc
{
  "username": "Bakerisbeter",
  "accountType": 0, "hardcoreMain": 0, "gimGroupSize": null,
  "clan": { "name": "...", "rank": 0, "icon": -1, "title": "..." },
  "skills": { "Attack": 9103031, "Hitpoints": 8551312 },       // all 24 skills
  "quests": { "0": 2, "4": 1 },                                 // 0/1/2
  "achievementDiaryTiers": [{ "areaId": 0, "tierIndex": 0, "completedCount": 5 }],
  "combatAchievementVarps": { "3116": 0, "3117": 3 },
  "killCounts": { "zulrah": 509 }, "personalBests": { "zulrah": 58.4 },
  "items": { "4151": 1 },
  "equipment": [{ "slot": "head", "itemId": 26382, "name": "Torva full helm" }],
  "bank": { "items": [{ "id": 995, "quantity": 2500000 }], "capturedAt": "..." },
  "lootEvents": [{ "eventId": "uuid", "source": "Zulrah", "sourceType": "NPC", "combatLevel": 725,
                   "amount": 1, "createdAt": "...", "items": [{ "id": 12932, "quantity": 1 }] }],
  "lootHistory": [{ "source": "Zulrah", "sourceType": "NPC", "kills": 412, "firstAt": "...", "lastAt": "...",
                    "items": [{ "id": 12932, "quantity": 2 }] }],
  "eventSource": "login|loot-received|bank-change|equipment-change|manual|auto-sync|...",
  "clientVersion": "2.1.0", "syncId": "uuid"
}
```

Omitted `equipment` keeps stored gear; `[]` clears it. Empty/omitted bank preserves the stored bank. `items` merge upward. Limits: body 2 MiB; ≤200 loot events (≤80 items each, ≤2000 total); ≤500 history entries; ≤1500 bank items; ≤100 valuable drops; ≤50 top-level fields.

## HTTP API

| Method & path | Auth | Notes |
| --- | --- | --- |
| `GET /api/health` | – | status, version, profile count, DB ping |
| `GET /api/profiles?q=` | – | summaries sorted by total level |
| `GET /api/search?q=&limit=` | – | search (1–25) |
| `GET /api/profiles/<u>` | – | full profile payload |
| `GET /api/profiles/<u>/activities?limit=&cursor=&types=` | – | cursor pagination + type filter |
| `GET /api/profiles/<u>/hiscores` | – | local ranks |
| `GET /api/profiles/<u>/loot?source=&events=` | – | totals, sources, selected detail, recent events |
| `GET /api/profiles/<u>/bank` | – | re-valued bank, top holdings, history |
| `GET /api/profiles/<u>/xp?range=24h\|7d\|30d\|all` | – | gains, skills, timeline |
| `GET /api/manifest` | – | plugin manifest |
| `GET /api/setup` | loopback + loopback Host for key | endpoint, sync key (loopback only), plugin info/hash, recent syncs |
| `GET /api/plugin/runesync.jar`, `.sha256` | – | running plugin jar / hash (404 when unavailable) |
| `GET /api/items/icon/<id>.png` | – | cached/local icon proxy |
| `GET /api/prices`, `POST /api/prices/refresh` | – | price cache status / synchronous forced refresh |
| `POST /api/sync` | `X-API-Key` or Bearer | JSON sync; 401/400/413/415 errors |

All API responses carry `Cache-Control: no-store` and `X-Content-Type-Options: nosniff`. Errors: `{"error": "...", "code": "...", "field": "optional"}`.

### Static routes

Any GET/HEAD path that is not `/api` or `/api/...` is served by `StaticRoutes`: `/assets/*`, `/data/*`, `/css/*`, `/js/*` and any extension-bearing path are served from `runesync/web/` inside the jar (with path traversal protection); extensionless routes (`/`, `/Bakerisbeter`, `/<name>/loot`, `/<name>/bank`, `/<name>/xp`, …) return `index.html` with the CSP header so the SPA router handles them. Non-GET/HEAD on static paths return 405 JSON.

## Frontend

- `web/js/app.js` boots data (`/data/game.json`, icon maps, atlas), builds the rail, installs link interception, routes with `history.pushState` + `popstate`, consumes `/#setup` to open the Sync Setup drawer.
- Views: `views/home.js`, `views/profile.js`, `views/trackers.js` (Loot/Bank/XP), `views/error.js`.
- Components: `character-card.js` (portrait/gear paper-doll), `skills.js`, `quests.js`, `diaries.js`, `combat-achievements.js`, `ca-panel.js`, `collection-log.js`, `recent.js`, `tracker-nav.js`, `shell.js` (rail + drawers + about), `chart.js`.
- Shared pure logic tested by Node: `xp.js`, `game.js`.
- `item-icon.js` renders collection-log items from the bundled 36×32 atlas and everything else via `/api/items/icon/<id>.png`.

## Security model

- Loopback-only HTTP server (`quarkus.http.host=127.0.0.1`). Foreign `Host` headers are rejected by Quarkus/Vert.x and the `StaticRoutes` guard; `/api/setup` independently checks the Host header before revealing the key or building URLs.
- Sync key generated on first start (`SecureRandom` 32 bytes → base64url, 43 chars), stored `0600`, compared in constant time, used only by `POST /api/sync`; the plugin's normal sync is in-process and needs no key.
- 2 MiB body limit (our JSON 413 plus Vert.x `max-body-size=8M`), media-type check, field-level validation; static files resolved inside `runesync/web` with `..`/NUL rejection; CSP (`script-src 'self'`, `img-src 'self' data: https://oldschool.runescape.wiki`), `X-Frame-Options: DENY`, `Referrer-Policy: same-origin`, no CORS.
- The plugin only logs status summaries, never payloads or keys.

## Plugin hot-load notes (RuneLite Mobile)

- No `@Subscribe`: consumers are registered manually with `eventBus.register(Class, consumer, 0)` in `startUp()` and unregistered in `shutDown()`.
- No `net.runelite.api.gameval.*` classes; stable numeric constants are named at the top of `RuneSyncPlugin.java`.
- Client API access happens on the client thread; HTTP/disk/bridge work runs on the plugin's daemon scheduler or the `runesync-server` thread.
- All panel mutations are marshalled to the Swing EDT.
- The jar is Java 17 bytecode. `DevPluginReloader` scans every class in a hot-reloaded jar, so hot-reloading the ~23 MB RuneSync jar on the phone takes noticeably longer than a tiny plugin (the sideloaded path at PLAY is not affected).

## Testing architecture

- `tests/java/.../RuneSyncLogicTest.java` — 85 checks: pending queue persistence/ack, loot history importer, sync response, manifest parser, XP math, validation errors, activity diffing, price merging, panel rendering/state, server start-stop helpers.
- `tests/java/.../RuneSyncContractTest.java` — 116 checks: built jar loaded with RuneLite's real sideloaded `PluginClassLoader` (every class loads, `@PluginDescriptor(name="RuneSync")` discoverable, `@Provides RuneSyncConfig` binding present), bridge-managed embedded Quarkus startup, real Bakerisbeter seed (and no seeded Demo), static files/CSP/traversal, setup + jar download, Host guard via raw socket, sync auth/validation/oversize, two-stage sync pipeline, loot/bank/XP/equipment endpoints, activity pagination/filters, graceful stop without `System.exit`, port release + restart in the same plugin, and persistence verified by a fresh child JVM process.
- `tests/js/` — 11 Node tests for shared frontend logic (including tests/fixtures/rich-profile.json).
- `tests/e2e/run.mjs` — 26 Playwright checks against the website served by the built plugin jar (`java -jar plugin/build/runesync.jar` with a temp data dir and random port). It creates the "Adventurer" test profile through the public sync API from `tests/fixtures/rich-{profile,trackers}.json` (never seeded), takes desktop + mobile screenshots and checks for console errors.

## Known limits

- Paper-doll equipment instead of 3D GLB models.
- Live loot needs RuneLite's Loot Tracker plugin enabled; imported history is aggregate-only.
- Stopping and starting the embedded server loads a fresh classloader each time; changing the **port** setting still requires a RuneLite restart. Starting takes a few seconds while Quarkus boots.
- Hot-reloading the large jar on RuneLite Mobile is slower than small plugins because every class in the jar is scanned.
- Jar bytes differ slightly between builds due to zip timestamps; the server computes its SHA-256 live.
