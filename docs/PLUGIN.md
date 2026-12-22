# RuneSync plugin guide

****RuneSync** is a RuneLite plugin that embeds the RuneSync website, API and database. Installing the plugin is all you need: enable **RuneSync** in RuneLite's plugin list, open the sidebar panel and press **Open RuneSync website**. The embedded server can be stopped and restarted at any time from the panel.

- Source and releases: <https://github.com/CodyEdwin/runesync>
- In-game updates on RuneLite Mobile come from the [`custom-plugins` release](https://github.com/CodyEdwin/runelite-mobile/releases/tag/custom-plugins).

## 1. Install and update

- **RuneLite Mobile (in-game update):** press **Ctrl+Shift+U** in game (or **Update** in the launcher). The client downloads the newest jars listed in the `custom-plugins` release, including `runesync.jar`, into `/sdcard/RuneLite/plugins`, where they hot-reload. You can also import the jar with *Import plugin (.jar)*.
- **Desktop RuneLite:** copy [`plugin/dist/runesync.jar`](../plugin/dist/runesync.jar) (or the latest release asset on [GitHub](https://github.com/CodyEdwin/runesync/releases)) into `~/.runelite/plugins/` and restart RuneLite.
- **From the website:** the running plugin serves its own jar at `/api/plugin/runesync.jar`; the Sync Setup drawer has a **Download runesync.jar** button.

Requirements: RuneLite on **Java 17+** (the jar is Java 17 bytecode; the embedded Quarkus 3.40.2 server needs Java 17).

## 2. First run

1. Enable **RuneSync** and open its sidebar panel. It shows **Website: Running** and `http://127.0.0.1:8765` (the default port; change **Website port** in Configuration → RuneSync and restart RuneLite if needed). It may show **Website: Stopped** if you stopped the server earlier — press **Start server** to boot it again.
2. Press **Open RuneSync website**. First start creates `~/.runelite/runesync/`:
   - `db/runesync.mv.db` — embedded H2 database, seeded with the real **Bakerisbeter** snapshot only. No synthetic/demo profile is seeded; legacy seeded Demo rows are removed automatically.
   - `config.json` — generated sync key (used only by external `POST /api/sync` clients), mode `0600`.
   - `prices.json`, `item-icons/` — caches.
   - `server-stopped` — present while you have stopped the server from the panel.
3. Log in with RuneLite. The plugin syncs automatically (login +4 s, milestones, loot, bank/equipment changes, every 15 minutes) and after pressing **Sync now** in the panel.
4. Open your **bank** once so it can be captured, and open the **Collection Log** once so every page is read (new items are also captured from notifications). Enable RuneLite's **Loot Tracker** plugin to capture live drops.

No endpoint URL or sync key is needed in RuneSync's config: the plugin syncs in-process through the embedded server's validation and service pipeline.

## 3. What is captured and when

| Data | Trigger | Notes |
| --- | --- | --- |
| Skills, quests, achievement diaries, combat achievements, boss KCs/PBs, XP snapshot | Login, rapid events, manual sync, every 15 minutes | Quests via script 4029, diaries via 2200, CA varps + quest IDs from the in-process manifest, KCs/PBs from RuneLite Chat Commands config (`killcount` / `personalbest`) |
| Collection Log items | Opening the Collection Log (script 7797 + automatic search toggle + init 2240), live new-item notifications | Parses transmit script 4100; notifications from chat varbit 11959 and popup varc strings 387/388. POH adventure log (varbit 12061) is ignored so other players' logs are never captured |
| Worn equipment | Every sync | Reads `InventoryID.EQUIPMENT` (94), maps all 12 slots; sends `equipment: []` when everything is unequipped |
| Bank | Bank open, bank container changes, every sync | Reads `InventoryID.BANK` (95), skips empty/filler slots, canonicalises noted items, merges stacks; server dedupes identical banks by fingerprint |
| Every loot drop | RuneLite's **Loot Tracker** `LootReceived` event | All drops, queued in `~/.runelite/runesync-state.json` with UUIDs and retried until acknowledged |
| Existing RuneLite Loot Tracker history | First sync of each session | Reads `loottracker` config keys `drops_<TYPE>_<name>`; sends aggregate kills/items (no fabricated timestamps) |
| Valuable drop activities | Derived server-side from newly accepted live drops ≥ 1M gp | Retries never duplicate feed entries |

Rapid syncs are coalesced per trigger (about 2–4 s delay). **Sync now** always works. Loot events are written to disk before syncing and removed only after the server accepts them.

## 4. Sidebar panel

- **Website** card — running status, site URL, profile summary; **Open RuneSync website**, **Open Sync Setup** (opens `/#setup` directly), **Open my profile**, and **Stop server / Start server**. Stopping frees the server's port and memory without closing RuneLite, disables the open/sync buttons, and is remembered across restarts until you press **Start server**. Starting reloads the embedded Quarkus app in a fresh classloader and takes a few seconds; captured loot remains queued on disk meanwhile.
- **Account** card — character name and sync status.
- **Last sync** card — time and summary (activities, drops, items, bank/gear) plus **Sync now**.
- **Trackers** card — pending drops, bank snapshot, worn equipment, loot-history import state.

## 5. Settings (Configuration → RuneSync)

| Setting | Key | Default |
| --- | --- | --- |
| Website port (1024–65535) | `port` | `8765` |
| Auto sync | `autoSync` | `true` |
| Auto sync interval (5–120 minutes) | `autoSyncMinutes` | `15` |
| Track all loot drops | `trackLoot` | `true` |
| Import RuneLite loot history | `importLootHistory` | `true` |
| Track bank & value | `trackBank` | `true` |
| Track worn equipment | `trackEquipment` | `true` |
| Include clan | `includeClan` | `true` |

Changing the port requires restarting RuneLite (the panel's Stop/Start server cycle reuses the configured port in a fresh classloader).

## 6. Data, backup and security

- Everything is stored in `~/.runelite/runesync/` (plus `~/.runelite/runesync-state.json` for pending loot). Back up that folder to keep your history; delete `db/` to start fresh (Bakerisbeter is reseeded; no synthetic profile is created).
- The website listens on `127.0.0.1` only. Other devices cannot reach it; to use the site from another device on your LAN you would need a local reverse proxy/tunnel — the plugin itself is loopback-only.
- `/api/setup` reveals the sync key only to loopback clients with a loopback `Host` header; foreign `Host` headers are rejected.
- The plugin never logs payloads or the key, never auto-logs-in and performs no account actions.

## 7. Building from source

```sh
./plugin/build.sh                                  # uses ../runelite-mobile runelite.jar
RL="$HOME/.runelite/runelite.jar" ./plugin/build.sh   # desktop RuneLite jar
```

Needs JDK 17+, Maven 3.9+ (auto-downloaded into `plugin/.maven` on first run if `mvn` is absent) and a RuneLite client jar. See [plugin/README.md](../plugin/README.md).

## 8. Hot-load / RuneLite Mobile constraints

- EventBus consumers are registered manually (`eventBus.register(Class, consumer, 0)`) in `startUp()` and unregistered in `shutDown()`. No `@Subscribe` — hot-loaded subscriber methods on RuneLite Mobile's JVM fail with `LambdaConversionException`.
- No `net.runelite.api.gameval.*` classes (the installed 1.13.9 jar lacks them); stable numeric IDs are named constants at the top of `RuneSyncPlugin.java`.
- Client API access happens only on the client thread; HTTP/disk/bridge work runs on the plugin scheduler or the embedded server thread.
- The embedded Quarkus server is started on a background thread and stopped with a custom exit handler so stopping it never exits RuneLite. Start re-extracts/reloads `runesync-app.jar` in a fresh `URLClassLoader`; a port change still needs RuneLite to restart.
- RuneLite Mobile's dev reloader scans every class in a changed jar; hot-reloading the ~23 MB RuneSync jar takes several seconds (first load at PLAY is not affected).

## 9. Troubleshooting

| Symptom | Fix |
| --- | --- |
| Panel: **Could not start** | Another process is using the port. Change **Website port** in Configuration → RuneSync and restart RuneLite (or press **Start server** again after freeing the port) |
| **Open RuneSync website** shows nothing | Wait a few seconds after enabling the plugin (Quarkus takes ~5–10 s to boot); check the panel shows **Running** |
| Panel status: **Log in to sync** | Log in to the game; the plugin only captures data for a logged-in character |
| Bank says **Not captured yet** | Open your bank once in-game and wait a few seconds (or press **Sync now**) |
| Loot page empty on your profile | Enable RuneLite's Loot Tracker, kill something or press **Sync now**; existing RuneLite loot history is imported on the first sync |
| Collection Log stays empty | Open the Collection Log in-game once after logging in |
| Bakerisbeter missing | Delete `~/.runelite/runesync/db/` and restart RuneLite (the real snapshot is reseeded) |
| Server keeps starting stopped | Press **Start server** in the RuneSync panel, or delete `~/.runelite/runesync/server-stopped` |
| Old `runeprogress.jar` still loaded | RuneSync replaces the old plugin; delete `runeprogress.jar` from RuneLite's plugins folder and restart if both appear |

RuneLite log lines to look for (`latestlog.txt`):

```
RuneSync: started (website http://127.0.0.1:8765)
RuneSync: synced Bakerisbeter (2 new activities · 1 loot drop)
RuneSync: website stopped from the panel
RuneSync: stopped
```
