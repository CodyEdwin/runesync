"""Application wiring: settings, game data, database, service and HTTP API."""

from __future__ import annotations

from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Callable

from . import __version__
from .api import Api
from .config import ConfigStore, Settings
from .db import Database
from .game_data import GameData, load_game_data
from .icons import ItemIconStore
from .prices import PriceService
from .seed import ensure_seeded
from .service import ProfileService
from .static import StaticSite
from .trackers import TrackerService
from .util import utc_now


@dataclass
class Application:
    settings: Settings
    game: GameData
    db: Database
    config_store: ConfigStore
    prices: PriceService
    icons: ItemIconStore
    trackers: TrackerService
    service: ProfileService
    static: StaticSite
    price_refresh_enabled: bool = True
    api: Api = field(init=False)
    version: str = __version__

    def __post_init__(self) -> None:
        self.api = Api(self)

    def now(self) -> str:
        return self.service.clock()

    def plugin_version(self) -> str:
        path = self.settings.root_dir / "plugin" / "VERSION"
        try:
            return path.read_text(encoding="utf-8").strip() or self.version
        except OSError:
            return self.version

    def close(self) -> None:
        self.db.close()


def create_app(
    settings: Settings | None = None,
    *,
    seed: bool = True,
    clock: Callable[[], str] = utc_now,
    refresh_prices: bool = True,
    icon_fetcher: Any = None,
    price_fetcher: Any = None,
) -> Application:
    resolved = settings or Settings.from_env()
    resolved_clock = clock or utc_now
    game = load_game_data(resolved.web_dir / "data" / "game.json")
    db = Database(resolved.db_path)
    config_store = ConfigStore(resolved)
    config_store.sync_key()  # generate on first start (or validate override)
    prices = PriceService(
        seed_path=resolved.root_dir / "server" / "seed" / "prices.json",
        cache_path=resolved.resolved_data_dir / "prices.json",
        fetch_json=price_fetcher,
        clock=resolved_clock,
    )
    icons = ItemIconStore(
        cache_dir=resolved.resolved_data_dir / "item-icons",
        seed_dir=resolved.root_dir / "server" / "seed" / "icons",
        fetcher=icon_fetcher,
    )
    trackers = TrackerService(db, game, prices, clock=resolved_clock)
    service = ProfileService(db, game, clock=resolved_clock, prices=prices, trackers=trackers)
    app = Application(
        settings=resolved,
        game=game,
        db=db,
        config_store=config_store,
        prices=prices,
        icons=icons,
        trackers=trackers,
        service=service,
        static=StaticSite(resolved.web_dir),
        price_refresh_enabled=refresh_prices,
    )
    if seed:
        added = ensure_seeded(service, game, resolved.root_dir / "server" / "seed")
        if added:
            import logging

            logging.getLogger("runeprogress.app").info("Seeded profiles: %s", ", ".join(added))
    if refresh_prices:
        prices.refresh_async(force=False)
    return app
