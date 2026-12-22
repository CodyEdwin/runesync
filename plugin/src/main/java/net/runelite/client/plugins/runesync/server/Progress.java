package net.runelite.client.plugins.runesync.server;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Progress-diff logic: turn a sync snapshot into activity-feed events. */
public final class Progress
{
	private static final int[] LEVEL_UP_MILESTONES = {10, 20, 30, 40, 50, 60, 70, 80, 90, 95, 99};
	private static final int[] XP_MILESTONES;
	private static final Set<Integer> IGNORED_QUEST_IDS = Set.of(9643);
	private static final int LATE_CLOG_INIT_MIN_CURRENT = 10;
	private static final int LATE_CLOG_INIT_MAX_NEW = 10;

	static
	{
		int count = (Xp.MAX_SKILL_XP - 15_000_000) / 5_000_000 + 1;
		XP_MILESTONES = new int[count];
		for (int i = 0; i < count; i++)
		{
			XP_MILESTONES[i] = 15_000_000 + i * 5_000_000;
		}
	}

	private Progress()
	{
	}

	private static Map<String, Object> event(String type, Map<String, Object> data)
	{
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("type", type);
		out.put("data", data);
		return out;
	}

	private static Integer highestCrossed(int[] milestones, long oldValue, long newValue)
	{
		if (newValue <= oldValue)
		{
			return null;
		}
		Integer best = null;
		for (int m : milestones)
		{
			if (m > oldValue && m <= newValue)
			{
				best = m;
			}
		}
		return best;
	}

	/**
	 * @param oldState null for a brand-new profile (everything is baseline), otherwise an object
	 *                 with skills, quests, diaries, caVarps, accountType and gimGroupSize.
	 */
	public static List<Map<String, Object>> deriveActivities(JsonNode oldState, Payload payload, Map<Integer, Integer> oldItems, GameData game)
	{
		List<Map<String, Object>> events = new ArrayList<>();
		if (oldState == null)
		{
			return events;
		}
		JsonNode oldSkills = oldState.path("skills");

		// --- skills: level-up milestones and XP milestones ------------------
		for (String skill : game.skills)
		{
			long oldXp = oldSkills.path(skill).asLong(0);
			long newXp = payload.skills.getOrDefault(skill, 0);
			if (newXp <= oldXp)
			{
				continue;
			}
			int oldLevel = Xp.levelFromXp(oldXp);
			int newLevel = Xp.levelFromXp(newXp);
			Integer milestone = highestCrossed(LEVEL_UP_MILESTONES, oldLevel, newLevel);
			if (milestone != null)
			{
				events.add(event("level_up", J.map("name", skill, "level", milestone)));
			}
			Integer xpMilestone = highestCrossed(XP_MILESTONES, oldXp, newXp);
			if (xpMilestone != null)
			{
				events.add(event("xp_milestone", J.map("name", skill, "xp", xpMilestone)));
			}
		}

		// --- quests ----------------------------------------------------------
		JsonNode oldQuests = oldState.path("quests");
		List<Map.Entry<String, Integer>> questEntries = new ArrayList<>(payload.quests.entrySet());
		questEntries.sort((a, b) -> Integer.compare(Integer.parseInt(a.getKey()), Integer.parseInt(b.getKey())));
		for (Map.Entry<String, Integer> q : questEntries)
		{
			int questId = Integer.parseInt(q.getKey());
			if (!game.questsById.containsKey(questId) || IGNORED_QUEST_IDS.contains(questId))
			{
				continue;
			}
			int oldRaw = oldQuests.has(String.valueOf(questId)) ? oldQuests.get(String.valueOf(questId)).asInt(0) : oldQuests.path(String.valueOf(questId)).asInt(0);
			if (oldRaw != 2 && q.getValue() == 2)
			{
				events.add(event("quest_completed", J.map("questId", questId)));
			}
		}

		// --- achievement diary tiers ----------------------------------------
		Map<String, Integer> oldDiaries = new HashMap<>();
		for (JsonNode entry : oldState.path("diaries"))
		{
			oldDiaries.put(entry.path("areaId").asInt() + ":" + entry.path("tierIndex").asInt(), entry.path("completedCount").asInt(0));
		}
		for (Map<String, Object> entry : payload.diaries)
		{
			int areaId = J.integer(entry, "areaId", 0);
			int tier = J.integer(entry, "tierIndex", 0);
			Integer total = game.diaryTasks(areaId, tier);
			if (total == null || total <= 0)
			{
				continue;
			}
			int was = oldDiaries.getOrDefault(areaId + ":" + tier, 0);
			int now = J.integer(entry, "completedCount", 0);
			if (was < total && now >= total)
			{
				events.add(event("achievement_diary_tier_completed", J.map("areaId", areaId, "tier", tier)));
			}
		}

		// --- combat achievements ---------------------------------------------
		Map<String, Long> oldVarps = new LinkedHashMap<>();
		JsonNode oldCa = oldState.path("caVarps");
		oldCa.fields().forEachRemaining(e -> oldVarps.put(e.getKey(), e.getValue().asLong(0)));
		int oldAccountType = oldState.has("accountType") && !oldState.get("accountType").isNull() ? oldState.get("accountType").asInt(payload.accountType) : payload.accountType;
		Integer oldGim = oldState.has("gimGroupSize") && !oldState.get("gimGroupSize").isNull() ? oldState.get("gimGroupSize").asInt() : null;
		GameData.CaProgress oldProgress = game.caProgress(oldVarps, oldAccountType, oldGim);
		GameData.CaProgress newProgress = game.caProgress(payload.caVarps, payload.accountType, payload.gimGroupSize);
		TreeSet<Integer> newly = new TreeSet<>();
		for (int index : newProgress.completedSet)
		{
			if (!oldProgress.completedSet.contains(index) && game.caTasksByIndex.containsKey(index))
			{
				newly.add(index);
			}
		}
		if (!newly.isEmpty() && newly.size() <= GameData.CA_TASK_EVENTS_MAX_PER_UPDATE)
		{
			for (int index : newly)
			{
				events.add(event("combat_achievement_task_completed", J.map("taskIndex", index)));
			}
		}
		Integer oldTier = oldProgress.tierReached;
		Integer newTier = newProgress.tierReached;
		if (newTier != null && !newTier.equals(oldTier) && newProgress.totalPoints > oldProgress.totalPoints)
		{
			events.add(event("combat_achievement_tier_reached", J.map("tierId", newTier)));
		}

		// --- collection log --------------------------------------------------
		Set<Integer> existingItems = new HashSet<>();
		for (Map.Entry<Integer, Integer> e : oldItems.entrySet())
		{
			if (e.getValue() != null && e.getValue() > 0)
			{
				existingItems.add(e.getKey());
			}
		}
		TreeSet<Integer> newItemIds = new TreeSet<>();
		for (Integer itemId : payload.items.keySet())
		{
			if (!existingItems.contains(itemId))
			{
				newItemIds.add(itemId);
			}
		}
		boolean lateClogInit = existingItems.size() < LATE_CLOG_INIT_MIN_CURRENT && newItemIds.size() > LATE_CLOG_INIT_MAX_NEW;
		if (!lateClogInit)
		{
			for (int itemId : newItemIds)
			{
				events.add(event("new_item_obtained", J.map("itemId", itemId)));
			}
		}

		// --- maxed -----------------------------------------------------------
		int newTotalLevel = 0;
		int newMaxLevels = 0;
		for (String skill : game.skills)
		{
			int lvl = Xp.levelFromXp(payload.skills.getOrDefault(skill, 0));
			newTotalLevel += lvl;
			if (lvl >= Xp.MAX_SKILL_LEVEL)
			{
				newMaxLevels++;
			}
		}
		int oldMaxLevels = 0;
		for (String skill : game.skills)
		{
			if (Xp.levelFromXp(oldSkills.path(skill).asLong(0)) >= Xp.MAX_SKILL_LEVEL)
			{
				oldMaxLevels++;
			}
		}
		if (newMaxLevels > oldMaxLevels && newTotalLevel >= Xp.MAX_SKILL_LEVEL * game.skills.size())
		{
			events.add(event("maxed", new LinkedHashMap<>()));
		}

		// --- valuable drops (legacy direct path) -----------------------------
		for (Map<String, Object> drop : payload.valuableDrops)
		{
			events.add(event("valuable_drop", J.map(
				"itemId", J.integer(drop, "itemId", 0),
				"value", J.integer(drop, "value", 0),
				"quantity", J.integer(drop, "quantity", 1))));
		}
		return events;
	}
}
