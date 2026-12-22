package net.runelite.client.plugins.runeprogress;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Headless contract harness: builds a plugin-shaped payload with the real
 * PendingStore + SyncClient classes and POSTs it to a running local server.
 * Arguments: endpoint syncKey stateFile [username] [sourceSuffix]
 */
public final class PluginSyncHarness
{
	public static void main(String[] args) throws Exception
	{
		if (args.length < 3)
		{
			throw new IllegalArgumentException("usage: PluginSyncHarness <endpoint> <syncKey> <stateFile> [username] [suffix]");
		}
		String endpoint = args[0];
		String key = args[1];
		File stateFile = new File(args[2]);
		String username = args.length > 3 ? args[3] : "JavaSyncTest";
		String suffix = args.length > 4 ? args[4] : "1";

		Gson gson = new Gson();
		SyncClient client = new SyncClient(gson);
		PendingStore pending = new PendingStore(stateFile, gson);
		List<JsonObject> before = pending.snapshotLootEvents();

		JsonObject event = new JsonObject();
		event.addProperty("eventId", "java-loot-" + suffix + "-" + UUID.randomUUID().toString().substring(0, 8));
		event.addProperty("source", "Vorkath");
		event.addProperty("sourceType", "NPC");
		event.addProperty("combatLevel", 732);
		event.addProperty("amount", 1);
		event.addProperty("createdAt", Instant.now().toString());
		JsonArray eventItems = new JsonArray();
		eventItems.add(item(11286, 1, "Draconic visage", 2500000, 180000));
		eventItems.add(item(536, 2, "Dragon bones", 3896, 0));
		event.add("items", eventItems);
		pending.addLootEvent(event);
		pending.save();

		JsonObject payload = new JsonObject();
		payload.addProperty("username", username);
		payload.addProperty("accountType", 0);
		payload.addProperty("clientVersion", "java-harness");
		payload.addProperty("eventSource", "java-harness");
		payload.addProperty("syncId", "java-sync-" + suffix + "-" + UUID.randomUUID().toString().substring(0, 8));
		JsonObject skills = new JsonObject();
		skills.addProperty("Attack", 500_000 + Integer.parseInt(suffix) * 1000);
		skills.addProperty("Hitpoints", 12_000);
		payload.add("skills", skills);

		JsonArray equipment = new JsonArray();
		JsonObject helm = new JsonObject();
		helm.addProperty("slot", "head");
		helm.addProperty("itemId", 26382);
		helm.addProperty("name", "Torva full helm");
		equipment.add(helm);
		payload.add("equipment", equipment);

		JsonObject bank = new JsonObject();
		JsonArray bankItems = new JsonArray();
		bankItems.add(mapItem(995, 123_456, "Coins", 1, 1));
		bankItems.add(mapItem(4151, 1, "Abyssal whip", 700_000, 72_000));
		bank.add("items", bankItems);
		bank.addProperty("capturedAt", Instant.now().toString());
		payload.add("bank", bank);

		JsonArray history = new JsonArray();
		JsonObject zulrah = new JsonObject();
		zulrah.addProperty("source", "Zulrah");
		zulrah.addProperty("sourceType", "NPC");
		zulrah.addProperty("kills", 7);
		zulrah.addProperty("firstAt", "2026-01-01T10:00:00Z");
		zulrah.addProperty("lastAt", "2026-02-01T10:00:00Z");
		JsonArray historyItems = new JsonArray();
		historyItems.add(mapItem(12932, 1, "Magic fang", 2_200_000, 72000));
		zulrah.add("items", historyItems);
		history.add(zulrah);
		payload.add("lootHistory", history);

		JsonArray lootEvents = new JsonArray();
		for (JsonObject queued : pending.snapshotLootEvents())
		{
			lootEvents.add(queued);
		}
		payload.add("lootEvents", lootEvents);
		payload.add("items", new JsonObject());

		SyncClient.SyncResponse response = client.postSync(endpoint, key, gson.toJson(payload));
		if (!response.ok)
		{
			throw new AssertionError("server did not accept the sync");
		}
		// Acknowledge only the events the server accepted; newly queued events would stay.
		pending.acknowledge(PendingStore.eventIds(pending.snapshotLootEvents()));
		pending.save();

		JsonObject summary = new JsonObject();
		summary.addProperty("username", response.username);
		summary.addProperty("newActivities", response.newActivities);
		summary.addProperty("newLootEvents", response.newLootEvents);
		summary.addProperty("bankSnapshot", response.bankSnapshot);
		summary.addProperty("equipmentUpdated", response.equipmentUpdated);
		summary.addProperty("pendingBefore", before.size());
		summary.addProperty("pendingAfter", pending.pendingCount());
		System.out.println(gson.toJson(summary));
	}

	private static JsonObject item(int id, int quantity, String name, long unitValue, int alch)
	{
		JsonObject object = new JsonObject();
		object.addProperty("id", id);
		object.addProperty("quantity", quantity);
		object.addProperty("name", name);
		object.addProperty("unitValue", unitValue);
		object.addProperty("alch", alch);
		return object;
	}

	private static JsonObject mapItem(int id, int quantity, String name, long unitValue, int alch)
	{
		JsonObject object = new JsonObject();
		object.addProperty("id", id);
		object.addProperty("quantity", quantity);
		object.addProperty("name", name);
		object.addProperty("unitValue", unitValue);
		object.addProperty("alch", alch);
		return object;
	}
}
