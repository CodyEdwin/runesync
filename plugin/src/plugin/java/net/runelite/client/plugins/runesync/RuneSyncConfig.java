package net.runelite.client.plugins.runesync;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.Range;

@ConfigGroup("runesync")
public interface RuneSyncConfig extends Config
{
	@ConfigItem(
		keyName = "port",
		name = "Website port",
		description = "Port for the built-in RuneSync website (http://127.0.0.1:<port>). Restart RuneLite after changing it.",
		position = 0
	)
	@Range(min = 1024, max = 65535)
	default int port()
	{
		return 8765;
	}

	@ConfigItem(
		keyName = "autoSync",
		name = "Auto sync",
		description = "Sync automatically after login, milestones, loot, bank changes and on a timer",
		position = 1
	)
	default boolean autoSync()
	{
		return true;
	}

	@ConfigItem(
		keyName = "autoSyncMinutes",
		name = "Auto sync interval (minutes)",
		description = "Minutes between background syncs while logged in",
		position = 2
	)
	@Range(min = 5, max = 120)
	default int autoSyncMinutes()
	{
		return 15;
	}

	@ConfigItem(
		keyName = "trackLoot",
		name = "Track all loot drops",
		description = "Capture every RuneLite Loot Tracker drop event",
		position = 3
	)
	default boolean trackLoot()
	{
		return true;
	}

	@ConfigItem(
		keyName = "importLootHistory",
		name = "Import RuneLite loot history",
		description = "Import existing aggregate history from RuneLite's Loot Tracker config",
		position = 4
	)
	default boolean importLootHistory()
	{
		return true;
	}

	@ConfigItem(
		keyName = "trackBank",
		name = "Track bank & value",
		description = "Capture your bank contents and build value history",
		position = 5
	)
	default boolean trackBank()
	{
		return true;
	}

	@ConfigItem(
		keyName = "trackEquipment",
		name = "Track worn equipment",
		description = "Capture worn gear for the paper-doll equipment view",
		position = 6
	)
	default boolean trackEquipment()
	{
		return true;
	}

	@ConfigItem(
		keyName = "includeClan",
		name = "Include clan",
		description = "Send clan name, rank and title when available",
		position = 7
	)
	default boolean includeClan()
	{
		return true;
	}
}
