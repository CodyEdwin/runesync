package net.runelite.client.plugins.runeprogress;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * Durable queue of loot events waiting to reach the local server.
 * Events carry UUIDs so retries after a timeout can never double-count.
 */
final class PendingStore
{
	static final int MAX_PENDING_EVENTS = 2000;
	private final File file;
	private final Gson gson;
	private final List<JsonObject> lootEvents = new ArrayList<>();

	PendingStore(File file, Gson gson)
	{
		this.file = file;
		this.gson = gson;
		load();
	}

	synchronized void load()
	{
		lootEvents.clear();
		if (file == null || !file.isFile())
		{
			return;
		}
		try
		{
			String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
			JsonObject root = gson.fromJson(text, JsonObject.class);
			if (root == null || !root.has("lootEvents") || !root.get("lootEvents").isJsonArray())
			{
				return;
			}
			for (JsonElement element : root.getAsJsonArray("lootEvents"))
			{
				if (element.isJsonObject())
				{
					lootEvents.add(element.getAsJsonObject());
				}
			}
			trim();
		}
		catch (IOException | JsonParseException e)
		{
			System.err.println("RuneProgress: could not read pending queue: " + e.getMessage());
		}
	}

	synchronized void addLootEvent(JsonObject event)
	{
		if (event == null || !event.has("eventId"))
		{
			return;
		}
		lootEvents.add(event);
		trim();
	}

	synchronized List<JsonObject> snapshotLootEvents()
	{
		return new ArrayList<>(lootEvents);
	}

	synchronized int pendingCount()
	{
		return lootEvents.size();
	}

	/** Remove acknowledged events and return how many remain. */
	synchronized int acknowledge(Set<String> eventIds)
	{
		if (eventIds == null || eventIds.isEmpty())
		{
			return lootEvents.size();
		}
		Iterator<JsonObject> iterator = lootEvents.iterator();
		while (iterator.hasNext())
		{
			JsonObject event = iterator.next();
			if (event.has("eventId") && eventIds.contains(event.get("eventId").getAsString()))
			{
				iterator.remove();
			}
		}
		return lootEvents.size();
	}

	synchronized void save()
	{
		if (file == null)
		{
			return;
		}
		try
		{
			File parent = file.getParentFile();
			if (parent != null && !parent.isDirectory() && !parent.mkdirs())
			{
				System.err.println("RuneProgress: could not create state directory " + parent);
				return;
			}
			JsonObject root = new JsonObject();
			JsonArray array = new JsonArray();
			for (JsonObject event : lootEvents)
			{
				array.add(event);
			}
			root.add("lootEvents", array);
			Path target = file.toPath();
			Path temp = file.toPath().resolveSibling(file.getName() + ".tmp");
			Files.write(temp, gson.toJson(root).getBytes(StandardCharsets.UTF_8));
			try
			{
				Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			}
			catch (IOException atomicFailed)
			{
				Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
			}
		}
		catch (IOException e)
		{
			System.err.println("RuneProgress: could not save pending queue: " + e.getMessage());
		}
	}

	private void trim()
	{
		while (lootEvents.size() > MAX_PENDING_EVENTS)
		{
			lootEvents.remove(0);
		}
	}

	static Set<String> eventIds(List<JsonObject> events)
	{
		Set<String> ids = new HashSet<>();
		for (JsonObject event : events)
		{
			if (event.has("eventId") && event.get("eventId").isJsonPrimitive())
			{
				ids.add(event.get("eventId").getAsString());
			}
		}
		return ids;
	}
}
