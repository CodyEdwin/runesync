package net.runelite.client.plugins.runesync.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;

/** Business logic: profile view models, sync orchestration, hiscores and seeding. */
public final class Service
{
	public static final Set<String> KNOWN_ACTIVITY_TYPES = new HashSet<>(GameData.KNOWN_ACTIVITY_TYPES);
	public static final int RECENT_LIMIT = 12;

	private final Database db;
	private final GameData game;
	private final Prices prices;
	private final Trackers trackers;
	private final Supplier<String> clock;
	private final Object syncLock = new Object();

	public Service(Database db, GameData game, Prices prices, Trackers trackers, Supplier<String> clock)
	{
		this.db = db;
		this.game = game;
		this.prices = prices;
		this.trackers = trackers;
		this.clock = clock == null ? J::utcNow : clock;
	}

	public String now()
	{
		return clock.get();
	}

	// ---------------------------------------------------------------- profiles
	public Map<String, Object> getProfile(String username)
	{
		Map<String, Object> row = db.getProfile(username == null ? "" : username.toLowerCase());
		if (row == null)
		{
			throw ApiException.notFound("No profile found for " + username);
		}
		return buildProfile(row);
	}

	public List<Map<String, Object>> listProfiles(String query)
	{
		String needle = query == null ? "" : query.trim().toLowerCase();
		List<Map<String, Object>> summaries = new ArrayList<>();
		for (Map<String, Object> row : db.listProfiles())
		{
			if (!needle.isEmpty())
			{
				String clanName = "";
				try
				{
					Object clan = J.plain(J.parse(J.str(row, "clan_json", "null")));
					if (clan instanceof Map<?, ?> m && m.get("name") != null)
					{
						clanName = String.valueOf(m.get("name"));
					}
				}
				catch (RuntimeException ignored)
				{
				}
				String haystack = (J.str(row, "username", "") + " " + J.str(row, "group_name", "") + " " + clanName).toLowerCase();
				if (!haystack.contains(needle))
				{
					continue;
				}
			}
			summaries.add(summaryFromRow(row));
		}
		summaries.sort((a, b) ->
		{
			int c = Long.compare(J.lng(b, "totalLevel", 0), J.lng(a, "totalLevel", 0));
			if (c != 0)
			{
				return c;
			}
			c = Long.compare(J.lng(b, "totalXp", 0), J.lng(a, "totalXp", 0));
			if (c != 0)
			{
				return c;
			}
			return J.str(a, "username", "").toLowerCase().compareTo(J.str(b, "username", "").toLowerCase());
		});
		return summaries;
	}

	public List<Map<String, Object>> search(String query, int limit)
	{
		List<Map<String, Object>> all = listProfiles(query);
		int capped = Math.max(1, Math.min(limit, 25));
		return new ArrayList<>(all.subList(0, Math.min(capped, all.size())));
	}

	public Map<String, Object> getActivities(String username, int limit, String cursor, List<String> types)
	{
		Map<String, Object> row = db.getProfile(username.toLowerCase());
		if (row == null)
		{
			throw ApiException.notFound("No profile found for " + username);
		}
		if (limit < 1 || limit > 100)
		{
			throw ApiException.validation("limit must be between 1 and 100", "limit");
		}
		Long beforeId = null;
		if (cursor != null && !cursor.isEmpty())
		{
			try
			{
				beforeId = Long.parseLong(cursor.trim());
			}
			catch (NumberFormatException e)
			{
				throw ApiException.validation("cursor must be an integer activity id", "cursor");
			}
			if (beforeId <= 0)
			{
				throw ApiException.validation("cursor must be positive", "cursor");
			}
		}
		List<String> cleanTypes = null;
		if (types != null && !types.isEmpty())
		{
			cleanTypes = new ArrayList<>();
			for (String t : types)
			{
				if (t != null && !t.isEmpty())
				{
					if (!KNOWN_ACTIVITY_TYPES.contains(t))
					{
						throw ApiException.validation("Unknown activity type: " + t, "types");
					}
					cleanTypes.add(t);
				}
			}
		}
		List<Map<String, Object>> rows = db.getActivities(J.lng(row, "id", 0), limit + 1, beforeId, cleanTypes);
		boolean hasMore = rows.size() > limit;
		List<Map<String, Object>> page = new ArrayList<>(rows.subList(0, Math.min(limit, rows.size())));
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("activities", page);
		out.put("hasMore", hasMore);
		out.put("nextCursor", hasMore && !page.isEmpty() ? String.valueOf(J.lng(page.get(page.size() - 1), "id", 0)) : null);
		return out;
	}

	public List<Map<String, Object>> getSyncLog(int limit)
	{
		List<Map<String, Object>> rows = db.listSyncLog(Math.max(1, Math.min(limit, 100)));
		for (Map<String, Object> row : rows)
		{
			row.put("ok", J.lng(row, "ok", 0) != 0);
		}
		return rows;
	}

	// ---------------------------------------------------------------- hiscores
	public Map<String, Object> getHiscores(String username)
	{
		Map<String, Object> target = getProfile(username);
		List<Map<String, Object>> profiles = new ArrayList<>();
		for (Map<String, Object> row : db.listProfiles())
		{
			profiles.add(buildProfile(row));
		}
		int count = profiles.size();
		@SuppressWarnings("unchecked")
		List<Map<String, Object>> targetSkills = (List<Map<String, Object>>) target.get("skills");
		List<Map<String, Object>> skillRanks = new ArrayList<>();
		for (Map<String, Object> skill : targetSkills)
		{
			String name = J.str(skill, "name", "");
			long xp = J.lng(skill, "xp", 0);
			long level = J.lng(skill, "level", 0);
			int rank = 1;
			for (Map<String, Object> profile : profiles)
			{
				@SuppressWarnings("unchecked")
				List<Map<String, Object>> skills = (List<Map<String, Object>>) profile.get("skills");
				for (Map<String, Object> s : skills)
				{
					if (name.equals(J.str(s, "name", "")))
					{
						if (J.lng(s, "xp", 0) > xp)
						{
							rank++;
						}
						break;
					}
				}
			}
			skillRanks.add(J.map("name", name, "xp", xp, "level", level, "rank", rank, "of", count));
		}
		@SuppressWarnings("unchecked")
		Map<String, Object> targetSummary = (Map<String, Object>) target.get("summary");
		List<Long> totalLevels = new ArrayList<>();
		List<Long> totalXps = new ArrayList<>();
		List<Long> combatLevels = new ArrayList<>();
		long topTotalLevel = 0;
		for (Map<String, Object> profile : profiles)
		{
			@SuppressWarnings("unchecked")
			Map<String, Object> s = (Map<String, Object>) profile.get("summary");
			long tl = J.lng(s, "totalLevel", 0);
			totalLevels.add(tl);
			topTotalLevel = Math.max(topTotalLevel, tl);
			totalXps.add(J.lng(s, "totalXp", 0));
			combatLevels.add(J.lng(s, "combatLevel", 0));
		}
		long myTotalXp = J.lng(targetSummary, "totalXp", 0);
		long myCombat = J.lng(targetSummary, "combatLevel", 0);
		long myTotalLevel = J.lng(targetSummary, "totalLevel", 0);
		int xpRank = 1;
		int combatRank = 1;
		int levelRank = 1;
		for (long v : totalXps)
		{
			if (v > myTotalXp)
			{
				xpRank++;
			}
		}
		for (long v : combatLevels)
		{
			if (v > myCombat)
			{
				combatRank++;
			}
		}
		for (long v : totalLevels)
		{
			if (v > myTotalLevel)
			{
				levelRank++;
			}
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("username", target.get("username"));
		out.put("accountType", target.get("accountType"));
		out.put("skills", skillRanks);
		out.put("overall", J.map("totalLevel", myTotalLevel, "totalXp", myTotalXp, "rank", xpRank, "of", count));
		out.put("combat", J.map("level", myCombat, "rank", combatRank, "of", count));
		out.put("topTotalLevel", topTotalLevel);
		return out;
	}

	// ------------------------------------------------------------------ syncing
	@SuppressWarnings("unchecked")
	public Map<String, Object> sync(Payload payload)
	{
		Instant started = Instant.now();
		synchronized (syncLock)
		{
			if (payload.syncId != null)
			{
				Map<String, Object> previous = db.getSyncById(payload.syncId);
				if (previous != null && J.str(previous, "result_json") != null)
				{
					try
					{
						Object parsed = J.plain(J.parse(J.str(previous, "result_json")));
						if (parsed instanceof Map<?, ?> m)
						{
							Map<String, Object> result = new LinkedHashMap<>((Map<String, Object>) m);
							result.put("duplicate", true);
							return result;
						}
					}
					catch (RuntimeException ignored)
					{
					}
				}
			}
			Map<String, Object> oldRow = db.getProfile(payload.usernameKey);
			List<Map<String, Object>> oldItemsList = oldRow != null ? db.getItems(J.lng(oldRow, "id", 0)) : List.of();
			Map<Integer, Integer> oldItemMap = new LinkedHashMap<>();
			for (Map<String, Object> item : oldItemsList)
			{
				oldItemMap.put((int) J.lng(item, "item_id", 0), (int) J.lng(item, "quantity", 0));
			}
			ObjectNode oldState = null;
			if (oldRow != null)
			{
				oldState = J.obj();
				oldState.set("skills", parseOrEmptyObject(J.str(oldRow, "skills_json", "{}")));
				oldState.set("quests", parseOrEmptyObject(J.str(oldRow, "quests_json", "{}")));
				oldState.set("diaries", parseOrEmptyArray(J.str(oldRow, "diaries_json", "[]")));
				oldState.set("caVarps", parseOrEmptyObject(J.str(oldRow, "ca_varps_json", "{}")));
				oldState.put("accountType", J.lng(oldRow, "account_type", 0));
				if (oldRow.get("gim_group_size") == null)
				{
					oldState.putNull("gimGroupSize");
				}
				else
				{
					oldState.put("gimGroupSize", J.lng(oldRow, "gim_group_size", 0));
				}
			}

			List<Map<String, Object>> activities = new ArrayList<>(Progress.deriveActivities(oldState, payload, oldItemMap, game));
			String now = clock.get();
			int itemIdsAdded = 0;
			for (Integer itemId : payload.items.keySet())
			{
				Integer oldQty = oldItemMap.get(itemId);
				if (oldQty == null || oldQty <= 0)
				{
					itemIdsAdded++;
				}
			}
			Trackers.PreparedTrackers prepared = trackers.prepareForSync(oldRow != null ? J.lng(oldRow, "id", 0) : null, payload, now);
			if (oldState != null && prices != null)
			{
				// Valuable drops are derived from newly accepted live loot events only.
				for (Map<String, Object> lootEvent : prepared.lootEvents)
				{
					for (Map<String, Object> item : Trackers.normalizeItems(lootEvent.get("items")))
					{
						int itemId = J.integer(item, "id", 0);
						long unitValue = prices.price(itemId, J.lng(item, "unitValue", 0));
						if (unitValue >= 1_000_000L)
						{
							Map<String, Object> event = new LinkedHashMap<>();
							event.put("type", "valuable_drop");
							event.put("data", J.map("itemId", itemId, "value", unitValue, "quantity", J.lng(item, "quantity", 1)));
							activities.add(event);
						}
					}
				}
			}
			long durationMs = Duration.between(started, Instant.now()).toMillis();

			Database.CommitRequest req = new Database.CommitRequest();
			req.existingProfileId = oldRow != null ? J.lng(oldRow, "id", 0) : null;
			req.username = payload.username;
			req.usernameKey = payload.usernameKey;
			req.accountType = payload.accountType;
			req.clan = payload.clan;
			req.groupName = payload.groupName;
			req.gimGroupSize = payload.gimGroupSize;
			req.skills = payload.skills;
			req.quests = payload.quests;
			req.diaries = payload.diaries;
			req.caVarps = payload.caVarps;
			req.killCounts = payload.killCounts;
			req.personalBests = payload.personalBests;
			req.itemUpserts = payload.items;
			req.activities = activities;
			Map<String, Object> syncEntry = new LinkedHashMap<>();
			syncEntry.put("event_source", payload.eventSource);
			syncEntry.put("client_version", payload.clientVersion);
			syncEntry.put("sync_id", payload.syncId);
			syncEntry.put("items_received", payload.items.size());
			syncEntry.put("items_added", itemIdsAdded);
			syncEntry.put("activities_count", activities.size());
			syncEntry.put("duration_ms", (int) durationMs);
			syncEntry.put("ok", true);
			req.syncEntry = syncEntry;
			req.now = now;
			req.source = "plugin";
			req.createdAt = oldRow != null ? J.str(oldRow, "created_at") : null;
			req.updatedAt = now;
			req.lastSyncAt = now;
			req.equipmentSet = prepared.equipmentSet;
			req.equipmentJson = prepared.equipmentJson;
			req.lootEvents = prepared.lootEvents;
			req.lootHistory = prepared.lootHistory;
			req.bankSnapshot = prepared.bankSnapshot;
			req.xpSnapshot = prepared.xpSnapshot;

			Database.CommitResult committed = db.commitSync(req);
			Map<String, Object> updatedRow = db.getProfileById(committed.profileId);
			Map<String, Object> profile = buildProfile(updatedRow);
			List<Map<String, Object>> newActivities = new ArrayList<>();
			for (int i = 0; i < activities.size(); i++)
			{
				Map<String, Object> act = new LinkedHashMap<>(activities.get(i));
				act.put("id", i < committed.activityIds.size() ? committed.activityIds.get(i) : null);
				act.put("createdAt", now);
				newActivities.add(act);
			}
			Map<String, Object> trackersOut = new LinkedHashMap<>();
			trackersOut.put("lootEvents", prepared.lootEvents.size());
			trackersOut.put("lootHistory", prepared.lootHistory.size());
			trackersOut.put("bankSnapshot", prepared.bankSnapshot != null);
			trackersOut.put("equipmentUpdated", prepared.equipmentSet);
			trackersOut.put("xpSnapshot", prepared.xpSnapshot != null);

			Map<String, Object> result = new LinkedHashMap<>();
			result.put("ok", true);
			result.put("duplicate", false);
			result.put("username", payload.username);
			result.put("profileUrl", "/" + URLEncoder.encode(payload.username, StandardCharsets.UTF_8).replace("+", "%20"));
			result.put("updatedAt", now);
			result.put("summary", profile.get("summary"));
			result.put("newActivities", newActivities);
			result.put("newItems", itemIdsAdded);
			result.put("trackers", trackersOut);
			result.put("warnings", payload.warnings);
			result.put("syncId", payload.syncId);
			if (payload.syncId != null)
			{
				db.updateSyncLogResult(payload.syncId, J.json(result));
			}
			return result;
		}
	}

	private static ObjectNode parseOrEmptyObject(String text)
	{
		try
		{
			JsonNode n = J.parse(text);
			return n != null && n.isObject() ? (ObjectNode) n : J.obj();
		}
		catch (RuntimeException e)
		{
			return J.obj();
		}
	}

	private static ArrayNode parseOrEmptyArray(String text)
	{
		try
		{
			JsonNode n = J.parse(text);
			return n != null && n.isArray() ? (ArrayNode) n : J.arr();
		}
		catch (RuntimeException e)
		{
			return J.arr();
		}
	}

	// ----------------------------------------------------------------- seeding
	public String seedSnapshot(JsonNode snapshot, String usernameOverride, Map<String, Integer> extraKillCounts, Map<String, Double> extraPersonalBests, String createdAtOverride, String updatedAtOverride, String source, JsonNode trackerData)
	{
		String name = usernameOverride != null ? usernameOverride : snapshot.path("username").asText("Unknown");
		String usernameKey = Validation.validateUsername(J.M.getNodeFactory().textNode(name))[1];
		if (db.getProfile(usernameKey) != null)
		{
			return name;
		}
		JsonNode accountTypeRaw = snapshot.path("accountType");
		int accountType;
		if (accountTypeRaw.isObject())
		{
			accountType = accountTypeRaw.path("id").asInt(0);
		}
		else
		{
			accountType = accountTypeRaw.asInt(0);
		}
		accountType = GameData.resolveAccountType(accountType, snapshot.path("hardcoreMain").asInt(0));

		Map<String, Integer> skills = new LinkedHashMap<>();
		for (String skill : game.skills)
		{
			skills.put(skill, 0);
		}
		for (JsonNode entry : snapshot.path("skills"))
		{
			if (entry.isObject() && skills.containsKey(entry.path("name").asText()))
			{
				long xp = Math.max(0, Math.min(Xp.MAX_SKILL_XP, entry.path("xp").asLong(0)));
				skills.put(entry.path("name").asText(), (int) xp);
			}
		}
		Map<String, Integer> quests = new LinkedHashMap<>();
		for (JsonNode entry : snapshot.path("quests"))
		{
			if (!entry.isObject())
			{
				continue;
			}
			int qid = entry.path("id").asInt(-1);
			int state = entry.path("state").asInt(0);
			if (game.questsById.containsKey(qid) && state >= 0 && state <= 2)
			{
				quests.put(String.valueOf(qid), state);
			}
		}
		List<Map<String, Object>> diaries = new ArrayList<>();
		for (JsonNode entry : snapshot.path("achievementDiaryTiers"))
		{
			if (!entry.isObject())
			{
				continue;
			}
			int areaId = entry.path("areaId").asInt(-1);
			int tierIndex = entry.path("tierIndex").asInt(-1);
			Integer maxTasks = game.diaryTasks(areaId, tierIndex);
			if (maxTasks == null)
			{
				continue;
			}
			int completed = Math.max(0, Math.min(maxTasks, entry.path("completedCount").asInt(0)));
			diaries.add(J.map("areaId", areaId, "tierIndex", tierIndex, "completedCount", completed));
		}
		Map<String, Long> caVarps = new LinkedHashMap<>();
		for (int varp : game.caVarps)
		{
			caVarps.put(String.valueOf(varp), 0L);
		}
		JsonNode caRaw = snapshot.path("combatAchievementVarps");
		if (caRaw.isObject())
		{
			caRaw.fields().forEachRemaining(e ->
			{
				if (caVarps.containsKey(e.getKey()) && e.getValue().isNumber())
				{
					caVarps.put(e.getKey(), e.getValue().asLong() & 0xFFFFFFFFL);
				}
			});
		}
		String now = clock.get();
		String created = J.normalizeTimestamp(snapshot.hasNonNull("createdAt") ? snapshot.get("createdAt").asText() : null, now);
		String updated = J.normalizeTimestamp(snapshot.hasNonNull("updatedAt") ? snapshot.get("updatedAt").asText() : null, now);
		if (createdAtOverride != null)
		{
			created = createdAtOverride;
		}
		if (updatedAtOverride != null)
		{
			updated = updatedAtOverride;
		}
		Map<Integer, Integer> items = new LinkedHashMap<>();
		Map<Integer, String> itemDates = new LinkedHashMap<>();
		for (JsonNode entry : snapshot.path("items"))
		{
			if (!entry.isObject())
			{
				continue;
			}
			int itemId = entry.path("id").asInt(-1);
			int qty = entry.path("quantity").asInt(0);
			if (!game.clogItems.containsKey(itemId) || qty <= 0)
			{
				continue;
			}
			items.put(itemId, qty);
			itemDates.put(itemId, J.normalizeTimestamp(entry.hasNonNull("createdAt") ? entry.get("createdAt").asText() : null, created));
		}
		List<Map<String, Object>> activities = new ArrayList<>();
		for (JsonNode entry : snapshot.path("recentActivities"))
		{
			if (entry.isObject() && KNOWN_ACTIVITY_TYPES.contains(entry.path("type").asText()))
			{
				Object dataPlain = J.plain(entry.path("data"));
				Map<String, Object> data = dataPlain instanceof Map<?, ?> m ? new LinkedHashMap<>((Map<String, Object>) m) : new LinkedHashMap<>();
				Map<String, Object> act = new LinkedHashMap<>();
				act.put("type", entry.path("type").asText());
				act.put("data", data);
				act.put("createdAt", J.normalizeTimestamp(entry.hasNonNull("createdAt") ? entry.get("createdAt").asText() : null, updated));
				activities.add(act);
			}
		}
		for (JsonNode entry : snapshot.path("recentItems"))
		{
			if (!entry.isObject())
			{
				continue;
			}
			JsonNode data = entry.path("data");
			int itemId = data.isObject() ? data.path("itemId").asInt(0) : 0;
			if (!game.clogItems.containsKey(itemId))
			{
				continue;
			}
			String fallback = itemDates.getOrDefault(itemId, updated);
			Map<String, Object> act = new LinkedHashMap<>();
			act.put("type", "new_item_obtained");
			act.put("data", J.map("itemId", itemId));
			act.put("createdAt", J.normalizeTimestamp(entry.hasNonNull("createdAt") ? entry.get("createdAt").asText() : null, fallback));
			activities.add(act);
		}
		activities.sort(Comparator.comparing(a -> J.str(a, "createdAt", "")));
		Set<String> seenEvents = new HashSet<>();
		List<Map<String, Object>> uniqueActivities = new ArrayList<>();
		for (Map<String, Object> act : activities)
		{
			String key = act.get("type") + "|" + J.json(canonical(act.get("data"))) + "|" + act.get("createdAt");
			if (seenEvents.add(key))
			{
				uniqueActivities.add(act);
			}
		}
		Map<String, Integer> killCounts = new LinkedHashMap<>();
		if (extraKillCounts != null)
		{
			killCounts.putAll(extraKillCounts);
		}
		JsonNode snapshotKc = snapshot.path("killCounts");
		if (snapshotKc.isObject())
		{
			snapshotKc.fields().forEachRemaining(e ->
			{
				if (e.getValue().isNumber() && e.getValue().asLong() > 0)
				{
					killCounts.put(e.getKey().trim().toLowerCase(), e.getValue().asInt());
				}
			});
		}
		Map<String, Double> personalBests = new LinkedHashMap<>();
		if (extraPersonalBests != null)
		{
			personalBests.putAll(extraPersonalBests);
		}
		JsonNode snapshotPb = snapshot.path("personalBests");
		if (snapshotPb.isObject())
		{
			snapshotPb.fields().forEachRemaining(e ->
			{
				if (e.getValue().isNumber() && e.getValue().asDouble() > 0)
				{
					personalBests.put(e.getKey().trim().toLowerCase(), Math.round(e.getValue().asDouble() * 1000.0) / 1000.0);
				}
			});
		}
		boolean equipmentSet = false;
		String equipmentJson = null;
		if (trackerData != null && trackerData.path("equipment").isArray())
		{
			Map<String, Object> eqMap = new LinkedHashMap<>();
			for (JsonNode entry : trackerData.path("equipment"))
			{
				if (!entry.isObject())
				{
					continue;
				}
				String slot = entry.path("slot").asText("").toLowerCase();
				int itemId = entry.path("itemId").asInt(0);
				if (Validation.EQUIPMENT_SLOT_KEYS.contains(slot) && itemId > 0)
				{
					Map<String, Object> item = new LinkedHashMap<>();
					item.put("itemId", itemId);
					item.put("name", entry.hasNonNull("name") ? entry.get("name").asText() : null);
					eqMap.put(slot, item);
				}
			}
			equipmentJson = J.json(eqMap);
			equipmentSet = true;
		}
		Database.CommitRequest req = new Database.CommitRequest();
		req.username = name;
		req.usernameKey = usernameKey;
		req.accountType = accountType;
		req.clan = snapshot.path("clan").isObject() ? (Map<String, Object>) J.plain(snapshot.get("clan")) : null;
		req.groupName = snapshot.hasNonNull("groupName") ? snapshot.get("groupName").asText() : null;
		req.gimGroupSize = snapshot.hasNonNull("gimGroupSize") ? snapshot.get("gimGroupSize").asInt() : null;
		req.skills = skills;
		req.quests = quests;
		req.diaries = diaries;
		req.caVarps = caVarps;
		req.killCounts = killCounts;
		req.personalBests = personalBests;
		req.itemUpserts = items;
		req.itemDates = itemDates;
		req.activities = uniqueActivities;
		req.syncEntry = null;
		req.now = now;
		req.source = source;
		req.createdAt = created;
		req.updatedAt = updated;
		req.lastSyncAt = null;
		req.equipmentSet = equipmentSet;
		req.equipmentJson = equipmentJson;
		Database.CommitResult committed = db.commitSync(req);
		if (trackerData != null)
		{
			Map<String, Object> prepared = trackers.buildSeedTrackers(trackerData, updated, now);
			if (!prepared.isEmpty())
			{
				db.seedTrackerData(committed.profileId, now,
					(List<Map<String, Object>>) prepared.get("loot_events"),
					(List<Map<String, Object>>) prepared.get("loot_history"),
					(List<Map<String, Object>>) prepared.get("bank_history"),
					(List<Map<String, Object>>) prepared.get("xp_snapshots"));
			}
		}
		return name;
	}

	private static Object canonical(Object value)
	{
		if (value instanceof Map<?, ?> m)
		{
			Map<String, Object> sorted = new TreeMap<>();
			for (Map.Entry<?, ?> e : m.entrySet())
			{
				sorted.put(String.valueOf(e.getKey()), canonical(e.getValue()));
			}
			return sorted;
		}
		if (value instanceof List<?> list)
		{
			List<Object> out = new ArrayList<>();
			for (Object o : list)
			{
				out.add(canonical(o));
			}
			return out;
		}
		return value;
	}

	// ------------------------------------------------------------------ building
	private Map<String, Object> summaryFromRow(Map<String, Object> row)
	{
		Map<String, Object> profile = buildProfile(row);
		Map<String, Object> out = new LinkedHashMap<>();
		@SuppressWarnings("unchecked")
		Map<String, Object> summary = (Map<String, Object>) profile.get("summary");
		out.putAll(summary);
		out.put("username", profile.get("username"));
		out.put("accountType", profile.get("accountType"));
		return out;
	}

	@SuppressWarnings("unchecked")
	public Map<String, Object> buildProfile(Map<String, Object> row)
	{
		ObjectNode skillsRaw = parseOrEmptyObject(J.str(row, "skills_json", "{}"));
		List<Map<String, Object>> skills = new ArrayList<>();
		Map<String, Long> skillXp = new LinkedHashMap<>();
		Map<String, Integer> levels = new LinkedHashMap<>();
		long totalLevel = 0;
		long totalXp = 0;
		for (String name : game.skills)
		{
			long xp = skillsRaw.path(name).asLong(0);
			Map<String, Object> entry = Xp.skillEntry(name, xp);
			skills.add(entry);
			skillXp.put(name, xp);
			int level = (int) J.lng(entry, "level", 0);
			levels.put(name, level);
			totalLevel += level;
			totalXp += xp;
		}
		int combatLvl = Xp.combatLevel(levels);
		long combatXp = 0;
		for (String name : Xp.COMBAT_SKILLS)
		{
			combatXp += skillXp.getOrDefault(name, 0L);
		}

		ObjectNode questsRaw = parseOrEmptyObject(J.str(row, "quests_json", "{}"));
		List<Map<String, Object>> quests = new ArrayList<>();
		int completed = 0;
		int started = 0;
		int earnedPoints = 0;
		for (JsonNode quest : game.quests)
		{
			int qid = quest.path("id").asInt();
			int state = questsRaw.path(String.valueOf(qid)).asInt(0);
			if (state == 2)
			{
				completed++;
				earnedPoints += quest.path("points").asInt();
			}
			else if (state == 1)
			{
				started++;
			}
			Map<String, Object> q = new LinkedHashMap<>();
			q.put("id", qid);
			q.put("name", quest.path("name").asText());
			q.put("type", quest.path("type").asInt());
			q.put("points", quest.path("points").asInt());
			q.put("difficulty", quest.path("difficulty").asInt(0));
			q.put("state", state);
			quests.add(q);
		}
		int questTotal = quests.size();
		Map<String, Object> questSummary = new LinkedHashMap<>();
		questSummary.put("completed", completed);
		questSummary.put("started", started);
		questSummary.put("notStarted", questTotal - completed - started);
		questSummary.put("total", questTotal);
		questSummary.put("earnedPoints", earnedPoints);
		questSummary.put("totalPoints", game.maxQuestPoints());

		ArrayNode diariesRaw = parseOrEmptyArray(J.str(row, "diaries_json", "[]"));
		Map<String, Integer> diaryValues = new LinkedHashMap<>();
		for (JsonNode entry : diariesRaw)
		{
			if (entry.isObject())
			{
				diaryValues.put(entry.path("areaId").asInt(-1) + ":" + entry.path("tierIndex").asInt(-1), entry.path("completedCount").asInt(0));
			}
		}
		List<Map<String, Object>> diaryTiers = new ArrayList<>();
		List<Map<String, Object>> diarySummary = new ArrayList<>();
		for (JsonNode diary : game.diaries)
		{
			int areaId = diary.path("id").asInt();
			JsonNode tiers = diary.path("tiers");
			int areaCompleted = 0;
			int areaTotal = 0;
			for (int tierIndex = 0; tierIndex < tiers.size(); tierIndex++)
			{
				int taskCount = tiers.get(tierIndex).asInt();
				int done = diaryValues.getOrDefault(areaId + ":" + tierIndex, 0);
				Map<String, Object> tier = new LinkedHashMap<>();
				tier.put("areaId", areaId);
				tier.put("area", diary.path("name").asText());
				tier.put("tierIndex", tierIndex);
				tier.put("tierName", tierIndex < game.diaryTierNames.size() ? game.diaryTierNames.get(tierIndex) : "");
				tier.put("completedCount", done);
				tier.put("tasksCount", taskCount);
				diaryTiers.add(tier);
				areaCompleted += done;
				areaTotal += taskCount;
			}
			diarySummary.add(J.map("areaId", areaId, "name", diary.path("name").asText(), "completed", areaCompleted, "total", areaTotal));
		}

		int accountTypeId = (int) J.lng(row, "account_type", 0);
		Integer gimGroupSize = row.get("gim_group_size") == null ? null : (int) J.lng(row, "gim_group_size", 0);
		ObjectNode varpsRaw = parseOrEmptyObject(J.str(row, "ca_varps_json", "{}"));
		Map<String, Long> caVarps = new LinkedHashMap<>();
		for (int varp : game.caVarps)
		{
			caVarps.put(String.valueOf(varp), varpsRaw.path(String.valueOf(varp)).asLong(0) & 0xFFFFFFFFL);
		}
		GameData.CaProgress caProgress = game.caProgress(caVarps, accountTypeId, gimGroupSize);

		List<Map<String, Object>> items = new ArrayList<>();
		for (Map<String, Object> item : db.getItems(J.lng(row, "id", 0)))
		{
			long qty = J.lng(item, "quantity", 0);
			if (qty > 0)
			{
				int itemId = (int) J.lng(item, "item_id", 0);
				Map<String, Object> out = new LinkedHashMap<>();
				out.put("id", itemId);
				out.put("name", game.clogItemName(itemId));
				out.put("quantity", qty);
				out.put("createdAt", J.str(item, "first_obtained_at"));
				items.add(out);
			}
		}

		long profileId = J.lng(row, "id", 0);
		List<Map<String, Object>> recentActivities = db.getActivities(profileId, RECENT_LIMIT, null, null);
		List<Map<String, Object>> recentItemRows = db.getActivities(profileId, RECENT_LIMIT, null, List.of("new_item_obtained"));
		List<Map<String, Object>> recentItems = new ArrayList<>();
		for (Map<String, Object> entry : recentItemRows)
		{
			Map<String, Object> item = new LinkedHashMap<>();
			item.put("type", entry.get("type"));
			item.put("data", entry.get("data"));
			item.put("createdAt", entry.get("createdAt"));
			recentItems.add(item);
		}

		Trackers.EquipmentResult equipment = trackers.buildEquipment(row);
		Map<String, Object> trackerStats = trackers.summaryForProfile(profileId, equipment.totalValue);

		int diariesCompleted = 0;
		for (Map<String, Object> tier : diaryTiers)
		{
			if (J.lng(tier, "tasksCount", 0) > 0 && J.lng(tier, "completedCount", 0) >= J.lng(tier, "tasksCount", 0))
			{
				diariesCompleted++;
			}
		}
		int caTasksTotal = 0;
		for (Map<String, Object> tier : caProgress.tiers)
		{
			caTasksTotal += J.integer(tier, "tasksCount", 0);
		}

		Map<String, Object> summary = new LinkedHashMap<>();
		summary.put("totalLevel", totalLevel);
		summary.put("totalXp", totalXp);
		summary.put("combatLevel", combatLvl);
		summary.put("combatXp", combatXp);
		summary.putAll(trackerStats);
		summary.put("questsCompleted", completed);
		summary.put("questsTotal", questTotal);
		summary.put("questPoints", earnedPoints);
		summary.put("maxQuestPoints", game.maxQuestPoints());
		summary.put("diariesCompleted", diariesCompleted);
		summary.put("diariesTotal", diaryTiers.size());
		summary.put("caPoints", caProgress.totalPoints);
		summary.put("caTasksCompleted", caProgress.completedIndices.size());
		summary.put("caTasksTotal", caTasksTotal);
		summary.put("caTierReached", caProgress.tierReached);
		summary.put("clogObtained", items.size());
		summary.put("clogTotal", game.clogItems.size());
		summary.put("updatedAt", J.str(row, "updated_at"));
		summary.put("createdAt", J.str(row, "created_at"));

		Object clan = null;
		if (J.str(row, "clan_json") != null)
		{
			try
			{
				clan = J.plain(J.parse(J.str(row, "clan_json")));
			}
			catch (RuntimeException ignored)
			{
			}
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("username", J.str(row, "username"));
		out.put("nameContested", false);
		out.put("accountType", game.accountType(accountTypeId));
		out.put("clan", clan);
		out.put("groupName", J.str(row, "group_name"));
		out.put("gimGroupSize", gimGroupSize);
		out.put("defaultClogPage", null);
		out.put("createdAt", J.str(row, "created_at"));
		out.put("updatedAt", J.str(row, "updated_at"));
		out.put("lastSyncAt", J.str(row, "last_sync_at"));
		out.put("lastSyncSource", J.str(row, "last_sync_source"));
		out.put("source", J.str(row, "source"));
		out.put("skills", skills);
		out.put("summary", summary);
		out.put("quests", quests);
		out.put("questSummary", questSummary);
		out.put("achievementDiaryTiers", diaryTiers);
		out.put("diarySummary", diarySummary);
		out.put("combatAchievementTiers", caProgress.tiers);
		out.put("combatAchievementVarps", caVarps);
		out.put("totalCombatAchievementPoints", caProgress.totalPoints);
		out.put("combatAchievementTierReached", caProgress.tierReached);
		out.put("combatAchievementThresholds", caProgress.thresholds);
		out.put("items", items);
		out.put("equipment", equipment.slots);
		out.put("equipmentValue", equipment.totalValue);
		out.put("recentItems", recentItems);
		out.put("recentActivities", recentActivities);
		out.put("collectionLog", J.map("obtained", items.size(), "total", game.clogItems.size()));
		Object killCounts = safeParse(J.str(row, "kill_counts_json"));
		out.put("killCounts", killCounts == null ? new LinkedHashMap<>() : killCounts);
		Object personalBests = safeParse(J.str(row, "personal_bests_json"));
		out.put("personalBests", personalBests == null ? new LinkedHashMap<>() : personalBests);
		return out;
	}

	private static Object safeParse(String text)
	{
		if (text == null)
		{
			return null;
		}
		try
		{
			return J.plain(J.parse(text));
		}
		catch (RuntimeException e)
		{
			return null;
		}
	}
}
