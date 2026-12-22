# Data sources and attribution

RuneSync is a private, local-first project. It is **not affiliated with, endorsed by, or
connected to** RuneProfile, RuneLite, Jagex Ltd. or Old School RuneScape.

## Profile data

- `seed/bakerisbeter.json` is the public profile JSON returned by
  `https://runeprofile.com/api/profiles/Bakerisbeter`, captured on 2026-12-21, so the local site
  opens with the real Bakerisbeter profile. No collection log, bank, loot or equipment data was
  fabricated for this profile. This is the only profile bundled or seeded by RuneSync.
- `tests/fixtures/rich-profile.json` and `tests/fixtures/rich-trackers.json` are synthetic
  **test-only** fixtures adapted from the `pgn-profile-snapshot.json` fixture in
  [ReinhardtR/runeprofile](https://github.com/ReinhardtR/runeprofile) (renamed to `Adventurer`, clan
  data removed, note stripped) plus generated loot/bank/equipment/XP sample data. They are used only
  by the automated JS and browser tests, are never bundled in the plugin jar and never seeded into
  the database.

## Game data and visual assets

`web/data/game.json` (quests, achievement diaries, combat achievement tasks/bosses/varps,
collection log tabs/pages/items) and the assets in `web/assets/` and `web/data/icons/` were
converted on 2026-12-21 from the open-source
[ReinhardtR/runeprofile](https://github.com/ReinhardtR/runeprofile) repository and its CDN:

- Quest, diary, combat achievement and collection log definitions: `packages/runescape/src/`
- Item name catalog (`web/data/items.json`): `packages/runescape/src/loot-sources.ts`
- UI icons, skill icons, account-type shadows, tier icons, hiscores icon: `apps/web/src/core/assets/`
- Collection log item sprite atlas: `https://cdn.runeprofile.com/clog-atlas.json` + atlas PNG
  (stored locally as `web/assets/item-atlas.png` and `web/data/item-atlas.json`)
- Panel textures and scrollbars: `apps/web/src/core/assets/card/`, `scrollbar/`, `skill-tile.png`,
  `osrs-border-corners.png`
- RuneScape-style pixel fonts: `apps/web/src/core/assets/fonts/runescape*.woff2` (as distributed in
  that repository)
- Inter font: `apps/web/src/core/assets/fonts/inter.ttf`; Inter is licensed under the SIL Open Font
  License 1.1 (see `web/assets/fonts/OFL-Inter.txt`).

`seed/icons/*.png` is the offline seed cache of item icons fetched from RuneProfile's public item
icon endpoint `https://cdn.runeprofile.com/item/<id>.png`; the plugin resolves cached/seed icons and
fetches unknown items on demand into `~/.runelite/runesync/item-icons/`.

`web/assets/logo.svg`, `web/assets/favicon.svg` and `web/assets/avatar.svg` are original assets
created for RuneSync.

## Prices

GE prices and item metadata in `seed/prices.json` were retrieved on 2026-12-22 from the
[OSRS Wiki Real-time Prices API](https://prices.runescape.wiki/) (`/api/v1/osrs/latest` and
`/api/v1/osrs/mapping`). Runtime refreshes fetch the same public endpoints from the embedded server (`Prices.java`). The OSRS Wiki API data is available under the OSRS Wiki's
terms; this project only reads it for personal, local use.

## RuneLite plugin reference

The RuneProfile plugin at
[ReinhardtR/runeprofile-plugin](https://github.com/ReinhardtR/runeprofile-plugin) (BSD-2-Clause) was
consulted to learn which RuneLite events, scripts, interface/config IDs and config groups expose
in-game data (skills, quests via script 4029, diaries via script 2200, combat achievement varps,
collection log scripts 7797/2240/4100 and notifications, LootReceived, bank/equipment containers,
Chat Commands `killcount`/`personalbest`, Loot Tracker config keys). RuneSync's plugin is an
independent implementation with its own code, HTTP client, queue/store, panel and local-API
contract. No RuneProfile plugin source files are copied into this repository.

## RuneLite / Jagex

RuneLite is an open-source client (BSD-2-Clause). Old School RuneScape names, item icons, skill
icons, game data and the RuneScape font are the property of Jagex Ltd. They are used here only for
a private, non-commercial fan project that displays the account owner's own game progress.

## Trademarks

Old School RuneScape and RuneScape are trademarks of Jagex Ltd. RuneLite is a trademark of the
RuneLite developers. RuneProfile is a project by pgn. RuneSync is an independent local project
and is not affiliated with or endorsed by any of them.

## Runtime libraries bundled inside the plugin

The built plugin jar bundles the embedded server's runtime dependencies as an uber-jar:
[Quarkus](https://quarkus.io/) 3.40.2, Eclipse Vert.x, Netty, RESTEasy Reactive (Quarkus REST),
Jackson, Jakarta EE APIs, JBoss Logging, SmallRye and the pure-Java [H2 Database](https://h2database.com/)
engine. These are distributed under their respective open-source licenses (Apache License 2.0,
BSD/MIT-style licenses, EPL 2.0 for Jakarta APIs); see the `META-INF` license files inside the jar.
RuneLite client classes are **not** bundled — the plugin compiles against the RuneLite client jar
and runs inside it. The RuneSync plugin is loaded by RuneLite's plugin loader; the embedded
Quarkus server and H2 database are ordinary runtime dependencies of that plugin.
