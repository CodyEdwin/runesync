# RuneLite plugin guide

The RuneProgress plugin (`plugin/`) keeps your local tracker up to date with what is happening in RuneLite. It is a standalone, hot-loadable jar built for Java 11 and compiled against RuneLite's API (the RuneLite Mobile 1.13.9 jar by default).

- Technical source details and settings are also in [plugin/README.md](../plugin/README.md).
- Everything sent by the plugin goes to the **Endpoint URL** you configure (default `http://127.0.0.1:8765`).

## 1. Build

```sh
./plugin/build.sh                                  # uses ../runelite-mobile runelite.jar
RL="$HOME/.runelite/runelite.jar" ./plugin/build.sh   # or a desktop RuneLite jar
```

Output: `plugin/build/runeprogress.jar` (+ SHA-256 printed by the script). A tested release snapshot is committed at `plugin/dist/runeprogress.jar` with its checksum in `plugin/dist/runeprogress.jar.sha256`. The Sync Setup drawer in the web app serves the built jar if present, otherwise the committed one, together with its SHA-256 and version. The same jar is attached to the [v1.0.0 release](https://github.com/CodyEdwin/runeprogress/releases/tag/v1.0.0) and published to RuneLite Mobile's [`custom-plugins` release](https://github.com/CodyEdwin/runelite-mobile/releases/tag/custom-plugins).

## 2. Install

- **Desktop RuneLite**: copy `runeprogress.jar` into `~/.runelite/plugins/` and restart RuneLite.
- **RuneLite Mobile (in-game update)**: press **Ctrl+Shift+U** in game (or **Update** in the launcher). The client downloads the newest jars listed in the `custom-plugins` release, including `runeprogress.jar`, into `/sdcard/RuneLite/plugins`, where they hot-reload within a couple of seconds. You can also import the jar with *Import plugin (.jar)* or copy it into `RuneLite/plugins/` yourself.
- Open **Configuration → RuneProgress** and fill in:
  - **Endpoint URL**: e.g. `http://127.0.0.1:8765` (copy from Sync Setup)
  - **Sync key**: reveal/copy from Sync Setup (or read `data/config.json` on the server machine if you are connecting from another device)

Press **Sync now** in the RuneProgress sidebar panel at any time.

## 3. What is captured and when

| Data | Trigger | Notes |
| --- | --- | --- |
| Skills, quests, achievement diaries, combat achievements, boss KCs/PBs, XP snapshot | Login, rapid events, manual sync, every 15 minutes | Quests read via script 4029, diaries via 2200, CA varps + quest IDs from `/api/manifest`, KCs/PBs from RuneLite Chat Commands config groups `killcount` / `personalbest` |
| Collection Log items | Opening the Collection Log (script 7797 + automatic search toggle + init script 2240) and live new-item notifications | Parses collection-log transmit script 4100; notifications from chat varbit 11959 and popup varc strings 387/388. Ignores the POH adventure log (varbit 12061) so other players' logs are never captured. |
| Worn equipment | Every sync | Reads `InventoryID.EQUIPMENT` (94), maps slots head/cape/amulet/weapon/body/shield/arms/legs/gloves/boots/ring/ammo; sends `equipment: []` when everything is unequipped |
| Bank | Bank open, bank container changes, every sync | Reads `InventoryID.BANK` (95), skips empty/filler slots, canonicalises noted items, merges stacks; the server dedupes identical banks by fingerprint |
| Every loot drop | RuneLite's **Loot Tracker** `LootReceived` event | All drops, not just valuables. Events are queued in `~/.runelite/runeprogress-state.json` with UUIDs and retried until acknowledged |
| Existing RuneLite Loot Tracker history | First successful sync of each plugin session | Reads `loottracker` config keys `drops_<TYPE>_<name>`; sends aggregate kills/item totals, no fabricated timestamps |
| Valuable drop activities | Derived server-side from accepted live drops ≥ 1M gp | The plugin does not send them separately, so retries never duplicate feed entries |

### Rapid-sync triggers

After login (~4 s), collection log open/notification, quest completed scroll, combat task completion chat, achievement diary completion mesbox, bank open/change, equipment change, and each loot event (3 s coalescing). All rapid triggers respect the **Auto sync** setting; **Sync now** always works. With Auto sync disabled, loot events remain queued on disk until a manual sync.

## 4. Sidebar panel

- **Account & endpoint** card.
- **Status** card: current state (`Waiting for login`, `Synced successfully`, `Server offline`, `Sync key rejected`, etc.) and last sync summary/source.
- **Trackers** rows: pending drops, bank snapshot, worn equipment, loot history import state.
- **Sync now**, **Open profile**, **Open Sync Setup** buttons.
- Updates are marshalled to the Swing EDT.

## 5. Settings

| Setting | Key | Default |
| --- | --- | --- |
| Endpoint URL | `endpoint` | `http://127.0.0.1:8765` |
| Sync key (secret) | `syncKey` | empty |
| Auto sync | `autoSync` | `true` |
| Auto sync interval (5–120) | `autoSyncMinutes` | `15` |
| Track all loot drops | `trackLoot` | `true` |
| Import RuneLite loot history | `importLootHistory` | `true` |
| Track bank & value | `trackBank` | `true` |
| Track worn equipment | `trackEquipment` | `true` |
| Include clan | `includeClan` | `true` |

## 6. Hot-load & RuneLite Mobile constraints

- EventBus consumers are registered manually with `eventBus.register(Class, consumer, 0)` in `startUp()` and unregistered in `shutDown()`. **No `@Subscribe` is used** because hot-loaded subscriber methods on this RuneLite Mobile JVM fail with `LambdaConversionException`.
- No `net.runelite.api.gameval.*` classes are referenced (the installed 1.13.9 jar lacks them). Stable numeric IDs are named constants at the top of `RuneProgressPlugin.java`.
- Client API access happens only on the client thread (`ClientThread.invokeLater`, event handlers, `GameTick`). HTTP calls and disk writes run on a private daemon `ScheduledExecutorService` named `runeprogress-sync`.
- Syncs never overlap (`AtomicBoolean syncRunning`); rapid syncs are coalesced with a sequence number; scheduler futures are cancelled in `shutDown()`.

## 7. Reliability & troubleshooting

| Symptom | Fix |
| --- | --- |
| Panel: **Sync key rejected** | Recopy Sync key from Sync Setup / `data/config.json` into RuneProgress settings |
| Panel: **Server offline** | `./scripts/start.sh`, check `./scripts/status.sh`, verify Endpoint URL |
| Panel: **Sync key missing** | Paste key into Configuration → RuneProgress |
| Bank says `Not captured yet` | Open your bank once in-game, wait a few seconds |
| Loot page empty on a real profile | Enable RuneLite's Loot Tracker, kill a monster; or press Sync now. Existing RuneLite loot history is imported automatically on first sync |
| Collection Log still empty | Open the Collection Log in-game once after logging in; check the log for `RuneProgress:` lines |
| Sync fails with validation message | Check the server log `data/server.log`; update the game data (`npm run export:game-data`) if a new quest/diary/page was added in-game |
| Plugin did not load on mobile | Confirm the jar is in the RuneLite `plugins` folder, restart the client; a new plugin must be enabled once if disabled |

Log lines to look for in RuneLite's `latestlog.txt`:

```
RuneProgress: started (endpoint http://127.0.0.1:8765)
RuneProgress: synced Bakerisbeter (2 new activities · 1 loot drop)
RuneProgress: stopped
```

## 8. What requires internet

- The plugin itself talks only to your local server. Item names/prices it attaches as fallbacks come from RuneLite's own item cache.
- The server refreshes GE prices from the OSRS Wiki when online; the website remains fully usable offline with the bundled snapshot.
- Icons for items outside the collection-log atlas are fetched by the **server** from RuneProfile's item icon CDN on first view and cached under `data/item-icons/`.
