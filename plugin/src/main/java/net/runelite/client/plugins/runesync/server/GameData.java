package net.runelite.client.plugins.runesync.server;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Game-data definitions loaded from web/data/game.json (bundled in the plugin jar). */
public final class GameData
{
	public static final Set<Integer> GIM_ACCOUNT_TYPE_IDS = Set.of(4, 5, 6);
	public static final int GIM_MAX_GROUP_SIZE = 5;
	public static final int CA_TASK_EVENTS_MAX_PER_UPDATE = 20;

	public final JsonNode raw;
	public final List<String> skills = new ArrayList<>();
	public final List<JsonNode> quests = new ArrayList<>();
	public final Map<Integer, JsonNode> questsById = new HashMap<>();
	public final List<JsonNode> diaries = new ArrayList<>();
	public final Map<Integer, JsonNode> diariesById = new HashMap<>();
	public final List<String> diaryTierNames = new ArrayList<>();
	public final List<JsonNode> caTiers = new ArrayList<>();
	public final List<Integer> caVarps = new ArrayList<>();
	public final List<JsonNode> caTasks = new ArrayList<>();
	public final Map<Integer, JsonNode> caTasksByIndex = new HashMap<>();
	public final List<JsonNode> clogTabs = new ArrayList<>();
	public final Map<Integer, String> clogItems = new LinkedHashMap<>();
	public final Map<String, Integer> itemLookup = new TreeMap<>();
	public final List<JsonNode> accountTypes = new ArrayList<>();

	public GameData(JsonNode raw)
	{
		this.raw = raw;
		for (JsonNode s : raw.path("skills"))
		{
			skills.add(s.asText());
		}
		for (JsonNode q : raw.path("quests"))
		{
			quests.add(q);
			questsById.put(q.path("id").asInt(), q);
		}
		for (JsonNode d : raw.path("diaries"))
		{
			diaries.add(d);
			diariesById.put(d.path("id").asInt(), d);
		}
		for (JsonNode n : raw.path("diaryTierNames"))
		{
			diaryTierNames.add(n.asText());
		}
		for (JsonNode t : raw.path("caTiers"))
		{
			caTiers.add(t);
		}
		for (JsonNode v : raw.path("caVarps"))
		{
			caVarps.add(v.asInt());
		}
		for (JsonNode t : raw.path("caTasks"))
		{
			caTasks.add(t);
			caTasksByIndex.put(t.path("index").asInt(), t);
		}
		for (JsonNode tab : raw.path("clogTabs"))
		{
			clogTabs.add(tab);
		}
		raw.path("clogItems").fields().forEachRemaining(e ->
		{
			try
			{
				clogItems.put(Integer.parseInt(e.getKey()), e.getValue().asText());
			}
			catch (NumberFormatException ignored)
			{
			}
		});
		Map<String, Integer> byName = new HashMap<>();
		Set<String> duplicate = new HashSet<>();
		for (Map.Entry<Integer, String> e : clogItems.entrySet())
		{
			String key = e.getValue().trim().toLowerCase();
			if (duplicate.contains(key))
			{
				continue;
			}
			if (byName.containsKey(key))
			{
				byName.remove(key);
				duplicate.add(key);
			}
			else
			{
				byName.put(key, e.getKey());
			}
		}
		for (Map.Entry<String, Integer> e : byName.entrySet())
		{
			itemLookup.put(e.getKey(), e.getValue());
		}
		for (JsonNode a : raw.path("accountTypes"))
		{
			accountTypes.add(a);
		}
	}

	public static GameData loadBundled()
	{
		try (InputStream in = Resources.open("runesync/web/data/game.json"))
		{
			if (in == null)
			{
				throw new IllegalStateException("Bundled game data is missing");
			}
			return new GameData(J.M.readTree(in));
		}
		catch (Exception e)
		{
			throw new IllegalStateException("Could not load bundled game data", e);
		}
	}

	// ------------------------------------------------------------------ account
	public Map<String, Object> accountType(int id)
	{
		for (JsonNode entry : accountTypes)
		{
			if (entry.path("id").asInt() == id)
			{
				Map<String, Object> out = new LinkedHashMap<>();
				out.put("id", entry.path("id").asInt());
				out.put("key", entry.path("key").asText());
				out.put("name", entry.path("name").asText());
				return out;
			}
		}
		return J.map("id", 0, "key", "normal", "name", "Normal");
	}

	public static int resolveAccountType(int ironmanVarbit, int hardcoreMain)
	{
		if (ironmanVarbit == 0 && hardcoreMain == 1)
		{
			return 7;
		}
		return ironmanVarbit >= 0 && ironmanVarbit <= 7 ? ironmanVarbit : 0;
	}

	// ------------------------------------------------------------ quests/diaries
	public Integer diaryTasks(int areaId, int tierIndex)
	{
		JsonNode diary = diariesById.get(areaId);
		if (diary == null)
		{
			return null;
		}
		JsonNode tiers = diary.path("tiers");
		if (tierIndex < 0 || tierIndex >= tiers.size())
		{
			return null;
		}
		return tiers.get(tierIndex).asInt();
	}

	public int maxQuestPoints()
	{
		int total = 0;
		for (JsonNode q : quests)
		{
			int pts = q.path("points").asInt();
			if (pts > 0)
			{
				total += pts;
			}
		}
		return total;
	}

	// ---------------------------------------------------- combat achievements
	public boolean isCaTaskExempt(JsonNode task, int accountTypeId, Integer gimGroupSize)
	{
		JsonNode maxGroup = task.get("gimExemptMaxGroupSize");
		if (maxGroup == null || maxGroup.isNull())
		{
			return false;
		}
		if (!GIM_ACCOUNT_TYPE_IDS.contains(accountTypeId))
		{
			return false;
		}
		if (gimGroupSize == null)
		{
			return maxGroup.asInt() >= GIM_MAX_GROUP_SIZE;
		}
		if (gimGroupSize < 2 || gimGroupSize > GIM_MAX_GROUP_SIZE)
		{
			return false;
		}
		return gimGroupSize <= maxGroup.asInt();
	}

	public List<JsonNode> caTasksForAccount(int accountTypeId, Integer gimGroupSize)
	{
		List<JsonNode> out = new ArrayList<>();
		for (JsonNode t : caTasks)
		{
			if (!isCaTaskExempt(t, accountTypeId, gimGroupSize))
			{
				out.add(t);
			}
		}
		return out;
	}

	public Set<Integer> decodeCaVarps(Map<String, Long> varps)
	{
		Set<Integer> completed = new HashSet<>();
		for (int position = 0; position < caVarps.size(); position++)
		{
			int varpId = caVarps.get(position);
			Long raw = varps == null ? null : varps.get(String.valueOf(varpId));
			long value = raw == null ? 0L : raw & 0xFFFFFFFFL;
			if (value == 0L)
			{
				continue;
			}
			for (int bit = 0; bit < 32; bit++)
			{
				if ((value & (1L << bit)) != 0L)
				{
					completed.add(position * 32 + bit);
				}
			}
		}
		return completed;
	}

	public static final class CaProgress
	{
		public List<Integer> completedIndices = new ArrayList<>();
		public Set<Integer> completedSet = new HashSet<>();
		public List<Map<String, Object>> tiers = new ArrayList<>();
		public List<Map<String, Object>> thresholds = new ArrayList<>();
		public int totalPoints;
		public Integer tierReached;
	}

	public CaProgress caProgress(Map<String, Long> varps, int accountTypeId, Integer gimGroupSize)
	{
		CaProgress progress = new CaProgress();
		List<JsonNode> tasks = caTasksForAccount(accountTypeId, gimGroupSize);
		Set<Integer> completedAll = decodeCaVarps(varps);
		progress.completedSet = completedAll;

		Map<Integer, Integer> pointsByTier = new LinkedHashMap<>();
		Map<Integer, Integer> countsByTier = new LinkedHashMap<>();
		Map<Integer, Integer> totalsByTier = new LinkedHashMap<>();
		for (JsonNode tier : caTiers)
		{
			int id = tier.path("id").asInt();
			pointsByTier.put(id, 0);
			countsByTier.put(id, 0);
			totalsByTier.put(id, 0);
		}
		for (JsonNode task : tasks)
		{
			int tierId = task.path("tierId").asInt();
			totalsByTier.merge(tierId, 1, Integer::sum);
		}
		int totalPoints = 0;
		for (JsonNode task : tasks)
		{
			int index = task.path("index").asInt();
			if (!completedAll.contains(index))
			{
				continue;
			}
			progress.completedIndices.add(index);
			int tierId = task.path("tierId").asInt();
			countsByTier.merge(tierId, 1, Integer::sum);
			pointsByTier.merge(tierId, tierId, Integer::sum);
			totalPoints += tierId;
		}
		Collections.sort(progress.completedIndices);
		int cumulative = 0;
		Integer tierReached = null;
		for (JsonNode tier : caTiers)
		{
			int id = tier.path("id").asInt();
			cumulative += totalsByTier.getOrDefault(id, 0) * id;
			progress.thresholds.add(J.map("id", id, "points", cumulative));
			if (totalPoints >= cumulative)
			{
				tierReached = id;
			}
			progress.tiers.add(J.map(
				"id", id,
				"name", tier.path("name").asText(),
				"completedCount", countsByTier.getOrDefault(id, 0),
				"tasksCount", totalsByTier.getOrDefault(id, 0)));
		}
		progress.totalPoints = totalPoints;
		progress.tierReached = tierReached;
		return progress;
	}

	// --------------------------------------------------------- collection log
	public String clogItemName(int itemId)
	{
		String name = clogItems.get(itemId);
		return name != null ? name : "Item #" + itemId;
	}

	public Map<String, Object> manifest(String version)
	{
		List<Map<String, Object>> diariesOut = new ArrayList<>();
		for (JsonNode diary : diaries)
		{
			List<Integer> counts = new ArrayList<>();
			for (JsonNode n : diary.path("tiers"))
			{
				counts.add(n.asInt());
			}
			diariesOut.add(J.map("areaId", diary.path("id").asInt(), "name", diary.path("name").asText(), "taskCounts", counts));
		}
		List<Integer> questIds = new ArrayList<>();
		for (JsonNode q : quests)
		{
			questIds.add(q.path("id").asInt());
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("version", version);
		out.put("schemaVersion", 1);
		out.put("skills", skills);
		out.put("questIds", questIds);
		out.put("combatAchievementVarps", caVarps);
		out.put("diaries", diariesOut);
		out.put("valuableDropThreshold", 1_000_000);
		out.put("itemLookup", itemLookup);
		return out;
	}

	public static final List<String> KNOWN_ACTIVITY_TYPES = List.of(
		"level_up", "xp_milestone", "new_item_obtained", "achievement_diary_tier_completed",
		"combat_achievement_tier_reached", "combat_achievement_tier_completed",
		"combat_achievement_task_completed", "quest_completed", "maxed", "valuable_drop");
}
