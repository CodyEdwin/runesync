package net.runelite.client.plugins.runeprogress;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntUnaryOperator;
import net.runelite.client.config.ConfigManager;

/**
 * Imports RuneLite's own persisted Loot Tracker totals (config group
 * "loottracker", keys {@code drops_<TYPE>_<name>}) as aggregate history.
 */
final class LootHistoryImporter
{
	static final String GROUP = "loottracker";
	private static final int MAX_ENTRIES = 300;
	private static final int MAX_ITEMS_PER_ENTRY = 400;

	private LootHistoryImporter()
	{
	}

	static JsonArray collectFromConfig(ConfigManager configManager, String profileKey, Gson gson, IntUnaryOperator canonicalizer)
	{
		JsonArray history = new JsonArray();
		if (configManager == null || profileKey == null || profileKey.isEmpty())
		{
			return history;
		}
		List<String> keys;
		try
		{
			keys = configManager.getRSProfileConfigurationKeys(GROUP, profileKey, "");
		}
		catch (RuntimeException e)
		{
			System.err.println("RuneProgress: could not list RuneLite loot history: " + e.getMessage());
			return history;
		}
		if (keys == null)
		{
			return history;
		}
		int count = 0;
		for (String key : keys)
		{
			if (key == null || !key.contains("drops_") || count >= MAX_ENTRIES)
			{
				continue;
			}
			String json;
			try
			{
				json = configManager.getConfiguration(GROUP, profileKey, key);
			}
			catch (RuntimeException e)
			{
				continue;
			}
			if (json == null || json.isEmpty())
			{
				continue;
			}
			JsonObject entry = parseEntry(json, gson, canonicalizer);
			if (entry != null)
			{
				history.add(entry);
				count++;
			}
		}
		return history;
	}

	static JsonObject parseEntry(String json, Gson gson, IntUnaryOperator canonicalizer)
	{
		try
		{
			JsonObject raw = gson.fromJson(json, JsonObject.class);
			if (raw == null)
			{
				return null;
			}
			String source = raw.has("name") && raw.get("name").isJsonPrimitive() ? raw.get("name").getAsString().trim() : "";
			if (source.isEmpty())
			{
				return null;
			}
			String sourceType = normalizeType(raw.has("type") && raw.get("type").isJsonPrimitive() ? raw.get("type").getAsString() : "NPC");
			int kills = raw.has("kills") && raw.get("kills").isJsonPrimitive() ? Math.max(0, raw.get("kills").getAsInt()) : 0;

			Map<Integer, Integer> quantities = new LinkedHashMap<>();
			if (raw.has("drops") && raw.get("drops").isJsonArray())
			{
				JsonArray drops = raw.getAsJsonArray("drops");
				for (int i = 0; i + 1 < drops.size(); i += 2)
				{
					try
					{
						int id = drops.get(i).getAsInt();
						int qty = drops.get(i + 1).getAsInt();
						if (id <= 0 || qty <= 0)
						{
							continue;
						}
						int canonical = canonicalizer == null ? id : canonicalizer.applyAsInt(id);
						if (canonical <= 0)
						{
							canonical = id;
						}
						long merged = (long) quantities.getOrDefault(canonical, 0) + qty;
						quantities.put(canonical, (int) Math.min(1_000_000_000L, merged));
					}
					catch (RuntimeException ignored)
					{
						// skip malformed pair
					}
				}
			}
			if (kills <= 0 && quantities.isEmpty())
			{
				return null;
			}
			JsonArray items = new JsonArray();
			int index = 0;
			for (Map.Entry<Integer, Integer> item : quantities.entrySet())
			{
				if (index++ >= MAX_ITEMS_PER_ENTRY)
				{
					break;
				}
				JsonObject object = new JsonObject();
				object.addProperty("id", item.getKey());
				object.addProperty("quantity", item.getValue());
				items.add(object);
			}

			JsonObject entry = new JsonObject();
			entry.addProperty("source", source);
			entry.addProperty("sourceType", sourceType);
			entry.addProperty("kills", kills);
			entry.add("items", items);
			String first = raw.has("first") && raw.get("first").isJsonPrimitive() ? raw.get("first").getAsString() : null;
			String last = raw.has("last") && raw.get("last").isJsonPrimitive() ? raw.get("last").getAsString() : null;
			if (first != null && !first.isEmpty())
			{
				entry.addProperty("firstAt", first);
			}
			if (last != null && !last.isEmpty())
			{
				entry.addProperty("lastAt", last);
			}
			return entry;
		}
		catch (JsonParseException | IllegalStateException | NumberFormatException e)
		{
			return null;
		}
	}

	static String normalizeType(String type)
	{
		if (type == null)
		{
			return "NPC";
		}
		String upper = type.trim().toUpperCase(Locale.ROOT);
		if (upper.equals("NPC") || upper.equals("EVENT") || upper.equals("PICKPOCKET") || upper.equals("PLAYER"))
		{
			return upper;
		}
		return "UNKNOWN";
	}
}
