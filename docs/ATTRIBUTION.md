# Data sources and attribution

RuneProgress is a personal, local-first project. It is **not affiliated with, endorsed by, or
connected to** RuneProfile, RuneLite, Jagex Ltd. or Old School RuneScape.

## Profile data

- `server/seed/bakerisbeter.json` is the public profile JSON returned by
  `https://runeprofile.com/api/profiles/Bakerisbeter`, retrieved on 2026-12-21, so that the
  local site opens with the real Bakerisbeter profile.
- `server/seed/demo.json` is adapted from the `pgn-profile-snapshot.json` fixture in the
  open-source [ReinhardtR/runeprofile](https://github.com/ReinhardtR/runeprofile) repository
  (renamed to `Demo` and stripped of clan data) to provide a rich profile for development and
  manual exploration.

## Game data and assets

`web/data/game.json` (quests, achievement diaries, combat achievement tasks/bosses/varps,
collection log tabs/pages/items) and the icon/font/texture assets in `web/assets/` were
converted from the [ReinhardtR/runeprofile](https://github.com/ReinhardtR/runeprofile)
repository on 2026-12-21:

- Quest, diary, combat achievement and collection log definitions: `packages/runescape/src/`
- UI icons, skill icons, item sprite atlas, scrollbar and panel textures: `apps/web/src/core/assets/`
  and `https://cdn.runeprofile.com/clog-atlas.json`
- RuneScape-style pixel fonts: `apps/web/src/core/assets/fonts/` (as distributed in that
  repository)
- Inter font: SIL Open Font License 1.1 (see `web/assets/fonts/OFL-Inter.txt`)

The RuneProfile plugin (separate project, BSD-2-Clause) at
[ReinhardtR/runeprofile-plugin](https://github.com/ReinhardtR/runeprofile-plugin) was used as a
reference for which RuneLite events, scripts and config groups carry in-game data. No plugin
code was copied; RuneProgress's plugin is an independent implementation.

Old School RuneScape names, item icons, skill icons and game data are the property of Jagex Ltd.
They are used here only for a private, non-commercial fan project that displays the account
owner's own game progress.
