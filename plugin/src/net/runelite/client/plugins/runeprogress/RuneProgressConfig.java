package net.runelite.client.plugins.runeprogress;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Range;

@ConfigGroup(RuneProgressConfig.GROUP)
public interface RuneProgressConfig extends Config
{
	String GROUP = "runeprogress";

	@ConfigSection(
		name = "Connection",
		description = "Where the local RuneProgress server is running",
		position = 0
	)
	String connectionSection = "connection";

	@ConfigItem(
		keyName = "endpoint",
		name = "Endpoint URL",
		description = "Base URL of the local RuneProgress server. Copy it from the site's Sync Setup panel.",
		section = connectionSection,
		position = 0
	)
	default String endpoint()
	{
		return "http://127.0.0.1:8765";
	}

	@ConfigItem(
		keyName = "syncKey",
		name = "Sync key",
		description = "Private key from the Sync Setup panel (or data/config.json). Proves syncs come from your plugin.",
		section = connectionSection,
		position = 1,
		secret = true
	)
	default String syncKey()
	{
		return "";
	}

	@ConfigSection(
		name = "Sync",
		description = "When and what to sync",
		position = 1
	)
	String syncSection = "sync";

	@ConfigItem(
		keyName = "autoSync",
		name = "Auto sync",
		description = "Sync automatically after login, on milestones, on loot/bank changes and on a timer.",
		section = syncSection,
		position = 0
	)
	default boolean autoSync()
	{
		return true;
	}

	@ConfigItem(
		keyName = "autoSyncMinutes",
		name = "Auto sync interval",
		description = "Minutes between automatic background syncs while logged in.",
		section = syncSection,
		position = 1
	)
	@Range(min = 5, max = 120)
	default int autoSyncMinutes()
	{
		return 15;
	}

	@ConfigSection(
		name = "Tracking",
		description = "Choose which data is collected",
		position = 2
	)
	String trackingSection = "tracking";

	@ConfigItem(
		keyName = "trackLoot",
		name = "Track all loot drops",
		description = "Record every Loot Tracker drop event with item values, grouped by monster or event.",
		section = trackingSection,
		position = 0
	)
	default boolean trackLoot()
	{
		return true;
	}

	@ConfigItem(
		keyName = "importLootHistory",
		name = "Import RuneLite loot history",
		description = "Import the aggregate loot history RuneLite's Loot Tracker already saved for this profile.",
		section = trackingSection,
		position = 1
	)
	default boolean importLootHistory()
	{
		return true;
	}

	@ConfigItem(
		keyName = "trackBank",
		name = "Track bank & value",
		description = "Capture your bank contents whenever the bank is opened or changed and value it with GE prices.",
		section = trackingSection,
		position = 2
	)
	default boolean trackBank()
	{
		return true;
	}

	@ConfigItem(
		keyName = "trackEquipment",
		name = "Track worn equipment",
		description = "Include worn equipment in each sync so your profile can show a paper-doll gear view.",
		section = trackingSection,
		position = 3
	)
	default boolean trackEquipment()
	{
		return true;
	}

	@ConfigItem(
		keyName = "includeClan",
		name = "Include clan",
		description = "Show your clan name and rank on your profile.",
		section = trackingSection,
		position = 4
	)
	default boolean includeClan()
	{
		return true;
	}
}
