# RuneSync RuneLite plugin

**RuneSync** is a self-contained RuneLite plugin: it runs the RuneSync website, JSON API and H2 database **inside RuneLite** using an embedded Quarkus 3.40.2 application, and syncs your OSRS progress into it.

- Skills, quests, achievement diaries, combat achievements
- Collection Log (auto-read when opened + live new-item notifications)
- Boss kill counts and personal bests from RuneLite's Chat Commands config
- **Worn equipment** (paper-doll gear view on your profile)
- **Bank contents** whenever the bank opens/changes — valued with GE prices, with value history
- **Every loot drop** from RuneLite's Loot Tracker with a durable retry queue, plus **import of your existing RuneLite Loot Tracker history**
- **XP snapshots** on every sync for the XP Tracker page
- A **sidebar panel** with the website status/URL, **Open RuneSync website**, **Open Sync Setup**, **Open my profile**, **Stop server / Start server**, **Sync now** and tracker state

## Build

Requirements: **JDK 17+** and **Maven 3.9+** (the script downloads Apache Maven 3.9.16 into `plugin/.maven` automatically if `mvn` is not on PATH), plus a RuneLite client jar.

```sh
./plugin/build.sh                                        # -> plugin/build/runesync.jar
RL="$HOME/.runelite/runelite.jar" ./plugin/build.sh      # desktop RuneLite jar
```

`build.sh` builds the Quarkus uber-jar (`mvn package`, Java 17, Quarkus 3.40.2), compiles the RuneLite plugin classes (`plugin/src/plugin/java`) against the RuneLite jar, and packages them as the outer plugin jar with the Quarkus app nested as `runesync-app.jar`. RuneLite only scans the ~15 outer plugin classes (its sideload loader fails on any unloadable class); `RuneSyncBridge` extracts the nested app jar to `~/.runelite/runesync/cache/` and starts it. Prints the SHA-256 of `plugin/build/runesync.jar` (~21 MB).

A tested release build is committed at `plugin/dist/runesync.jar` (+ `runesync.jar.sha256`). It is attached to the GitHub release and published to RuneLite Mobile's [`custom-plugins` release](https://github.com/CodyEdwin/runelite-mobile/releases/tag/custom-plugins) for in-game updates.

## Install

1. **RuneLite Mobile:** press **Ctrl+Shift+U** in game (or **Update** in the launcher) to download `runesync.jar` from the `custom-plugins` release into `/sdcard/RuneLite/plugins` (hot-reloads), or import it via *Import plugin (.jar)*.
   **Desktop RuneLite:** copy `plugin/dist/runesync.jar` into `~/.runelite/plugins/` and restart RuneLite.
2. Enable **RuneSync** in RuneLite. The sidebar panel shows the built-in website (`http://127.0.0.1:8765`) — press **Open RuneSync website**. **Stop server** frees the embedded server's port and memory without closing RuneLite (remembered across restarts until **Start server**).
3. Log in. The plugin syncs on login, milestones, loot/bank/equipment changes and every 15 minutes; **Sync now** is always available. No endpoint or API key is needed in the plugin config.

## Settings (Configuration → RuneSync)

| Setting | Default | Purpose |
| --- | --- | --- |
| Website port | `8765` | Port for the embedded website (`http://127.0.0.1:<port>`); restart RuneLite after changing |
| Auto sync | on | Automatic syncs |
| Auto sync interval | `15 min` | Background cadence while logged in |
| Track all loot drops | on | Every `LootReceived` event |
| Import RuneLite loot history | on | Aggregate RuneLite Loot Tracker config import |
| Track bank & value | on | Bank snapshots and value history |
| Track worn equipment | on | Gear for the paper-doll view |
| Include clan | on | Clan name/rank/title |

## Data and privacy

- Data directory: `~/.runelite/runesync/` — `db/runesync.mv.db` (H2), `config.json` (sync key, mode `0600`, only for external `POST /api/sync` clients), `prices.json`, `item-icons/`.
- Pending loot queue: `~/.runelite/runesync-state.json` (events carry UUIDs; removed only after the server acknowledges them).
- The website binds to `127.0.0.1` only; foreign `Host` headers are rejected. The plugin never logs payloads or keys and only talks to your local server (plus the server's optional OSRS Wiki price / RuneProfile icon fetches).

## Jar layout (why the app jar is nested)

RuneLite's `PluginManager.loadSideLoadPlugins()` loads every class in each jar in `~/.runelite/sideloaded-plugins` and aborts the whole jar if any class fails to load. A flat Quarkus uber-jar contains optional classes with missing dependencies and multi-release `META-INF/versions` entries that fail, so RuneSync never appeared in the plugin list. `runesync.jar` therefore contains only the RuneLite-facing classes at the top level plus the nested `runesync-app.jar`, extracted at runtime to `~/.runelite/runesync/cache/runesync-app.jar`.

## Hot-load / RuneLite Mobile notes

- No `@Subscribe`: EventBus consumers are registered manually in `startUp()` and unregistered in `shutDown()`.
- No `net.runelite.api.gameval.*` classes (not in the RuneLite Mobile 1.13.9 jar); numeric IDs are named constants in `RuneSyncPlugin.java`.
- Client API calls run on the client thread; the Quarkus server starts on a background thread with a custom exit handler so stopping it never exits RuneLite's JVM.
- Quarkus 3.40.2 is pinned for Java 17 compatibility with RuneLite Mobile's runtime (Quarkus 4 requires Java 21).
- RuneLite Mobile's dev reloader scans every class in a changed jar; hot-reloading the ~23 MB jar takes a few seconds.

## Troubleshooting

| Panel status | Meaning / fix |
| --- | --- |
| `Could not start` | Port in use — change **Website port** and restart RuneLite |
| `Website failed to start` | Check the RuneLite log for `RuneSync:` / Quarkus lines |
| `Log in to sync` | Log in to the game |
| Bank `Not captured yet` | Open your bank once, wait a few seconds or press **Sync now** |
| Loot page empty | Enable RuneLite's Loot Tracker, then kill something or press **Sync now** |
| Collection Log empty | Open the Collection Log in game once |
