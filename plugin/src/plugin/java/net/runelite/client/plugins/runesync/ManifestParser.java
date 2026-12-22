package net.runelite.client.plugins.runesync;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Map;

/** Parses the /api/manifest JSON (produced in-process by the embedded RuneSync server). */
final class ManifestParser
{
	private ManifestParser()
	{
	}

	static ManifestData parse(JsonObject root)
	{
		ManifestData manifest = new ManifestData();
		if (root == null)
		{
			return manifest;
		}
		manifest.version = stringOr(root, "version", "");
		manifest.questIds = intArray(root.get("questIds"));
		manifest.combatAchievementVarps = intArray(root.get("combatAchievementVarps"));
		if (root.has("valuableDropThreshold") && root.get("valuableDropThreshold").isJsonPrimitive())
		{
			manifest.valuableDropThreshold = root.get("valuableDropThreshold").getAsInt();
		}
		JsonElement diariesElement = root.get("diaries");
		if (diariesElement != null && diariesElement.isJsonArray())
		{
			for (JsonElement element : diariesElement.getAsJsonArray())
			{
				if (!element.isJsonObject())
				{
					continue;
				}
				JsonObject object = element.getAsJsonObject();
				ManifestData.DiaryInfo diary = new ManifestData.DiaryInfo();
				diary.areaId = object.has("areaId") ? object.get("areaId").getAsInt() : -1;
				int[] counts = intArray(object.get("taskCounts"));
				diary.taskCounts = new int[]{0, 0, 0, 0};
				for (int i = 0; i < Math.min(4, counts.length); i++)
				{
					diary.taskCounts[i] = Math.max(0, counts[i]);
				}
				if (diary.areaId >= 0)
				{
					manifest.diaries.add(diary);
				}
			}
		}
		JsonElement lookupElement = root.get("itemLookup");
		if (lookupElement != null && lookupElement.isJsonObject())
		{
			for (Map.Entry<String, JsonElement> entry : lookupElement.getAsJsonObject().entrySet())
			{
				if (entry.getValue().isJsonPrimitive())
				{
					try
					{
						manifest.itemLookup.put(entry.getKey().toLowerCase(), entry.getValue().getAsInt());
					}
					catch (NumberFormatException ignored)
					{
						// skip malformed entry
					}
				}
			}
		}
		return manifest;
	}

	private static int[] intArray(JsonElement element)
	{
		if (element == null || !element.isJsonArray())
		{
			return new int[0];
		}
		JsonArray array = element.getAsJsonArray();
		int[] values = new int[array.size()];
		for (int i = 0; i < array.size(); i++)
		{
			try
			{
				values[i] = array.get(i).getAsInt();
			}
			catch (RuntimeException e)
			{
				values[i] = 0;
			}
		}
		return values;
	}

	private static String stringOr(JsonObject object, String key, String fallback)
	{
		if (object == null || !object.has(key) || !object.get(key).isJsonPrimitive())
		{
			return fallback;
		}
		return object.get(key).getAsString();
	}
}
