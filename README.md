# RuneProgress

A local-first Old School RuneScape progress tracker with a RuneLite plugin that keeps it in
sync. It looks and feels like an in-game OSRS interface: skills, quests, achievement diaries,
combat achievements, collection log, hiscores and an activity feed.

> **Note:** the reference profile lives at
> [runeprofile.com/Bakerisbeter](https://runeprofile.com/Bakerisbeter). `runeprogress.com` does
> not resolve. This is an independent local project, not affiliated with RuneProfile, RuneLite or
> Jagex.

## Quick start

```sh
./scripts/start.sh                 # background server on http://127.0.0.1:8765
./scripts/status.sh
open http://127.0.0.1:8765/Bakerisbeter
```

First start generates a sync key in `data/config.json`. The **Sync Setup** button in the site's
right-hand rail shows the endpoint, key and plugin download. See [docs/PLUGIN.md](docs/PLUGIN.md)
to build and install the RuneLite plugin.

Full documentation: [README](README.md) · [Architecture](docs/ARCHITECTURE.md) ·
[Plugin guide](docs/PLUGIN.md) · [Changelog](CHANGELOG.md) · [Attribution](docs/ATTRIBUTION.md).
