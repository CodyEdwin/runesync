package net.runelite.client.plugins.runesync;

import com.google.gson.JsonObject;

/** Parsed result of a sync performed by the embedded RuneSync server. */
final class SyncResponse
{
	boolean ok;
	boolean duplicate;
	String username = "";
	int newItems;
	int newActivities;
	int newLootEvents;
	int newLootHistory;
	boolean bankSnapshot;
	boolean equipmentUpdated;

	static SyncResponse from(JsonObject root)
	{
		SyncResponse response = new SyncResponse();
		if (root == null)
		{
			return response;
		}
		response.ok = root.has("ok") && root.get("ok").getAsBoolean();
		response.duplicate = root.has("duplicate") && root.get("duplicate").getAsBoolean();
		if (root.has("username") && root.get("username").isJsonPrimitive())
		{
			response.username = root.get("username").getAsString();
		}
		if (root.has("newItems") && root.get("newItems").isJsonPrimitive())
		{
			response.newItems = root.get("newItems").getAsInt();
		}
		if (root.has("newActivities") && root.get("newActivities").isJsonArray())
		{
			response.newActivities = root.get("newActivities").getAsJsonArray().size();
		}
		if (root.has("trackers") && root.get("trackers").isJsonObject())
		{
			JsonObject trackers = root.getAsJsonObject("trackers");
			response.newLootEvents = trackers.has("lootEvents") ? trackers.get("lootEvents").getAsInt() : 0;
			response.newLootHistory = trackers.has("lootHistory") ? trackers.get("lootHistory").getAsInt() : 0;
			response.bankSnapshot = trackers.has("bankSnapshot") && trackers.get("bankSnapshot").getAsBoolean();
			response.equipmentUpdated = trackers.has("equipmentUpdated") && trackers.get("equipmentUpdated").getAsBoolean();
		}
		return response;
	}
}
