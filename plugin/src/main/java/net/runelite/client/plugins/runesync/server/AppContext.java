package net.runelite.client.plugins.runesync.server;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

/** Application wiring and lifecycle for the embedded RuneSync server (Quarkus CDI bean). */
@ApplicationScoped
public class AppContext
{
	public static final String VERSION = "2.1.0";
	private static volatile AppContext INSTANCE;

	public Path dataDir;
	public ConfigStore configStore;
	public GameData game;
	public Database db;
	public Prices prices;
	public Icons icons;
	public Trackers trackers;
	public Service service;
	public Path pluginJar;
	public int port = 8765;
	public boolean priceRefresh = true;

	public static AppContext get()
	{
		return INSTANCE;
	}

	public static AppContext require()
	{
		AppContext ctx = INSTANCE;
		if (ctx == null)
		{
			throw new ApiException(503, "starting", "RuneSync is still starting");
		}
		return ctx;
	}

	void onStart(@Observes StartupEvent event)
	{
		init();
	}

	void onStop(@Observes ShutdownEvent event)
	{
		if (db != null)
		{
			db.close();
		}
		INSTANCE = null;
	}

	void init()
	{
		dataDir = Paths.get(System.getProperty("runesync.data.dir", Paths.get(System.getProperty("user.home", "."), ".runelite", "runesync").toString()));
		try
		{
			Files.createDirectories(dataDir);
		}
		catch (Exception e)
		{
			throw new IllegalStateException("Could not create RuneSync data directory " + dataDir, e);
		}
		port = Integer.parseInt(System.getProperty("runesync.port", System.getProperty("quarkus.http.port", "8765")));
		String refreshProp = System.getProperty("runesync.price.refresh", "1").trim().toLowerCase();
		priceRefresh = !(refreshProp.equals("0") || refreshProp.equals("false") || refreshProp.equals("off") || refreshProp.equals("no"));

		configStore = new ConfigStore(dataDir);
		configStore.syncKey();
		game = GameData.loadBundled();
		db = new Database(dataDir.resolve("db").resolve("runesync"));
		prices = new Prices(dataDir.resolve("prices.json"), priceRefresh);
		icons = new Icons(dataDir.resolve("item-icons"), true);
		trackers = new Trackers(db, game, prices);
		service = new Service(db, game, prices, trackers, J::utcNow);
		pluginJar = locatePluginJar();

		List<String> seeded = Seeder.ensureSeeded(service, game, db);
		if (!seeded.isEmpty())
		{
			System.out.println("RuneSync: seeded profiles " + String.join(", ", seeded));
		}
		if (priceRefresh)
		{
			prices.refreshAsync(false);
		}
		INSTANCE = this;
	}

	private static Path locatePluginJar()
	{
		// The RuneLite-facing bridge passes the installed plugin jar path (this app classloader's
		// own jar is the extracted nested runesync-app.jar, which is not the jar users download).
		String external = System.getProperty("runesync.plugin.jar");
		if (external != null && !external.isEmpty())
		{
			try
			{
				Path path = Paths.get(external);
				if (Files.isRegularFile(path))
				{
					return path;
				}
			}
			catch (Exception ignored)
			{
			}
		}
		try
		{
			URI uri = AppContext.class.getProtectionDomain().getCodeSource().getLocation().toURI();
			Path path = Paths.get(uri);
			if (Files.isRegularFile(path) && path.getFileName().toString().toLowerCase().endsWith(".jar"))
			{
				return path;
			}
		}
		catch (Exception ignored)
		{
		}
		return null;
	}

	public Map<String, Object> info()
	{
		return J.map("version", VERSION, "port", port, "dataDir", dataDir.toString(), "profiles", db == null ? 0 : db.countProfiles());
	}
}
