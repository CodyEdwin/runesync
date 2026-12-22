# RuneProgress RuneLite plugin

Syncs a complete Old School RuneScape progress snapshot to your local RuneProgress server:

- Skills, quests, achievement diaries and combat achievements
- Collection Log items (auto-read when the log opens + live new-item notifications)
- Boss kill counts and personal bests from RuneLite's Chat Commands data
- **Worn equipment** (for the profile paper-doll gear view)
- **Bank contents** whenever the bank opens or changes — valued server-side with GE prices
- **Every loot drop** from RuneLite's Loot Tracker, with a durable retry queue
- **Imports your existing RuneLite Loot Tracker history** on first sync (aggregated per monster/event)
- **XP snapshots** on every sync for the XP Tracker page

## Build

```sh
./plugin/build.sh
# -> plugin/build/runeprogress.jar
```

The script builds Java 11 bytecode against the RuneLite client jar bundled in `../runelite-mobile`.
For a desktop RuneLite installation use:

```sh
RL="$HOME/.runelite/runelite.jar" ./plugin/build.sh
```

Run the logic tests with `sh plugin/test.sh`.

A tested release build is committed at `plugin/dist/runeprogress.jar` (checksum in `plugin/dist/runeprogress.jar.sha256`). It is also attached to the [RuneProgress v1.0.0 release](https://github.com/CodyEdwin/runeprogress/releases/tag/v1.0.0) and published to RuneLite Mobile's [`custom-plugins` release](https://github.com/CodyEdwin/runelite-mobile/releases/tag/custom-plugins) so the mobile client can download it in game.

## Install

1. Start the server (`./scripts/start.sh`; on a fresh clone the Sync Setup download uses `plugin/dist/runeprogress.jar` automatically).
2. Open <http://127.0.0.1:8765>, open **Sync Setup** in the right-hand rail (or on the home page) and press **Download runeprogress.jar**.
3. Copy it into RuneLite's plugins folder:
   - Desktop: `~/.runelite/plugins/`
   - RuneLite Mobile: press **Ctrl+Shift+U** in game (or **Update** in the launcher) to pull it from the `custom-plugins` release into `/sdcard/RuneLite/plugins`, or copy/import the jar yourself.
4. Restart RuneLite (or hot-load on RuneLite Mobile).
5. In RuneLite open **Configuration → RuneProgress** and set:
   - **Endpoint URL**: `http://127.0.0.1:8765` (copy from Sync Setup)
   - **Sync key**: the private key from Sync Setup (or `data/config.json`)
6. Log in. The plugin syncs automatically after login and every 15 minutes.

## What to open in-game

| Data | How it is captured |
| --- | --- |
| Skills, quests, diaries, combat achievements, boss KCs/PBs | Automatically on login / rapid sync triggers |
| Worn equipment | Captured from the equipment container on every sync / equipment change |
| Collection Log | Open the Collection Log once after login; the plugin auto-reads every entry, and notifications capture new items instantly |
| Bank & value | Open your bank once; every change triggers a sync and bank snapshots build value history |
| Loot | Enable RuneLite's built-in **Loot Tracker** plugin. Every drop event is recorded and existing saved Loot Tracker history is imported |

## Panel

The **RuneProgress** sidebar panel shows connection status, account, pending drops, bank/equipment/history capture state and recent sync summaries, with buttons for **Sync now**, **Open profile** and **Open Sync Setup**.

## Settings

| Setting | Default | Purpose |
| --- | --- | --- |
| Endpoint URL | `http://127.0.0.1:8765` | Local server base URL |
| Sync key | empty | Private key from Sync Setup (stored as a secret config value) |
| Auto sync | on | Rapid + periodic syncs without pressing anything |
| Auto sync interval | 15 min | Background sync cadence while logged in |
| Track all loot drops | on | Capture every `LootReceived` event |
| Import RuneLite loot history | on | Import aggregated history from RuneLite's Loot Tracker config |
| Track bank & value | on | Capture bank snapshots |
| Track worn equipment | on | Include worn gear for the paper-doll view |
| Include clan | on | Send clan name/rank/title when available |

## Reliability and safety

- Loot events are written to `~/.runelite/runeprogress-state.json` before syncing. Each event has a UUID so retries never double-count; events are removed only after the server acknowledges the sync.
- RuneLite history imports record a baseline of live events so re-importing history does not double-count drops.
- Only the local server configured in **Endpoint URL** receives data. The sync key is sent in the `X-API-Key` header and is never logged.
- Hot-load safe: EventBus consumers are registered manually in `startUp()` and unregistered in `shutDown()` (no `@Subscribe`), and the plugin compiles without `gameval` classes so it works with the RuneLite Mobile 1.13.9 jar.
- Client API calls happen on the client thread; HTTP and disk writes happen on the plugin's daemon worker thread.

## Troubleshooting

| Panel status | Meaning / fix |
| --- | --- |
| `Sync key rejected` | Re-copy the Sync key from Sync Setup (or `data/config.json`) into RuneProgress settings |
| `Server offline` | Start the local server with `./scripts/start.sh` and check the Endpoint URL |
| `Add your sync key in RuneProgress settings` | Paste the key from Sync Setup into the plugin config |
| Bank says `Not captured yet` | Open your bank in-game once, wait a few seconds (or press Sync now) |
| Loot page is empty | Enable RuneLite's **Loot Tracker** plugin, then kill something or press Sync now |
| Collection Log empty after first sync | Open the Collection Log in-game once; the plugin reads it automatically |

Logs are written to RuneLite's `latestlog.txt` with the `RuneProgress:` prefix (for example `RuneProgress: synced Bakerisbeter (...)`).
