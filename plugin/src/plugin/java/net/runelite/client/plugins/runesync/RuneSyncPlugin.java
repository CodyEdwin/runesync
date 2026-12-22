package net.runelite.client.plugins.runesync;


import com.google.gson.Gson;
import com.google.inject.Provides;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.InventoryID;
import net.runelite.api.Item;
import net.runelite.api.ItemComposition;
import net.runelite.api.ItemContainer;
import net.runelite.api.MenuAction;
import net.runelite.api.Player;
import net.runelite.api.Quest;
import net.runelite.api.Skill;
import net.runelite.api.clan.ClanMember;
import net.runelite.api.clan.ClanRank;
import net.runelite.api.clan.ClanSettings;
import net.runelite.api.clan.ClanTitle;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.ScriptPostFired;
import net.runelite.api.events.ScriptPreFired;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStack;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.loottracker.LootReceived;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.util.LinkBrowser;
import net.runelite.client.util.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * RuneSync — syncs a complete OSRS progress snapshot (skills, quests,
 * diaries, combat achievements, collection log, worn equipment, bank and every
 * loot drop) to a local RuneSync server.
 *
 * EventBus consumers are registered by hand instead of with @Subscribe: this
 * plugin is hot-loaded on RuneLite Mobile, where reflective @Subscribe methods
 * of the plugin class fail with LambdaConversionException.
 */
@PluginDescriptor(
	name = "RuneSync",
	description = "Built-in OSRS progress tracker: serves the RuneSync website and syncs skills, quests, diaries, combat achievements, collection log, bank, gear, loot and XP",
	tags = {"runesync", "progress", "tracker", "loot", "bank", "xp", "collection log", "profile"},
	enabledByDefault = true
)
public class RuneSyncPlugin extends Plugin
{
	private static final Logger log = LoggerFactory.getLogger(RuneSyncPlugin.class);
	static final String PLUGIN_VERSION = "2.1.0";

	// RuneScript / interface ids. The installed RuneLite jar has no gameval classes,
	// so the stable numeric ids are kept here with their names.
	private static final int SCRIPT_QUEST_STATUS_GET = 4029;
	private static final int SCRIPT_DIARY_COMPLETION_INFO = 2200;
	private static final int SCRIPT_COLLECTION_DELAYED_TRANSMIT = 4100;
	private static final int SCRIPT_COLLECTION_LOG_SETUP = 7797;
	private static final int SCRIPT_COLLECTION_INIT = 2240;
	private static final int SCRIPT_NOTIFICATION_START = 3346;
	private static final int SCRIPT_NOTIFICATION_DELAY = 3347;
	private static final int MENU_COLLECTION_SEARCH_TOGGLE = 0x026d_004c;
	private static final int VARBIT_OPTION_COLLECTION_NEW_ITEM = 11959;
	private static final int VARBIT_COLLECTION_POH_HOST_BOOK_OPEN = 12061;
	private static final int VARC_STR_NOTIFICATION_TITLE = 387;
	private static final int VARC_STR_NOTIFICATION_MAIN = 388;
	private static final int GROUP_BANKMAIN = 12;
	private static final int GROUP_QUEST_COMPLETED = 153;
	private static final int VARBIT_IRONMAN = 1777;
	private static final int VARBIT_HC_MAIN = 16684;
	private static final int VARBIT_GIM_GROUPSIZE = 13049;
	private static final int ITEM_COINS = 995;
	private static final int ITEM_PLATINUM = 13204;
	private static final int ITEM_BANK_FILLER = 20594;

	private static final String GROUP_KILLCOUNT = "killcount";
	private static final String GROUP_PERSONALBEST = "personalbest";

	private static final int[] EQUIPMENT_INDEXES = {0, 1, 2, 3, 4, 5, 6, 7, 9, 10, 12, 13};
	private static final String[] EQUIPMENT_KEYS = {"head", "cape", "amulet", "weapon", "body", "shield", "arms", "legs", "gloves", "boots", "ring", "ammo"};

	// Task counts per diary area (Karamja, Ardougne, Falador, Fremennik, Kandarin, Desert,
	// Lumbridge, Morytania, Varrock, Wilderness, Western Provinces, Kourend) for easy/medium/hard/elite.
	private static final int[][] FALLBACK_DIARY_TASKS = {
		{10, 19, 10, 5}, {10, 12, 12, 8}, {11, 14, 11, 6}, {10, 9, 9, 6}, {11, 14, 11, 7}, {11, 12, 10, 6},
		{12, 12, 11, 6}, {11, 11, 10, 6}, {14, 13, 10, 5}, {12, 11, 10, 7}, {11, 13, 13, 7}, {12, 13, 10, 8}
	};

	private static final Pattern NEW_ITEM_CHAT = Pattern.compile("New item added to your collection log: (?<itemName>.*)");
	private static final Pattern DIARY_COMPLETION = Pattern.compile("Congratulations! You have completed all of the (?<difficulty>.+) tasks in the (?<area>.+) area");
	private static final Pattern CA_TASK_COMPLETION = Pattern.compile("Congratulations, you've completed an? (?:\\w+) combat task:");
	private static final Set<String> IGNORED_NOTIFICATION_ITEMS = Set.of(
		"Chompy bird hat", "Decorative sword", "Decorative armour", "Decorative helm", "Decorative shield",
		"Castlewars hood", "Castlewars cloak", "Rum", "Ancient page", "Graceful hood", "Graceful cape",
		"Graceful top", "Graceful legs", "Graceful gloves", "Graceful boots", "Mysterious page",
		"Decorative boots", "Decorative full helm", "Medallion fragment"
	);

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private ClientToolbar clientToolbar;

	@Inject
	private EventBus eventBus;

	@Inject
	private ConfigManager configManager;

	@Inject
	private ItemManager itemManager;

	@Inject
	private Gson gson;

	@Inject
	private RuneSyncConfig config;

	/**
	 * RuneLite instantiates plugins with a child Guice injector that binds the plugin instance as a
	 * module. Core plugins provide their config proxies with a @Provides method; without this the
	 * injector cannot resolve the RuneSyncConfig field above ("No implementation ... was bound").
	 */
	@Provides
	RuneSyncConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(RuneSyncConfig.class);
	}

	private RuneSyncPanel panel;
	private NavigationButton navButton;
	private final List<EventBus.Subscriber> subscriptions = new ArrayList<>();
	private ScheduledExecutorService scheduler;
	private PendingStore pendingStore;

	private volatile ManifestData manifest;
	private volatile long manifestFetchedAt;

	// Client-thread maps; concurrent because HTTP/scheduler threads read snapshots.
	private final Map<Integer, Integer> clogItems = new ConcurrentHashMap<>();
	private final Map<Integer, Integer> syncedClogItems = new ConcurrentHashMap<>();

	private final AtomicBoolean popupStarted = new AtomicBoolean(false);
	private final AtomicBoolean syncRunning = new AtomicBoolean(false);
	private final AtomicLong rapidSequence = new AtomicLong();

	private volatile ScheduledFuture<?> rapidFuture;
	private volatile ScheduledFuture<?> autoTickFuture;
	private final AtomicBoolean serverOp = new AtomicBoolean(false);
	private volatile boolean serverWanted = false;
	private static final String START_SUPPRESSED_MARKER = "server-stopped";
	private volatile boolean autoClogRetrieval = false;
	private volatile int autoClogResetTick = -1;
	private volatile int lastCollectionTick = -1;
	private volatile boolean historyImported = false;
	private volatile long lastAutoSyncAt = 0L;
	private volatile long lastAutoAttemptAt = 0L;
	private volatile String lastUsername = null;

	// ------------------------------------------------------------------ lifecycle
	@Override
	protected void startUp()
	{
		File stateFile = new File(System.getProperty("user.home", "."), ".runelite/runesync-state.json");
		pendingStore = new PendingStore(stateFile, gson);
		scheduler = Executors.newSingleThreadScheduledExecutor(runnable ->
		{
			Thread thread = new Thread(runnable, "runesync-sync");
			thread.setDaemon(true);
			return thread;
		});

		panel = new RuneSyncPanel(this);
		panel.setPending(pendingStore.pendingCount());
		panel.setSiteUrl(RuneSyncBridge.baseUrlFor(config.port()));
		final boolean suppressed = isStartSuppressed();
		serverWanted = !suppressed;
		if (suppressed)
		{
			applyStoppedUi();
			log.info("RuneSync: website stopped from the panel (press Start server to run it)");
		}
		else
		{
			panel.setSiteStatus("Starting…", 2);
			panel.setStatus("Starting the website…", 0);
			startEmbeddedServer(false, false);
		}

		navButton = NavigationButton.builder()
			.tooltip("RuneSync")
			.icon(icon())
			.priority(5)
			.panel(panel)
			.build();
		clientToolbar.addNavigation(navButton);

		// Manual EventBus registration (see class javadoc).
		listen(GameStateChanged.class, this::onGameStateChanged);
		listen(GameTick.class, this::onGameTick);
		listen(ItemContainerChanged.class, this::onItemContainerChanged);
		listen(WidgetLoaded.class, this::onWidgetLoaded);
		listen(ScriptPreFired.class, this::onScriptPreFired);
		listen(ScriptPostFired.class, this::onScriptPostFired);
		listen(ChatMessage.class, this::onChatMessage);
		listen(LootReceived.class, this::onLootReceived);

		autoTickFuture = scheduler.scheduleWithFixedDelay(this::autoTick, 60, 20, TimeUnit.SECONDS);
		log.info("RuneSync: started (website {})", RuneSyncBridge.baseUrlFor(config.port()));
		System.out.println("RuneSync: started (website " + RuneSyncBridge.baseUrlFor(config.port()) + ")");
	}

	private static boolean isStartSuppressed()
	{
		try
		{
			return Files.exists(RuneSyncBridge.defaultDataDir().resolve(START_SUPPRESSED_MARKER));
		}
		catch (RuntimeException e)
		{
			return false;
		}
	}

	private static void setStartSuppressed(boolean suppressed)
	{
		try
		{
			Path dir = RuneSyncBridge.defaultDataDir();
			Files.createDirectories(dir);
			Path marker = dir.resolve(START_SUPPRESSED_MARKER);
			if (suppressed)
			{
				Files.writeString(marker, "Stopped from the RuneSync panel. Press Start server in the panel to run it again.\n");
			}
			else
			{
				Files.deleteIfExists(marker);
			}
		}
		catch (Exception e)
		{
			log.warn("RuneSync: could not persist the server on/off choice: {}", e.getMessage());
		}
	}

	/** Start or stop the embedded website/server from the sidebar panel. */
	public void toggleServer()
	{
		if (!serverOp.compareAndSet(false, true))
		{
			return;
		}
		if (serverWanted)
		{
			// Stop: remember the choice so restarting RuneLite does not silently start it again.
			serverWanted = false;
			setStartSuppressed(true);
			final RuneSyncPanel p = panel;
			runOnUi(() ->
			{
				RuneSyncPanel current = panel;
				if (current != null)
				{
					current.setServerRunning(true, true);
					current.setSiteStatus("Stopping…", 2);
					current.setStatus("Stopping the website…", 0);
				}
			});
			Thread stopper = new Thread(() ->
			{
				try
				{
					RuneSyncBridge.stop();
				}
				finally
				{
					serverOp.set(false);
					runOnUi(() -> applyStoppedUi());
					log.info("RuneSync: website stopped from the panel");
					System.out.println("RuneSync: website stopped");
				}
			}, "runesync-stop");
			stopper.setDaemon(true);
			stopper.start();
		}
		else
		{
			serverWanted = true;
			setStartSuppressed(false);
			final RuneSyncPanel p = panel;
			runOnUi(() ->
			{
				RuneSyncPanel current = panel;
				if (current != null)
				{
					current.setServerRunning(false, true);
					current.setSiteStatus("Starting…", 2);
					current.setStatus("Starting the website…", 0);
				}
			});
			startEmbeddedServer(true, true);
		}
	}

	private void applyStoppedUi()
	{
		runOnUi(() ->
		{
			RuneSyncPanel p = panel;
			if (p == null)
			{
				return;
			}
			p.setSiteUrl(RuneSyncBridge.baseUrlFor(config.port()));
			p.setSiteStatus("Stopped", 0);
			p.setProfiles("Server stopped — press Start server");
			p.setServerRunning(false, false);
			p.setStatus("Website stopped", 0);
		});
	}

	private void startEmbeddedServer(boolean opAcquired, boolean manual)
	{
		if (!opAcquired && !serverOp.compareAndSet(false, true))
		{
			return;
		}
		final int port = config.port();
		// Quarkus takes a few seconds to boot; never block RuneLite's startup thread.
		Thread starter = new Thread(() ->
		{
			boolean ok = false;
			String error = null;
			try
			{
				ok = RuneSyncBridge.start(port, RuneSyncBridge.defaultDataDir(), true);
				error = RuneSyncBridge.lastError();
			}
			finally
			{
				serverOp.set(false);
			}
			final boolean started = ok;
			final String errText = error;
			final String url = RuneSyncBridge.baseUrlFor(port);
			final boolean stillWanted = serverWanted;
			if (started && !stillWanted)
			{
				RuneSyncBridge.stop();
				applyStoppedUi();
				return;
			}
			if (!started)
			{
				serverWanted = false;
			}
			runOnUi(() ->
			{
				RuneSyncPanel p = panel;
				if (p == null)
				{
					return;
				}
				p.setSiteUrl(url);
				if (started)
				{
					p.setSiteStatus("Running", 1);
					p.setStatus("Waiting for login…", 0);
					p.setProfiles(describeProfiles());
					p.setServerRunning(true, false);
				}
				else
				{
					p.setSiteStatus("Could not start", 3);
					p.setStatus("Website failed to start", 3);
					p.setServerRunning(false, false);
					p.setLastSync("Server error", errText == null || errText.isEmpty() ? "Is port " + port + " already in use?" : errText);
				}
			});
			if (started)
			{
				ScheduledExecutorService exec = scheduler;
				if (exec != null && !exec.isShutdown())
				{
					exec.execute(this::refreshManifestQuietly);
				}
				if (manual && config.autoSync() && isLoggedIn())
				{
					scheduleRapidSync("server-started", 2);
				}
			}
		}, "runesync-start");
		starter.setDaemon(true);
		starter.start();
	}

	private static String describeProfiles()
	{
		java.util.List<java.util.Map<String, Object>> profiles = RuneSyncBridge.profiles();
		if (profiles.isEmpty())
		{
			return "No profiles yet";
		}
		StringBuilder names = new StringBuilder();
		for (int i = 0; i < Math.min(3, profiles.size()); i++)
		{
			if (i > 0)
			{
				names.append(", ");
			}
			names.append(profiles.get(i).get("username"));
		}
		return profiles.size() + (profiles.size() == 1 ? " profile: " : " profiles: ") + names + (profiles.size() > 3 ? "…" : "");
	}

	@Override
	protected void shutDown()
	{
		for (EventBus.Subscriber subscription : subscriptions)
		{
			eventBus.unregister(subscription);
		}
		subscriptions.clear();
		if (rapidFuture != null)
		{
			rapidFuture.cancel(false);
			rapidFuture = null;
		}
		if (autoTickFuture != null)
		{
			autoTickFuture.cancel(false);
			autoTickFuture = null;
		}
		if (pendingStore != null)
		{
			pendingStore.save();
		}
		if (navButton != null)
		{
			clientToolbar.removeNavigation(navButton);
			navButton = null;
		}
		if (scheduler != null)
		{
			scheduler.shutdownNow();
			scheduler = null;
		}
		serverWanted = false;
		RuneSyncBridge.stop();
		panel = null;
		log.info("RuneSync: stopped");
		System.out.println("RuneSync: stopped");
	}

	private <T> void listen(Class<T> type, Consumer<T> consumer)
	{
		subscriptions.add(eventBus.register(type, consumer, 0));
	}

	// ------------------------------------------------------------------ RuneLite events
	private void onGameStateChanged(GameStateChanged event)
	{
		GameState state = event.getGameState();
		if (state == GameState.LOGGED_IN)
		{
			autoClogRetrieval = false;
			lastCollectionTick = -1;
			runOnUi(() ->
			{
				RuneSyncPanel p = panel;
				if (p != null)
				{
					p.setStatus(serverWanted ? "Logged in — syncing shortly" : "Website stopped", 0);
				}
			});
			if (config.autoSync())
			{
				scheduleRapidSync("login", 4);
			}
			if (RuneSyncBridge.isRunning())
			{
				ScheduledExecutorService exec = scheduler;
				if (exec != null)
				{
					exec.execute(this::refreshManifestQuietly);
				}
			}
		}
		else if (state != GameState.HOPPING && state != GameState.LOGGED_IN)
		{
			autoClogRetrieval = false;
			lastCollectionTick = -1;
			popupStarted.set(false);
		}
	}

	private void onGameTick(GameTick event)
	{
		int tick = client.getTickCount();
		if (autoClogResetTick >= 0 && tick >= autoClogResetTick)
		{
			autoClogResetTick = -1;
			autoClogRetrieval = false;
		}
		if (lastCollectionTick >= 0 && tick > lastCollectionTick + 2)
		{
			lastCollectionTick = -1;
			if (config.autoSync() && hasUnsyncedClogItems())
			{
				scheduleRapidSync("collection-log-open", 2);
			}
		}
	}

	private void onItemContainerChanged(ItemContainerChanged event)
	{
		int id = event.getContainerId();
		if (id == InventoryID.BANK.getId())
		{
			if (config.autoSync())
			{
				scheduleRapidSync("bank-change", 3);
			}
		}
		else if (id == InventoryID.EQUIPMENT.getId())
		{
			if (config.autoSync())
			{
				scheduleRapidSync("equipment-change", 3);
			}
		}
	}

	private void onWidgetLoaded(WidgetLoaded event)
	{
		if (event.getGroupId() == GROUP_BANKMAIN)
		{
			if (config.autoSync())
			{
				scheduleRapidSync("bank-open", 3);
			}
		}
		else if (event.getGroupId() == GROUP_QUEST_COMPLETED)
		{
			clientThread.invokeLater(() ->
			{
				if (config.autoSync())
				{
					scheduleRapidSync("quest-completed", 2);
				}
			});
		}
	}

	private void onScriptPreFired(ScriptPreFired event)
	{
		int scriptId = event.getScriptId();
		if (scriptId == SCRIPT_COLLECTION_DELAYED_TRANSMIT)
		{
			try
			{
				if (client.getVarbitValue(VARBIT_COLLECTION_POH_HOST_BOOK_OPEN) == 1)
				{
					return; // viewing someone else's log through the POH adventure log
				}
				Object[] args = event.getScriptEvent() == null ? null : event.getScriptEvent().getArguments();
				if (args == null || args.length < 3 || !(args[1] instanceof Number) || !(args[2] instanceof Number))
				{
					return;
				}
				int itemId = ((Number) args[1]).intValue();
				int quantity = ((Number) args[2]).intValue();
				if (itemId > 0 && quantity > 0)
				{
					storeClogItem(itemId, quantity);
					lastCollectionTick = client.getTickCount();
				}
			}
			catch (RuntimeException e)
			{
				log.debug("RuneSync: collection log transmit parse failed", e);
			}
		}
		else if (scriptId == SCRIPT_NOTIFICATION_START)
		{
			popupStarted.set(true);
		}
		else if (scriptId == SCRIPT_NOTIFICATION_DELAY)
		{
			if (!popupStarted.getAndSet(false) || !isLoggedIn())
			{
				return;
			}
			try
			{
				String title = client.getVarcStrValue(VARC_STR_NOTIFICATION_TITLE);
				if (title == null || !"Collection log".equalsIgnoreCase(stripTags(title).trim()))
				{
					return;
				}
				String mainText = stripTags(client.getVarcStrValue(VARC_STR_NOTIFICATION_MAIN)).trim();
				if (mainText.startsWith("New item:"))
				{
					String itemName = mainText.substring("New item:".length()).trim();
					handleClogNotification(itemName);
				}
			}
			catch (RuntimeException e)
			{
				log.debug("RuneSync: notification parse failed", e);
			}
		}
	}

	private void onScriptPostFired(ScriptPostFired event)
	{
		if (event.getScriptId() != SCRIPT_COLLECTION_LOG_SETUP)
		{
			return;
		}
		try
		{
			if (client.getVarbitValue(VARBIT_COLLECTION_POH_HOST_BOOK_OPEN) == 1)
			{
				clogItems.clear(); // never mix another player's log into our snapshot
				return;
			}
			if (autoClogRetrieval)
			{
				return;
			}
			autoClogRetrieval = true;
			autoClogResetTick = client.getTickCount() + 4;
			// Make the server transmit every collection log entry, then let the normal
			// setup script rebuild the view (closing the search again).
			client.menuAction(-1, MENU_COLLECTION_SEARCH_TOGGLE, MenuAction.CC_OP, 1, -1, "Search", null);
			client.runScript(SCRIPT_COLLECTION_INIT);
		}
		catch (RuntimeException e)
		{
			autoClogRetrieval = false;
			log.debug("RuneSync: could not auto-read collection log", e);
		}
	}

	private void onChatMessage(ChatMessage event)
	{
		ChatMessageType type = event.getType();
		String message = stripTags(event.getMessage() == null ? "" : event.getMessage());
		if (type == ChatMessageType.GAMEMESSAGE)
		{
			if (client.getVarbitValue(VARBIT_OPTION_COLLECTION_NEW_ITEM) == 1)
			{
				Matcher matcher = NEW_ITEM_CHAT.matcher(message);
				if (matcher.find())
				{
					handleClogNotification(matcher.group("itemName").trim());
				}
			}
			if (CA_TASK_COMPLETION.matcher(message).find() && config.autoSync() && isLoggedIn())
			{
				scheduleRapidSync("combat-achievement", 2);
			}
		}
		else if (type == ChatMessageType.MESBOX)
		{
			if (DIARY_COMPLETION.matcher(message).find() && config.autoSync() && isLoggedIn())
			{
				scheduleRapidSync("achievement-diary", 2);
			}
		}
	}

	private void onLootReceived(LootReceived event)
	{
		if (!config.trackLoot() || event.getItems() == null || event.getItems().isEmpty())
		{
			return;
		}
		try
		{
			JsonObject payload = buildLootEvent(event, Instant.now());
			if (payload == null)
			{
				return;
			}
			pendingStore.addLootEvent(payload);
			ScheduledExecutorService exec = scheduler;
			if (exec != null)
			{
				exec.execute(pendingStore::save);
			}
			int pending = pendingStore.pendingCount();
			runOnUi(() ->
			{
				RuneSyncPanel p = panel;
				if (p != null)
				{
					p.setPending(pending);
				}
			});
			if (config.autoSync())
			{
				scheduleRapidSync("loot-received", 3);
			}
		}
		catch (RuntimeException e)
		{
			log.warn("RuneSync: could not record loot event", e);
		}
	}

	// ------------------------------------------------------------------ collection log helpers
	private void storeClogItem(int itemId, int quantity)
	{
		if (itemId <= 0 || quantity <= 0)
		{
			return;
		}
		clogItems.merge(itemId, quantity, Math::max);
	}

	private boolean hasUnsyncedClogItems()
	{
		for (Map.Entry<Integer, Integer> entry : clogItems.entrySet())
		{
			if (!entry.getValue().equals(syncedClogItems.get(entry.getKey())))
			{
				return true;
			}
		}
		return false;
	}

	private void handleClogNotification(String itemName)
	{
		if (itemName == null || itemName.isEmpty() || IGNORED_NOTIFICATION_ITEMS.contains(itemName))
		{
			return;
		}
		Integer itemId = resolveItemId(itemName);
		if (itemId == null || itemId <= 0)
		{
			log.debug("RuneSync: could not resolve collection log item '{}'", itemName);
			return;
		}
		storeClogItem(itemId, 1);
		if (config.autoSync())
		{
			scheduleRapidSync("collection-notification", 3);
		}
	}

	private Integer resolveItemId(String itemName)
	{
		ManifestData current = manifest;
		if (current != null)
		{
			Integer fromManifest = current.itemLookup.get(itemName.trim().toLowerCase(Locale.ROOT));
			if (fromManifest != null)
			{
				return fromManifest;
			}
		}
		try
		{
			List<net.runelite.http.api.item.ItemPrice> found = itemManager.search(itemName);
			if (found != null && !found.isEmpty())
			{
				return found.get(0).getId();
			}
		}
		catch (RuntimeException e)
		{
			log.debug("RuneSync: item search failed for '{}'", itemName, e);
		}
		return null;
	}

	// ------------------------------------------------------------------ loot helpers
	private JsonObject buildLootEvent(LootReceived event, Instant when)
	{
		String source = stripTags(event.getName() == null ? "" : event.getName()).trim();
		if (source.isEmpty())
		{
			source = "Unknown";
		}
		Map<Integer, Integer> quantities = new LinkedHashMap<>();
		for (ItemStack stack : event.getItems())
		{
			if (stack == null || stack.getId() <= 0 || stack.getQuantity() <= 0)
			{
				continue;
			}
			int canonical = itemManager.canonicalize(stack.getId());
			if (canonical <= 0)
			{
				canonical = stack.getId();
			}
			quantities.merge(canonical, stack.getQuantity(), (a, b) -> (int) Math.min(1_000_000_000L, (long) a + (long) b));
		}
		if (quantities.isEmpty())
		{
			return null;
		}
		JsonArray items = new JsonArray();
		for (Map.Entry<Integer, Integer> entry : quantities.entrySet())
		{
			items.add(itemJson(entry.getKey(), entry.getValue()));
		}
		String type = event.getType() == null ? "UNKNOWN" : event.getType().name();
		if (type.equals("PICKPOCKET") || type.equals("PLAYER") || type.equals("EVENT"))
		{
			// valid RuneLite LootRecordType names
		}
		else
		{
			type = "NPC";
		}
		JsonObject object = new JsonObject();
		object.addProperty("eventId", UUID.randomUUID().toString());
		object.addProperty("source", source);
		object.addProperty("sourceType", type);
		object.addProperty("combatLevel", Math.max(-1, event.getCombatLevel()));
		object.addProperty("amount", Math.max(1, event.getAmount()));
		object.addProperty("createdAt", when.toString());
		object.add("items", items);
		return object;
	}

	private JsonObject itemJson(int itemId, int quantity)
	{
		JsonObject object = new JsonObject();
		object.addProperty("id", itemId);
		object.addProperty("quantity", Math.max(1, quantity));
		try
		{
			ItemComposition composition = itemManager.getItemComposition(itemId);
			if (composition != null)
			{
				String name = stripTags(composition.getName() == null ? "" : composition.getName()).trim();
				if (!name.isEmpty())
				{
					object.addProperty("name", name);
				}
				object.addProperty("unitValue", Math.min(1_000_000_000_000L, Math.max(0L, itemManager.getItemPrice(itemId))));
				object.addProperty("alch", Math.max(0, alchValue(itemId, composition)));
			}
		}
		catch (RuntimeException e)
		{
			log.debug("RuneSync: item metadata lookup failed for {}", itemId, e);
		}
		return object;
	}

	private int alchValue(int itemId, ItemComposition composition)
	{
		if (itemId == ITEM_COINS)
		{
			return 1;
		}
		if (itemId == ITEM_PLATINUM)
		{
			return 1000;
		}
		return composition == null ? 0 : Math.max(0, composition.getHaPrice());
	}

	// ------------------------------------------------------------------ scheduling
	private void scheduleRapidSync(String eventSource, int delaySeconds)
	{
		if (!config.autoSync() || !serverWanted || serverOp.get() || !RuneSyncBridge.isRunning())
		{
			return;
		}
		ScheduledExecutorService exec = scheduler;
		if (exec == null || exec.isShutdown())
		{
			return;
		}
		long sequence = rapidSequence.incrementAndGet();
		ScheduledFuture<?> previous = rapidFuture;
		if (previous != null)
		{
			previous.cancel(false);
		}
		rapidFuture = exec.schedule(() ->
		{
			if (sequence == rapidSequence.get())
			{
				performSync(eventSource);
			}
		}, delaySeconds, TimeUnit.SECONDS);
	}

	private void autoTick()
	{
		try
		{
			if (!config.autoSync() || syncRunning.get() || !serverWanted || serverOp.get() || !RuneSyncBridge.isRunning())
			{
				return;
			}
			long intervalMs = Math.max(5, config.autoSyncMinutes()) * 60_000L;
			long now = System.currentTimeMillis();
			// Gate on the last attempt as well as the last success so an offline
			// server is not retried every 20-second tick all session long.
			long last = Math.max(lastAutoAttemptAt, lastAutoSyncAt);
			if (last > 0 && now - last < intervalMs)
			{
				return;
			}
			lastAutoAttemptAt = now;
			clientThread.invokeLater(() ->
			{
				if (!config.autoSync() || !isLoggedIn())
				{
					return;
				}
				ScheduledExecutorService exec = scheduler;
				if (exec != null && !exec.isShutdown())
				{
					exec.execute(() -> performSync("auto-sync"));
				}
			});
		}
		catch (RuntimeException e)
		{
			log.debug("RuneSync: auto-sync tick failed", e);
		}
	}

	public void manualSync()
	{
		if (!serverWanted || !RuneSyncBridge.isRunning())
		{
			RuneSyncPanel p = panel;
			if (p != null)
			{
				p.setStatus("Website stopped", 0);
			}
			return;
		}
		ScheduledExecutorService exec = scheduler;
		if (exec == null || exec.isShutdown())
		{
			return;
		}
		setSyncUi("Syncing…", 0);
		exec.execute(() -> performSync("manual"));
	}

	public void openSite()
	{
		if (!RuneSyncBridge.isRunning())
		{
			return;
		}
		LinkBrowser.browse(RuneSyncBridge.baseUrl() + "/");
	}

	public void openProfile()
	{
		if (!RuneSyncBridge.isRunning())
		{
			return;
		}
		String name = lastUsername;
		String base = RuneSyncBridge.baseUrl();
		if (name == null || name.isEmpty())
		{
			LinkBrowser.browse(base + "/");
			return;
		}
		try
		{
			String encoded = URLEncoder.encode(name, StandardCharsets.UTF_8.name()).replace("+", "%20");
			LinkBrowser.browse(base + "/" + encoded);
		}
		catch (Exception e)
		{
			LinkBrowser.browse(base + "/");
		}
	}

	public void openSetup()
	{
		LinkBrowser.browse(RuneSyncBridge.baseUrl() + "/#setup");
	}

	// ------------------------------------------------------------------ synchronisation
	private void refreshManifestQuietly()
	{
		try
		{
			if (!RuneSyncBridge.isRunning())
			{
				return;
			}
			ManifestData fetched = loadManifestLocal();
			manifest = fetched;
			manifestFetchedAt = System.currentTimeMillis();
			log.debug("RuneSync: manifest loaded ({} quests, {} CA varps, {} diary areas)", fetched.questIds.length, fetched.combatAchievementVarps.length, fetched.diaries.size());
		}
		catch (Exception e)
		{
			log.debug("RuneSync: manifest load failed: {}", e.getMessage());
		}
	}

	private ManifestData loadManifestLocal()
	{
		String json = RuneSyncBridge.manifestJson();
		JsonObject root = gson.fromJson(json, JsonObject.class);
		return ManifestParser.parse(root);
	}

	private void setSyncUi(String status, int tone)
	{
		runOnUi(() ->
		{
			RuneSyncPanel p = panel;
			if (p != null)
			{
				p.setSiteUrl(RuneSyncBridge.baseUrl());
				p.setSiteStatus(RuneSyncBridge.isRunning() ? "Running" : "Stopped", RuneSyncBridge.isRunning() ? 1 : 3);
				p.setServerRunning(RuneSyncBridge.isRunning(), serverOp.get());
				p.setStatus(status, tone);
			}
		});
	}

	private void performSync(String eventSource)
	{
		if (!syncRunning.compareAndSet(false, true))
		{
			return;
		}
		RuneSyncPanel currentPanel = panel;
		runOnUi(() ->
		{
			RuneSyncPanel p = panel;
			if (p != null)
			{
				p.setStatus("Syncing…", 0);
				p.setSyncing(true);
			}
		});
		try
		{
			if (!RuneSyncBridge.isRunning())
			{
				throw new IllegalStateException("The built-in RuneSync website is stopped. Press Start server in the RuneSync panel.");
			}
			ManifestData currentManifest = manifest;
			if (currentManifest == null || System.currentTimeMillis() - manifestFetchedAt > TimeUnit.HOURS.toMillis(1))
			{
				currentManifest = loadManifestLocal();
				manifest = currentManifest;
				manifestFetchedAt = System.currentTimeMillis();
			}

			final ManifestData manifestForCollect = currentManifest;
			CompletableFuture<CollectResult> future = new CompletableFuture<>();
			clientThread.invokeLater(() ->
			{
				try
				{
					future.complete(collectBundle(manifestForCollect, eventSource));
				}
				catch (Throwable t)
				{
					future.completeExceptionally(t);
				}
			});

			CollectResult bundle;
			try
			{
				bundle = future.get(20, TimeUnit.SECONDS);
			}
			catch (TimeoutException e)
			{
				throw new IllegalStateException("RuneLite did not answer in time. Try again in a moment.");
			}

			if (bundle == null || bundle.notLoggedIn)
			{
				setSyncUi("Log in to sync", 2);
				return;
			}

			String payloadJson = gson.toJson(bundle.payload);
			String responseJson = RuneSyncBridge.syncJson(payloadJson);
			SyncResponse response = SyncResponse.from(gson.fromJson(responseJson, JsonObject.class));

			// Acknowledge exactly the events that were in this request; newer events stay queued.
			Set<String> acked = PendingStore.eventIds(bundle.sentLootEvents);
			pendingStore.acknowledge(acked);
			ScheduledExecutorService exec = scheduler;
			if (exec != null && !exec.isShutdown())
			{
				exec.execute(pendingStore::save);
			}
			if (bundle.historyIncluded)
			{
				historyImported = true;
			}
			syncedClogItems.clear();
			for (Map.Entry<Integer, Integer> entry : bundle.clogSnapshot.entrySet())
			{
				syncedClogItems.put(entry.getKey(), entry.getValue());
			}
			lastAutoSyncAt = System.currentTimeMillis();
			lastUsername = bundle.username;

			final int pendingLeft = pendingStore.pendingCount();
			final String username = bundle.username;
			final String summary = buildSummary(response, bundle);
			final String bankText = bundle.bankItemCount > 0 ? bundle.bankItemCount + " items captured" : "Not captured yet";
			final String equipmentText = bundle.equipmentIncluded ? (bundle.equipmentCount > 0 ? bundle.equipmentCount + " slots captured" : "Nothing equipped") : "Skipped";
			final String historyText = bundle.historyIncluded ? (bundle.historyCount > 0 ? bundle.historyCount + " sources imported" : "No history found") : (historyImported ? "Imported earlier" : "Not imported");
			final String clockText = java.time.LocalTime.now().withNano(0).toString();
			runOnUi(() ->
			{
				RuneSyncPanel p = panel;
				if (p == null || !serverWanted || !RuneSyncBridge.isRunning())
				{
					return;
				}
				p.setAccount(username);
				p.setSiteStatus("Running", 1);
				p.setSiteUrl(RuneSyncBridge.baseUrl());
				p.setProfiles(describeProfiles());
				p.setServerRunning(true, false);
				p.setStatus("Synced successfully", 1);
				p.setLastSync(clockText + " · " + (response.duplicate ? "Already up to date" : summary), "Source: " + eventSource + " · " + bundle.pendingSent + " drop(s) sent");
				p.setPending(pendingLeft);
				p.setBankStatus(bankText);
				p.setEquipmentStatus(equipmentText);
				p.setHistoryStatus(historyText);
				p.setSyncing(false);
			});
			log.info("RuneSync: synced {} (source {}, {} new activities, {} new drops, {} bank items, {} pending left)",
				username, eventSource, response.newActivities, response.newLootEvents, bundle.bankItemCount, pendingLeft);
			System.out.println("RuneSync: synced " + username + " (" + summary + ")");

			if (pendingLeft > 0)
			{
				scheduleRapidSync("pending-retry", 4);
			}
		}
		catch (Exception e)
		{
			String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
			reportFailure(currentPanel, "Sync failed", message, 3);
			log.warn("RuneSync: sync failed", e);
		}
		finally
		{
			syncRunning.set(false);
			runOnUi(() ->
			{
				RuneSyncPanel p = panel;
				if (p != null)
				{
					p.setSyncing(false);
				}
			});
		}
	}

	private String buildSummary(SyncResponse response, CollectResult bundle)
	{
		List<String> parts = new ArrayList<>();
		if (response.newActivities > 0)
		{
			parts.add(response.newActivities + " new activit" + (response.newActivities == 1 ? "y" : "ies"));
		}
		if (response.newLootEvents > 0)
		{
			parts.add(response.newLootEvents + " loot drop" + (response.newLootEvents == 1 ? "" : "s"));
		}
		if (response.newItems > 0)
		{
			parts.add(response.newItems + " new item" + (response.newItems == 1 ? "" : "s"));
		}
		if (response.bankSnapshot)
		{
			parts.add("bank snapshot");
		}
		if (response.equipmentUpdated)
		{
			parts.add("gear updated");
		}
		if (parts.isEmpty())
		{
			return "Everything up to date";
		}
		return String.join(" · ", parts);
	}

	private void reportFailure(RuneSyncPanel p, String status, String message, int tone)
	{
		final String safeMessage = message == null || message.isEmpty() ? "Unknown error" : message;
		runOnUi(() ->
		{
			RuneSyncPanel current = panel;
			if (current != null)
			{
				if (!serverWanted || !RuneSyncBridge.isRunning())
				{
					current.setSyncing(false);
					return;
				}
				current.setStatus(status, tone);
				current.setLastSync(status, safeMessage);
				current.setSyncing(false);
			}
		});
	}

	private void runOnUi(Runnable runnable)
	{
		if (SwingUtilities.isEventDispatchThread())
		{
			runnable.run();
		}
		else
		{
			SwingUtilities.invokeLater(runnable);
		}
	}

	// ------------------------------------------------------------------ data collection (client thread only)
	private CollectResult collectBundle(ManifestData currentManifest, String eventSource)
	{
		Player player = client.getLocalPlayer();
		if (player == null || client.getGameState() != GameState.LOGGED_IN || player.getName() == null)
		{
			return CollectResult.notLoggedIn();
		}
		String username = stripTags(player.getName()).trim();
		if (username.isEmpty())
		{
			return CollectResult.notLoggedIn();
		}

		JsonObject payload = new JsonObject();
		payload.addProperty("username", username);
		int ironman = safeVarbit(VARBIT_IRONMAN);
		int hardcoreMain = safeVarbit(VARBIT_HC_MAIN);
		int gimSize = safeVarbit(VARBIT_GIM_GROUPSIZE);
		payload.addProperty("accountType", ironman);
		payload.addProperty("hardcoreMain", hardcoreMain);
		if (gimSize > 0)
		{
			payload.addProperty("gimGroupSize", gimSize);
		}
		else
		{
			payload.add("gimGroupSize", JsonNull.INSTANCE);
		}
		JsonObject clan = collectClan(player);
		if (clan != null)
		{
			payload.add("clan", clan);
		}
		else
		{
			payload.add("clan", JsonNull.INSTANCE);
		}
		payload.add("groupName", JsonNull.INSTANCE);
		payload.add("skills", collectSkills());
		payload.add("quests", collectQuests(currentManifest));
		payload.add("achievementDiaryTiers", collectDiaries(currentManifest));
		payload.add("combatAchievementVarps", collectCombatAchievementVarps(currentManifest));
		collectBossRecords(payload);

		JsonObject clog = new JsonObject();
		Map<Integer, Integer> clogSnapshot = new LinkedHashMap<>();
		for (Map.Entry<Integer, Integer> entry : clogItems.entrySet())
		{
			if (entry.getValue() != null && entry.getValue() > 0)
			{
				clog.addProperty(String.valueOf(entry.getKey()), entry.getValue());
				clogSnapshot.put(entry.getKey(), entry.getValue());
			}
		}
		payload.add("items", clog);

		EquipmentData equipment = null;
		if (config.trackEquipment())
		{
			equipment = collectEquipment();
			if (equipment != null)
			{
				payload.add("equipment", equipment.items);
			}
		}

		BankData bank = null;
		if (config.trackBank())
		{
			bank = collectBank();
			if (bank != null)
			{
				payload.add("bank", bank.payload);
			}
		}

		JsonArray history = new JsonArray();
		boolean historyIncluded = false;
		if (config.importLootHistory() && !historyImported)
		{
			historyIncluded = true;
			try
			{
				String profileKey = configManager.getRSProfileKey();
				history = LootHistoryImporter.collectFromConfig(configManager, profileKey, gson, id -> itemManager.canonicalize(id));
			}
			catch (RuntimeException e)
			{
				log.debug("RuneSync: loot history import failed", e);
			}
		}
		payload.add("lootHistory", history);

		List<JsonObject> pending = pendingStore.snapshotLootEvents();
		JsonArray lootEvents = new JsonArray();
		for (JsonObject lootEvent : pending)
		{
			lootEvents.add(lootEvent);
		}
		payload.add("lootEvents", lootEvents);
		payload.addProperty("eventSource", eventSource == null || eventSource.isEmpty() ? "plugin" : eventSource.substring(0, Math.min(64, eventSource.length())));
		payload.addProperty("clientVersion", PLUGIN_VERSION);
		payload.addProperty("syncId", UUID.randomUUID().toString());

		CollectResult result = new CollectResult();
		result.username = username;
		result.payload = payload;
		result.sentLootEvents = pending;
		result.historyIncluded = historyIncluded;
		result.historyCount = history.size();
		result.clogSnapshot = clogSnapshot;
		result.pendingSent = pending.size();
		if (equipment != null)
		{
			result.equipmentIncluded = true;
			result.equipmentCount = equipment.count;
		}
		if (bank != null)
		{
			result.bankItemCount = bank.count;
		}
		return result;
	}

	private int safeVarbit(int varbitId)
	{
		try
		{
			return client.getVarbitValue(varbitId);
		}
		catch (RuntimeException e)
		{
			return 0;
		}
	}

	private JsonObject collectClan(Player player)
	{
		if (!config.includeClan())
		{
			return null;
		}
		try
		{
			ClanSettings settings = client.getClanSettings();
			if (settings == null || settings.getName() == null || settings.getName().isEmpty())
			{
				return null;
			}
			ClanMember member = settings.findMember(player.getName());
			if (member == null)
			{
				return null;
			}
			ClanRank rank = member.getRank();
			if (rank == null)
			{
				return null;
			}
			ClanTitle title = settings.titleForRank(rank);
			JsonObject clan = new JsonObject();
			clan.addProperty("name", stripTags(settings.getName()).trim());
			clan.addProperty("rank", rank.getRank());
			if (title != null)
			{
				clan.addProperty("icon", title.getId());
				clan.addProperty("title", stripTags(title.getName() == null ? "" : title.getName()).trim());
			}
			else
			{
				clan.addProperty("icon", -1);
				clan.addProperty("title", "");
			}
			return clan;
		}
		catch (RuntimeException e)
		{
			log.debug("RuneSync: could not read clan data", e);
			return null;
		}
	}

	private JsonObject collectSkills()
	{
		JsonObject skills = new JsonObject();
		for (Skill skill : Skill.values())
		{
			if (skill == Skill.OVERALL)
			{
				continue;
			}
			skills.addProperty(skill.getName(), client.getSkillExperience(skill));
		}
		return skills;
	}

	private JsonObject collectQuests(ManifestData currentManifest)
	{
		JsonObject quests = new JsonObject();
		int[] ids = currentManifest == null ? new int[0] : currentManifest.questIds;
		if (ids == null || ids.length == 0)
		{
			Quest[] all = Quest.values();
			ids = new int[all.length];
			for (int i = 0; i < all.length; i++)
			{
				ids[i] = all[i].getId();
			}
		}
		for (int questId : ids)
		{
			try
			{
				client.runScript(SCRIPT_QUEST_STATUS_GET, questId);
				int[] stack = client.getIntStack();
				if (stack == null || stack.length == 0)
				{
					continue;
				}
				int raw = stack[0];
				int state = raw == 1 ? 0 : raw == 2 ? 2 : 1;
				quests.addProperty(String.valueOf(questId), state);
			}
			catch (RuntimeException e)
			{
				log.debug("RuneSync: could not read quest {}", questId, e);
			}
		}
		return quests;
	}

	private JsonArray collectDiaries(ManifestData currentManifest)
	{
		JsonArray result = new JsonArray();
		int[][] taskCounts = new int[12][];
		for (int area = 0; area < 12; area++)
		{
			taskCounts[area] = FALLBACK_DIARY_TASKS[area];
		}
		if (currentManifest != null && !currentManifest.diaries.isEmpty())
		{
			for (ManifestData.DiaryInfo info : currentManifest.diaries)
			{
				if (info.areaId >= 0 && info.areaId < taskCounts.length)
				{
					taskCounts[info.areaId] = info.taskCounts;
				}
			}
		}
		for (int areaId = 0; areaId < 12; areaId++)
		{
			int[] counts = new int[]{0, 0, 0, 0};
			try
			{
				client.runScript(SCRIPT_DIARY_COMPLETION_INFO, areaId);
				int[] stack = client.getIntStack();
				if (stack != null)
				{
					int[] offsets = {0, 3, 6, 9};
					for (int tier = 0; tier < 4; tier++)
					{
						if (offsets[tier] < stack.length)
						{
							int max = taskCounts[areaId] != null && tier < taskCounts[areaId].length ? taskCounts[areaId][tier] : 0;
							int value = stack[offsets[tier]];
							counts[tier] = Math.max(0, max > 0 ? Math.min(max, value) : value);
						}
					}
				}
			}
			catch (RuntimeException e)
			{
				log.debug("RuneSync: could not read diary area {}", areaId, e);
			}
			for (int tier = 0; tier < 4; tier++)
			{
				JsonObject entry = new JsonObject();
				entry.addProperty("areaId", areaId);
				entry.addProperty("tierIndex", tier);
				entry.addProperty("completedCount", counts[tier]);
				result.add(entry);
			}
		}
		return result;
	}

	private JsonObject collectCombatAchievementVarps(ManifestData currentManifest)
	{
		JsonObject varps = new JsonObject();
		if (currentManifest == null || currentManifest.combatAchievementVarps == null)
		{
			return varps;
		}
		for (int varpId : currentManifest.combatAchievementVarps)
		{
			try
			{
				varps.addProperty(String.valueOf(varpId), client.getVarpValue(varpId));
			}
			catch (RuntimeException e)
			{
				log.debug("RuneSync: could not read CA varp {}", varpId, e);
			}
		}
		return varps;
	}

	private void collectBossRecords(JsonObject payload)
	{
		JsonObject killCounts = new JsonObject();
		JsonObject personalBests = new JsonObject();
		try
		{
			String profileKey = configManager.getRSProfileKey();
			if (profileKey != null && !profileKey.isEmpty())
			{
				List<String> kcKeys = configManager.getRSProfileConfigurationKeys(GROUP_KILLCOUNT, profileKey, "");
				if (kcKeys != null)
				{
					for (String key : kcKeys)
					{
						try
						{
							Integer value = configManager.getConfiguration(GROUP_KILLCOUNT, profileKey, key, Integer.class);
							if (value != null && value > 0)
							{
								killCounts.addProperty(cleanConfigKey(key, GROUP_KILLCOUNT), value);
							}
						}
						catch (RuntimeException ignored)
						{
							// skip unreadable entry
						}
					}
				}
				List<String> pbKeys = configManager.getRSProfileConfigurationKeys(GROUP_PERSONALBEST, profileKey, "");
				if (pbKeys != null)
				{
					for (String key : pbKeys)
					{
						try
						{
							Double value = configManager.getConfiguration(GROUP_PERSONALBEST, profileKey, key, Double.class);
							if (value != null && value > 0)
							{
								personalBests.addProperty(cleanConfigKey(key, GROUP_PERSONALBEST), value);
							}
						}
						catch (RuntimeException ignored)
						{
							// skip unreadable entry
						}
					}
				}
			}
		}
		catch (RuntimeException e)
		{
			log.debug("RuneSync: could not read boss records", e);
		}
		payload.add("killCounts", killCounts);
		payload.add("personalBests", personalBests);
	}

	private static String cleanConfigKey(String key, String group)
	{
		String cleaned = key == null ? "" : key.trim().toLowerCase(Locale.ROOT);
		String prefix = group + ".";
		if (cleaned.startsWith(prefix))
		{
			cleaned = cleaned.substring(prefix.length());
		}
		return cleaned;
	}

	private EquipmentData collectEquipment()
	{
		ItemContainer container = client.getItemContainer(InventoryID.EQUIPMENT);
		if (container == null)
		{
			return null;
		}
		Item[] items = container.getItems();
		JsonArray array = new JsonArray();
		StringBuilder fingerprint = new StringBuilder();
		int count = 0;
		if (items != null)
		{
			for (int i = 0; i < EQUIPMENT_INDEXES.length; i++)
			{
				int index = EQUIPMENT_INDEXES[i];
				if (index >= items.length)
				{
					continue;
				}
				Item item = items[index];
				if (item == null || item.getId() <= 0 || item.getQuantity() <= 0)
				{
					continue;
				}
				int id = item.getId();
				int canonical = itemManager.canonicalize(id);
				if (canonical > 0)
				{
					id = canonical;
				}
				JsonObject entry = new JsonObject();
				entry.addProperty("slot", EQUIPMENT_KEYS[i]);
				entry.addProperty("itemId", id);
				try
				{
					ItemComposition composition = itemManager.getItemComposition(id);
					if (composition != null)
					{
						String name = stripTags(composition.getName() == null ? "" : composition.getName()).trim();
						if (!name.isEmpty())
						{
							entry.addProperty("name", name);
						}
						entry.addProperty("unitValue", Math.min(1_000_000_000_000L, Math.max(0L, itemManager.getItemPrice(id))));
						entry.addProperty("alch", alchValue(id, composition));
					}
				}
				catch (RuntimeException e)
				{
					log.debug("RuneSync: equipment metadata failed for {}", id, e);
				}
				array.add(entry);
				fingerprint.append(EQUIPMENT_KEYS[i]).append(':').append(id).append(';');
				count++;
			}
		}
		EquipmentData data = new EquipmentData();
		data.items = array;
		data.count = count;
		data.fingerprint = fingerprint.toString();
		return data;
	}

	private BankData collectBank()
	{
		try
		{
			ItemContainer container = client.getItemContainer(InventoryID.BANK);
			if (container == null)
			{
				return null;
			}
			Item[] items = container.getItems();
			if (items == null || items.length == 0)
			{
				return null;
			}
			Map<Integer, Integer> merged = new LinkedHashMap<>();
			for (Item item : items)
			{
				if (item == null)
				{
					continue;
				}
				int id = item.getId();
				int quantity = item.getQuantity();
				if (id <= 0 || quantity <= 0 || id == ITEM_BANK_FILLER)
				{
					continue;
				}
				int canonical = itemManager.canonicalize(id);
				if (canonical <= 0)
				{
					canonical = id;
				}
				merged.merge(canonical, quantity, (a, b) -> (int) Math.min(1_000_000_000L, (long) a + (long) b));
			}
			if (merged.isEmpty())
			{
				return null;
			}
			JsonArray array = new JsonArray();
			StringBuilder fingerprint = new StringBuilder();
			for (Map.Entry<Integer, Integer> entry : merged.entrySet())
			{
				JsonObject object = itemJson(entry.getKey(), entry.getValue());
				array.add(object);
				fingerprint.append(entry.getKey()).append(':').append(entry.getValue()).append(';');
			}
			JsonObject bank = new JsonObject();
			bank.add("items", array);
			bank.addProperty("capturedAt", Instant.now().toString());
			BankData data = new BankData();
			data.payload = bank;
			data.count = merged.size();
			data.fingerprint = fingerprint.toString();
			return data;
		}
		catch (RuntimeException e)
		{
			log.debug("RuneSync: bank capture failed", e);
			return null;
		}
	}

	private boolean isLoggedIn()
	{
		return client.getGameState() == GameState.LOGGED_IN && client.getLocalPlayer() != null;
	}

	private static String stripTags(String input)
	{
		if (input == null)
		{
			return "";
		}
		try
		{
			String cleaned = Text.removeTags(input);
			return cleaned == null ? "" : cleaned;
		}
		catch (RuntimeException e)
		{
			return input.replaceAll("<[^>]+>", "");
		}
	}

	private static BufferedImage icon()
	{
		BufferedImage image = new BufferedImage(24, 24, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = image.createGraphics();
		try
		{
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.setColor(new Color(0x1E1E1E));
			g.fillRoundRect(1, 1, 22, 22, 7, 7);
			g.setColor(new Color(0xFF981F));
			g.setStroke(new BasicStroke(2f));
			g.drawOval(4, 4, 16, 16);
			g.setColor(new Color(0xFFD36B));
			g.fillOval(10, 10, 4, 4);
			g.setColor(new Color(0xFF981F));
			g.drawLine(12, 2, 12, 6);
			g.drawLine(12, 18, 12, 22);
			g.drawLine(2, 12, 6, 12);
			g.drawLine(18, 12, 22, 12);
		}
		finally
		{
			g.dispose();
		}
		return image;
	}

	// ------------------------------------------------------------------ small holders
	private static final class CollectResult
	{
		boolean notLoggedIn;
		String username;
		JsonObject payload;
		List<JsonObject> sentLootEvents = new ArrayList<>();
		Map<Integer, Integer> clogSnapshot = new LinkedHashMap<>();
		boolean historyIncluded;
		int historyCount;
		boolean equipmentIncluded;
		int equipmentCount;
		int bankItemCount;
		int pendingSent;

		static CollectResult notLoggedIn()
		{
			CollectResult result = new CollectResult();
			result.notLoggedIn = true;
			return result;
		}
	}

	private static final class EquipmentData
	{
		JsonArray items;
		int count;
		String fingerprint;
	}

	private static final class BankData
	{
		JsonObject payload;
		int count;
		String fingerprint;
	}
}
