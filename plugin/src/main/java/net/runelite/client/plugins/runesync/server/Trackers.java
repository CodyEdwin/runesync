package net.runelite.client.plugins.runesync.server;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Loot, bank, XP and equipment tracking logic. */
public final class Trackers
{
	public static final List<String[]> EQUIPMENT_SLOTS = List.of(
		new String[]{"head", "Head"}, new String[]{"cape", "Cape"}, new String[]{"amulet", "Neck"}, new String[]{"weapon", "Weapon"},
		new String[]{"body", "Body"}, new String[]{"shield", "Shield"}, new String[]{"arms", "Arms"}, new String[]{"legs", "Legs"},
		new String[]{"gloves", "Hands"}, new String[]{"boots", "Feet"}, new String[]{"ring", "Ring"}, new String[]{"ammo", "Ammo"});
	public static final Set<String> SOURCE_TYPES = Set.of("NPC", "EVENT", "PICKPOCKET", "PLAYER", "UNKNOWN");
	public static final Map<String, Long> XP_RANGES = new LinkedHashMap<>();
	public static final int MAX_TIMELINE_POINTS = 60;

	static
	{
		XP_RANGES.put("24h", 86400L);
		XP_RANGES.put("7d", 7 * 86400L);
		XP_RANGES.put("30d", 30 * 86400L);
		XP_RANGES.put("all", null);
	}

	private final Database db;
	private final GameData game;
	private final Prices prices;

	public Trackers(Database db, GameData game, Prices prices)
	{
		this.db = db;
		this.game = game;
		this.prices = prices;
	}

	public static String sourceKey(String name)
	{
		return name == null ? "" : name.trim().toLowerCase().replaceAll("\\s+", " ");
	}

	public static int itemId(Object item)
	{
		if (item instanceof Map<?, ?> m)
		{
			Object id = m.containsKey("id") ? m.get("id") : m.get("itemId");
			if (id instanceof Number n)
			{
				return n.intValue();
			}
			if (id instanceof String s)
			{
				try
				{
					return Integer.parseInt(s.trim());
				}
				catch (NumberFormatException ignored)
				{
				}
			}
		}
		return 0;
	}

	public static long itemQty(Object item)
	{
		if (item instanceof Map<?, ?> m)
		{
			Object q = m.containsKey("quantity") ? m.get("quantity") : m.get("qty");
			if (q instanceof Number n)
			{
				return n.longValue();
			}
		}
		return 0;
	}

	public static void itemsAdd(Map<Integer, Long> target, Object items)
	{
		if (items instanceof List<?> list)
		{
			for (Object item : list)
			{
				int id = itemId(item);
				long qty = itemQty(item);
				if (id > 0 && qty > 0)
				{
					target.merge(id, qty, Long::sum);
				}
			}
		}
	}

	public static Map<Integer, Long> itemsToQty(Object items)
	{
		Map<Integer, Long> out = new LinkedHashMap<>();
		itemsAdd(out, items);
		return out;
	}

	public static List<Map<String, Object>> normalizeItems(Object rawItems)
	{
		List<Map<String, Object>> out = new ArrayList<>();
		if (rawItems instanceof Map<?, ?> map)
		{
			for (Map.Entry<?, ?> e : map.entrySet())
			{
				try
				{
					int id = Integer.parseInt(String.valueOf(e.getKey()).trim());
					long qty = e.getValue() instanceof Number n ? n.longValue() : Long.parseLong(String.valueOf(e.getValue()));
					if (id > 0 && qty > 0)
					{
						out.add(J.map("id", id, "quantity", qty));
					}
				}
				catch (RuntimeException ignored)
				{
				}
			}
			return out;
		}
		if (rawItems instanceof List<?> list)
		{
			for (Object o : list)
			{
				int id = itemId(o);
				long qty = itemQty(o);
				if (id > 0 && qty > 0)
				{
					Map<String, Object> item = new LinkedHashMap<>();
					item.put("id", id);
					item.put("quantity", qty);
					if (o instanceof Map<?, ?> m)
					{
						for (String key : new String[]{"name", "unitValue", "alch"})
						{
							if (m.containsKey(key) && m.get(key) != null)
							{
								item.put(key, m.get(key));
							}
						}
					}
					out.add(item);
				}
			}
		}
		return out;
	}

	public static Map<String, Map<String, Object>> aggregateLiveEvents(List<Map<String, Object>> events)
	{
		Map<String, Map<String, Object>> totals = new LinkedHashMap<>();
		for (Map<String, Object> event : events)
		{
			String key = J.str(event, "source_key", "");
			Map<String, Object> entry = totals.get(key);
			if (entry == null)
			{
				entry = new LinkedHashMap<>();
				entry.put("source", J.str(event, "source", "Unknown"));
				entry.put("source_type", J.str(event, "source_type", "NPC"));
				entry.put("kills", 0L);
				Map<Integer, Long> items = new LinkedHashMap<>();
				entry.put("items", items);
				entry.put("first_at", event.get("created_at"));
				entry.put("last_at", event.get("created_at"));
				entry.put("live_events", 0);
				totals.put(key, entry);
			}
			entry.put("kills", J.lng(entry, "kills", 0) + Math.max(0, J.lng(event, "amount", 1)));
			entry.put("live_events", J.integer(entry, "live_events", 0) + 1);
			@SuppressWarnings("unchecked")
			Map<Integer, Long> items = (Map<Integer, Long>) entry.get("items");
			itemsAdd(items, event.get("items"));
			String created = J.str(event, "created_at");
			if (created != null)
			{
				String first = J.str(entry, "first_at");
				String last = J.str(entry, "last_at");
				if (first == null || created.compareTo(first) < 0)
				{
					entry.put("first_at", created);
				}
				if (last == null || created.compareTo(last) > 0)
				{
					entry.put("last_at", created);
				}
			}
		}
		return totals;
	}

	public String knownItemName(int itemId, String fallback)
	{
		if (game.clogItems.containsKey(itemId))
		{
			return game.clogItems.get(itemId);
		}
		Prices.Entry entry = prices.entry(itemId);
		if (entry != null && entry.n != null && !entry.n.isEmpty())
		{
			return entry.n;
		}
		if (fallback != null && !fallback.isEmpty())
		{
			return fallback;
		}
		return game.clogItemName(itemId);
	}

	public Map<String, Object> resolveItem(int itemId, long quantity, String nameFallback, long unitFallback, long alchFallback)
	{
		long unitValue = prices.price(itemId, unitFallback);
		long alchValue = prices.alch(itemId, alchFallback);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("id", itemId);
		out.put("name", knownItemName(itemId, nameFallback));
		out.put("quantity", quantity);
		out.put("unitValue", unitValue);
		out.put("value", unitValue * quantity);
		out.put("alchValue", alchValue);
		out.put("alchTotal", alchValue * quantity);
		out.put("priceKnown", unitValue > 0);
		return out;
	}

	public Map<String, Object> resolveEvent(Map<String, Object> event)
	{
		List<Map<String, Object>> items = new ArrayList<>();
		for (Map<String, Object> item : normalizeItems(event.get("items")))
		{
			int id = J.integer(item, "id", 0);
			items.add(resolveItem(id, J.lng(item, "quantity", 0), J.str(item, "name"), J.lng(item, "unitValue", 0), J.lng(item, "alch", 0)));
		}
		items.sort(itemComparator());
		long totalValue = 0;
		for (Map<String, Object> item : items)
		{
			totalValue += J.lng(item, "value", 0);
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("id", J.lng(event, "id", 0));
		out.put("eventId", J.str(event, "event_id"));
		out.put("source", J.str(event, "source", "Unknown"));
		out.put("sourceKey", J.str(event, "source_key", ""));
		out.put("sourceType", J.str(event, "source_type", "NPC"));
		out.put("combatLevel", J.lng(event, "combat_level", 0));
		out.put("amount", J.lng(event, "amount", 1));
		out.put("createdAt", J.str(event, "created_at"));
		out.put("value", totalValue);
		out.put("items", items);
		return out;
	}

	private static Comparator<Map<String, Object>> itemComparator()
	{
		return (a, b) ->
		{
			int c = Long.compare(J.lng(b, "value", 0), J.lng(a, "value", 0));
			if (c != 0)
			{
				return c;
			}
			c = Long.compare(J.lng(b, "quantity", 0), J.lng(a, "quantity", 0));
			if (c != 0)
			{
				return c;
			}
			return J.str(a, "name", "").compareTo(J.str(b, "name", ""));
		};
	}

	public static final class PreparedTrackers
	{
		public List<Map<String, Object>> lootEvents = new ArrayList<>();
		public List<Map<String, Object>> lootHistory = new ArrayList<>();
		public Map<String, Object> bankSnapshot;
		public Map<String, Object> xpSnapshot;
		public boolean equipmentSet;
		public String equipmentJson;
	}

	private static final long COINS_ID = 995;

	// ---------------------------------------------------------- sync preparation
	public PreparedTrackers prepareForSync(Long profileId, Payload payload, String now)
	{
		PreparedTrackers out = new PreparedTrackers();
		Map<String, Map<String, Object>> liveBefore = profileId != null ? aggregateLiveEvents(db.getLootEvents(profileId)) : Map.of();

		List<String> candidateIds = new ArrayList<>();
		for (Map<String, Object> event : payload.lootEvents)
		{
			String eventId = J.str(event, "event_id");
			if (eventId != null && !eventId.isEmpty())
			{
				candidateIds.add(eventId);
			}
		}
		Set<String> existingIds = db.existingLootEventIds(candidateIds);
		for (Map<String, Object> event : payload.lootEvents)
		{
			String eventId = J.str(event, "event_id");
			if (eventId != null && existingIds.contains(eventId))
			{
				continue;
			}
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("event_id", eventId);
			row.put("source", J.str(event, "source", "Unknown"));
			row.put("source_key", sourceKey(J.str(event, "source", "")));
			row.put("source_type", J.str(event, "source_type", "NPC"));
			row.put("combat_level", J.lng(event, "combat_level", 0));
			row.put("amount", J.lng(event, "amount", 1));
			row.put("items", normalizeItems(event.get("items")));
			String createdAt = J.str(event, "created_at");
			row.put("created_at", createdAt != null ? createdAt : now);
			out.lootEvents.add(row);
		}

		for (Map<String, Object> hist : payload.lootHistory)
		{
			String key = sourceKey(J.str(hist, "source", ""));
			Map<String, Object> prior = liveBefore.getOrDefault(key, Map.of());
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("source", J.str(hist, "source", "Unknown"));
			row.put("source_key", key);
			row.put("source_type", J.str(hist, "source_type", "NPC"));
			row.put("kills", J.lng(hist, "kills", 0));
			row.put("items", normalizeItems(hist.get("items")));
			row.put("first_at", J.str(hist, "first_at"));
			row.put("last_at", J.str(hist, "last_at"));
			row.put("baseline_live_kills", J.lng(prior, "kills", 0));
			Map<String, Object> baseItems = new LinkedHashMap<>();
			Object priorItems = prior.get("items");
			if (priorItems instanceof Map<?, ?> m)
			{
				for (Map.Entry<?, ?> e : m.entrySet())
				{
					baseItems.put(String.valueOf(e.getKey()), e.getValue() instanceof Number n ? n.longValue() : 0L);
				}
			}
			row.put("baseline_live_items", baseItems);
			row.put("imported_at", now);
			out.lootHistory.add(row);
		}

		if (payload.bank != null)
		{
			@SuppressWarnings("unchecked")
			List<Map<String, Object>> bankItems = (List<Map<String, Object>>) payload.bank.get("items");
			String fingerprint = bankFingerprint(bankItems);
			Map<String, Object> latest = profileId != null ? db.getLatestBankSnapshot(profileId) : null;
			if (latest == null || !fingerprint.equals(J.str(latest, "fingerprint")))
			{
				String capturedAt = J.str(payload.bank, "captured_at");
				out.bankSnapshot = buildBankSnapshot(bankItems, capturedAt != null ? capturedAt : now, fingerprint);
			}
		}

		long totalXp = 0;
		int totalLevel = 0;
		Map<String, Object> snapshotSkills = new LinkedHashMap<>();
		for (String skill : game.skills)
		{
			int xp = payload.skills.getOrDefault(skill, 0);
			snapshotSkills.put(skill, xp);
			totalXp += xp;
			totalLevel += Xp.levelFromXp(xp);
		}
		boolean shouldRecord = true;
		if (profileId != null)
		{
			List<Map<String, Object>> existingXp = db.getXpSnapshots(profileId);
			if (!existingXp.isEmpty())
			{
				Map<String, Object> last = existingXp.get(existingXp.size() - 1);
				if (J.lng(last, "total_xp", 0) == totalXp)
				{
					Instant nowDt = J.parseInstant(now);
					Instant lastDt = J.parseInstant(J.str(last, "recorded_at"));
					shouldRecord = nowDt != null && lastDt != null && Duration.between(lastDt, nowDt).toMillis() >= 3_600_000L;
				}
			}
		}
		if (shouldRecord)
		{
			Map<String, Object> xp = new LinkedHashMap<>();
			xp.put("recorded_at", now);
			xp.put("total_xp", totalXp);
			xp.put("total_level", totalLevel);
			xp.put("skills", snapshotSkills);
			xp.put("source", "plugin");
			out.xpSnapshot = xp;
		}

		if (payload.equipment != null)
		{
			Map<String, Object> equipmentMap = new LinkedHashMap<>();
			for (Map.Entry<String, Map<String, Object>> e : payload.equipment.entrySet())
			{
				Map<String, Object> entry = e.getValue();
				int itemId = J.integer(entry, "itemId", 0);
				if (itemId <= 0)
				{
					continue;
				}
				String name = J.str(entry, "name");
				Map<String, Object> item = new LinkedHashMap<>();
				item.put("itemId", itemId);
				item.put("name", name != null && !name.isEmpty() ? name : knownItemName(itemId, null));
				item.put("unitValue", J.lng(entry, "unitValue", 0));
				item.put("alch", J.lng(entry, "alch", 0));
				equipmentMap.put(e.getKey(), item);
			}
			out.equipmentJson = J.json(equipmentMap);
			out.equipmentSet = true;
		}
		return out;
	}

	// -------------------------------------------------------------------- seeding
	public Map<String, Object> buildSeedTrackers(JsonNode seedData, String finalAt, String now)
	{
		Map<String, Object> out = new LinkedHashMap<>();
		List<Map<String, Object>> lootEvents = new ArrayList<>();
		List<Map<String, Object>> lootHistory = new ArrayList<>();
		List<Map<String, Object>> bankHistory = new ArrayList<>();
		List<Map<String, Object>> xpSnapshots = new ArrayList<>();
		if (seedData == null)
		{
			return out;
		}
		int index = 0;
		for (JsonNode event : seedData.path("lootEvents"))
		{
			if (!event.isObject())
			{
				continue;
			}
			String source = event.has("source") && !event.get("source").isNull() ? event.get("source").asText() : "Unknown";
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("event_id", event.hasNonNull("eventId") ? event.get("eventId").asText() : "seed-" + index);
			row.put("source", source);
			row.put("source_key", sourceKey(source));
			row.put("source_type", event.hasNonNull("sourceType") ? event.get("sourceType").asText() : "NPC");
			row.put("combat_level", event.hasNonNull("combatLevel") ? event.get("combatLevel").asLong() : 0L);
			row.put("amount", event.hasNonNull("amount") ? event.get("amount").asLong() : 1L);
			row.put("items", normalizeItems(J.plain(event.get("items"))));
			row.put("created_at", J.normalizeTimestamp(event.hasNonNull("createdAt") ? event.get("createdAt").asText() : null, finalAt));
			lootEvents.add(row);
			index++;
		}
		for (JsonNode hist : seedData.path("lootHistory"))
		{
			if (!hist.isObject())
			{
				continue;
			}
			String source = hist.has("source") && !hist.get("source").isNull() ? hist.get("source").asText() : "Unknown";
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("source", source);
			row.put("source_key", sourceKey(source));
			row.put("source_type", hist.hasNonNull("sourceType") ? hist.get("sourceType").asText() : "NPC");
			row.put("kills", hist.hasNonNull("kills") ? hist.get("kills").asLong() : 0L);
			row.put("items", normalizeItems(J.plain(hist.get("items"))));
			row.put("first_at", J.normalizeTimestamp(hist.hasNonNull("firstAt") ? hist.get("firstAt").asText() : null, finalAt));
			row.put("last_at", J.normalizeTimestamp(hist.hasNonNull("lastAt") ? hist.get("lastAt").asText() : null, finalAt));
			row.put("baseline_live_kills", 0L);
			row.put("baseline_live_items", new LinkedHashMap<>());
			row.put("imported_at", now);
			lootHistory.add(row);
		}
		int bankIndex = 0;
		for (JsonNode snap : seedData.path("bankHistory"))
		{
			if (!snap.isObject())
			{
				continue;
			}
			String capturedAt = J.normalizeTimestamp(snap.hasNonNull("capturedAt") ? snap.get("capturedAt").asText() : null, finalAt);
			if (snap.has("items"))
			{
				@SuppressWarnings("unchecked")
				List<Map<String, Object>> items = (List<Map<String, Object>>) (List<?>) normalizeItems(J.plain(snap.get("items")));
				bankHistory.add(buildBankSnapshot(items, capturedAt, bankFingerprint(items)));
			}
			else if (snap.has("totalValue"))
			{
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("captured_at", capturedAt);
				row.put("fingerprint", snap.hasNonNull("fingerprint") ? snap.get("fingerprint").asText() : "seed-point-" + bankIndex);
				row.put("items", new ArrayList<>());
				row.put("total_value", snap.hasNonNull("totalValue") ? snap.get("totalValue").asLong() : 0L);
				row.put("total_alch", snap.hasNonNull("totalAlch") ? snap.get("totalAlch").asLong() : 0L);
				row.put("item_count", snap.hasNonNull("itemCount") ? snap.get("itemCount").asLong() : 0L);
				row.put("unique_items", snap.hasNonNull("uniqueItems") ? snap.get("uniqueItems").asLong() : 0L);
				bankHistory.add(row);
			}
			bankIndex++;
		}
		for (JsonNode snap : seedData.path("xpSnapshots"))
		{
			if (!snap.isObject())
			{
				continue;
			}
			JsonNode snapSkillsNode = snap.path("skills");
			Map<String, Object> snapSkills = new LinkedHashMap<>();
			long totalXp = 0;
			int totalLevel = 0;
			for (String skill : game.skills)
			{
				long xp = snapSkillsNode.path(skill).asLong(0);
				snapSkills.put(skill, xp);
				totalXp += xp;
				totalLevel += Xp.levelFromXp(xp);
			}
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("recorded_at", J.normalizeTimestamp(snap.hasNonNull("recordedAt") ? snap.get("recordedAt").asText() : null, finalAt));
			row.put("total_xp", totalXp);
			row.put("total_level", totalLevel);
			row.put("skills", snapSkills);
			row.put("source", "seed");
			xpSnapshots.add(row);
		}
		out.put("loot_events", lootEvents);
		out.put("loot_history", lootHistory);
		out.put("bank_history", bankHistory);
		out.put("xp_snapshots", xpSnapshots);
		return out;
	}

	// ----------------------------------------------------------------------- loot
	public Map<String, Object> getLoot(String username, String selectedSource, int eventLimit)
	{
		Map<String, Object> row = db.getProfile(username.toLowerCase());
		if (row == null)
		{
			throw ApiException.notFound("No profile found for " + username);
		}
		long profileId = J.lng(row, "id", 0);
		List<Map<String, Object>> events = db.getLootEvents(profileId);
		List<Map<String, Object>> historyRows = db.getLootHistory(profileId);
		Map<String, Map<String, Object>> liveTotals = aggregateLiveEvents(events);
		Map<String, Map<String, Object>> historyByKey = new LinkedHashMap<>();
		for (Map<String, Object> h : historyRows)
		{
			historyByKey.put(J.str(h, "source_key", ""), h);
		}
		Set<String> keys = new java.util.LinkedHashSet<>(liveTotals.keySet());
		keys.addAll(historyByKey.keySet());
		List<Map<String, Object>> sources = new ArrayList<>();
		Map<String, Map<String, Object>> sourceLookup = new LinkedHashMap<>();
		for (String key : keys)
		{
			Map<String, Object> hist = historyByKey.get(key);
			Map<String, Object> live = liveTotals.get(key);
			long kills = 0;
			String name = "";
			String srcType = "UNKNOWN";
			String firstAt = null;
			String lastAt = null;
			Map<Integer, Long> effectiveItems = new LinkedHashMap<>();
			boolean imported = false;
			if (hist != null)
			{
				name = J.str(hist, "source", "");
				srcType = J.str(hist, "source_type", "NPC");
				kills = J.lng(hist, "kills", 0);
				Map<Integer, Long> histQty = itemsToQty(hist.get("items"));
				long baseKills = J.lng(hist, "baseline_live_kills", 0);
				Map<Integer, Long> baseItems = new LinkedHashMap<>();
				if (hist.get("baseline_live_items") instanceof Map<?, ?> m)
				{
					for (Map.Entry<?, ?> e : m.entrySet())
					{
						try
						{
							baseItems.put(Integer.parseInt(String.valueOf(e.getKey())), e.getValue() instanceof Number n ? n.longValue() : 0L);
						}
						catch (NumberFormatException ignored)
						{
						}
					}
				}
				long liveKills = 0;
				Map<Integer, Long> liveQty = live != null ? liveItems(live) : Map.of();
				if (live != null)
				{
					liveKills = J.lng(live, "kills", 0);
				}
				Set<Integer> itemIds = new HashSet<>(liveQty.keySet());
				itemIds.addAll(baseItems.keySet());
				kills += Math.max(0, liveKills - baseKills);
				for (int itemId : itemIds)
				{
					long delta = liveQty.getOrDefault(itemId, 0L) - baseItems.getOrDefault(itemId, 0L);
					if (delta > 0)
					{
						effectiveItems.merge(itemId, delta, Long::sum);
					}
				}
				for (Map.Entry<Integer, Long> he : histQty.entrySet())
				{
					effectiveItems.merge(he.getKey(), he.getValue(), Long::sum);
				}
				firstAt = J.str(hist, "first_at");
				lastAt = J.str(hist, "last_at");
				imported = kills > 0 || !effectiveItems.isEmpty();
			}
			if (live != null)
			{
				if (name.isEmpty())
				{
					name = J.str(live, "source", "");
					srcType = J.str(live, "source_type", "NPC");
					kills = J.lng(live, "kills", 0);
					effectiveItems = new LinkedHashMap<>(liveItems(live));
				}
				String liveFirst = J.str(live, "first_at");
				String liveLast = J.str(live, "last_at");
				if (liveFirst != null && (firstAt == null || liveFirst.compareTo(firstAt) < 0))
				{
					firstAt = liveFirst;
				}
				if (liveLast != null && (lastAt == null || liveLast.compareTo(lastAt) > 0))
				{
					lastAt = liveLast;
				}
			}
			List<Map<String, Object>> resolvedItems = new ArrayList<>();
			for (Map.Entry<Integer, Long> e : effectiveItems.entrySet())
			{
				resolvedItems.add(resolveItem(e.getKey(), e.getValue(), null, 0, 0));
			}
			resolvedItems.sort(itemComparator());
			long totalValue = 0;
			long itemQty = 0;
			for (Map<String, Object> item : resolvedItems)
			{
				totalValue += J.lng(item, "value", 0);
				itemQty += J.lng(item, "quantity", 0);
			}
			Map<String, Object> entry = new LinkedHashMap<>();
			entry.put("key", key);
			entry.put("name", name.isEmpty() ? "Unknown" : name);
			entry.put("type", SOURCE_TYPES.contains(srcType) ? srcType : "UNKNOWN");
			entry.put("kills", kills);
			entry.put("totalValue", totalValue);
			entry.put("avgValue", kills > 0 ? totalValue / kills : 0);
			entry.put("firstAt", firstAt);
			entry.put("lastAt", lastAt);
			entry.put("historyIncluded", imported);
			entry.put("uniqueItems", resolvedItems.size());
			entry.put("itemQuantity", itemQty);
			entry.put("liveEvents", live != null ? J.lng(live, "live_events", 0) : 0);
			entry.put("items", resolvedItems);
			sources.add(entry);
			sourceLookup.put(key, entry);
		}
		sources.sort((a, b) ->
		{
			int c = Long.compare(J.lng(b, "totalValue", 0), J.lng(a, "totalValue", 0));
			if (c != 0)
			{
				return c;
			}
			c = Long.compare(J.lng(b, "kills", 0), J.lng(a, "kills", 0));
			if (c != 0)
			{
				return c;
			}
			return J.str(a, "name", "").toLowerCase().compareTo(J.str(b, "name", "").toLowerCase());
		});

		List<Map<String, Object>> resolvedEvents = new ArrayList<>();
		for (Map<String, Object> event : events)
		{
			resolvedEvents.add(resolveEvent(event));
		}
		resolvedEvents.sort((a, b) ->
		{
			String ca = J.str(a, "createdAt", "");
			String cb = J.str(b, "createdAt", "");
			int c = cb.compareTo(ca);
			if (c != 0)
			{
				return c;
			}
			return Long.compare(J.lng(b, "id", 0), J.lng(a, "id", 0));
		});
		long totalValue = 0;
		long totalKills = 0;
		for (Map<String, Object> src : sources)
		{
			totalValue += J.lng(src, "totalValue", 0);
			totalKills += J.lng(src, "kills", 0);
		}
		Set<Integer> uniqueItemIds = new HashSet<>();
		for (Map<String, Object> src : sources)
		{
			for (Map<String, Object> item : castList(src.get("items")))
			{
				uniqueItemIds.add(J.integer(item, "id", 0));
			}
		}

		Map<String, Object> selected = null;
		if (selectedSource != null && !selectedSource.isEmpty())
		{
			String wanted = sourceKey(selectedSource);
			Map<String, Object> src = sourceLookup.get(wanted);
			if (src != null)
			{
				selected = selectSource(src, resolvedEvents, wanted, eventLimit);
			}
		}
		if (selected == null && !sources.isEmpty())
		{
			Map<String, Object> src = sources.get(0);
			selected = selectSource(src, resolvedEvents, J.str(src, "key", ""), eventLimit);
		}

		Map<String, Object> totals = new LinkedHashMap<>();
		totals.put("value", totalValue);
		totals.put("kills", totalKills);
		totals.put("avgValue", totalKills > 0 ? totalValue / totalKills : 0);
		totals.put("sources", sources.size());
		totals.put("liveEvents", resolvedEvents.size());
		totals.put("uniqueItems", uniqueItemIds.size());

		Map<String, Object> response = new LinkedHashMap<>();
		response.put("username", J.str(row, "username", username));
		response.put("hasData", !sources.isEmpty());
		response.put("totals", totals);
		response.put("sources", sources);
		response.put("recentEvents", new ArrayList<>(resolvedEvents.subList(0, Math.min(8, resolvedEvents.size()))));
		response.put("selected", selected);
		response.put("prices", prices.status());
		return response;
	}

	@SuppressWarnings("unchecked")
	private static Map<Integer, Long> liveItems(Map<String, Object> live)
	{
		Object items = live.get("items");
		return items instanceof Map ? (Map<Integer, Long>) items : Map.of();
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> castList(Object value)
	{
		return value instanceof List ? (List<Map<String, Object>>) value : List.of();
	}

	private static Map<String, Object> selectSource(Map<String, Object> src, List<Map<String, Object>> resolvedEvents, String wantedKey, int eventLimit)
	{
		List<Map<String, Object>> matching = new ArrayList<>();
		for (Map<String, Object> ev : resolvedEvents)
		{
			if (wantedKey.equals(J.str(ev, "sourceKey", "")))
			{
				matching.add(ev);
			}
		}
		Map<String, Object> selected = new LinkedHashMap<>(src);
		selected.put("events", new ArrayList<>(matching.subList(0, Math.min(eventLimit, matching.size()))));
		selected.put("eventCount", matching.size());
		selected.put("hasMoreEvents", matching.size() > eventLimit);
		return selected;
	}

	// ----------------------------------------------------------------------- bank
	public static String bankFingerprint(List<Map<String, Object>> items)
	{
		Map<Integer, Long> merged = new java.util.TreeMap<>();
		for (Map<String, Object> item : items)
		{
			int id = J.integer(item, "id", 0);
			merged.merge(id, J.lng(item, "quantity", 0), Long::sum);
		}
		StringBuilder sb = new StringBuilder();
		boolean first = true;
		for (Map.Entry<Integer, Long> e : merged.entrySet())
		{
			if (!first)
			{
				sb.append(',');
			}
			first = false;
			sb.append(e.getKey()).append(':').append(e.getValue());
		}
		return sha256Hex(sb.toString()).substring(0, 32);
	}

	private static String sha256Hex(String text)
	{
		try
		{
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			byte[] digest = md.digest(text.getBytes(StandardCharsets.UTF_8));
			StringBuilder sb = new StringBuilder();
			for (byte b : digest)
			{
				sb.append(String.format("%02x", b));
			}
			return sb.toString();
		}
		catch (Exception e)
		{
			throw new IllegalStateException(e);
		}
	}

	public Map<String, Object> buildBankSnapshot(List<Map<String, Object>> rawItems, String capturedAt, String fingerprint)
	{
		Map<Integer, Long> merged = new java.util.TreeMap<>();
		Map<Integer, Map<String, Object>> meta = new HashMap<>();
		for (Map<String, Object> item : rawItems)
		{
			int id = J.integer(item, "id", 0);
			merged.merge(id, J.lng(item, "quantity", 0), Long::sum);
			meta.put(id, item);
		}
		List<Map<String, Object>> items = new ArrayList<>();
		long totalValue = 0;
		long totalAlch = 0;
		long totalCount = 0;
		for (Map.Entry<Integer, Long> e : merged.entrySet())
		{
			int iid = e.getKey();
			long qty = e.getValue();
			Map<String, Object> incoming = meta.getOrDefault(iid, Map.of());
			Map<String, Object> resolved = resolveItem(iid, qty, J.str(incoming, "name"), J.lng(incoming, "unitValue", 0), J.lng(incoming, "alch", 0));
			totalValue += J.lng(resolved, "value", 0);
			totalAlch += J.lng(resolved, "alchTotal", 0);
			totalCount += qty;
			Map<String, Object> item = new LinkedHashMap<>();
			item.put("item_id", iid);
			item.put("quantity", qty);
			item.put("name", resolved.get("name"));
			item.put("unit_value", resolved.get("unitValue"));
			item.put("alch_value", resolved.get("alchValue"));
			items.add(item);
		}
		Map<String, Object> snapshot = new LinkedHashMap<>();
		snapshot.put("captured_at", capturedAt);
		snapshot.put("fingerprint", fingerprint);
		snapshot.put("items", items);
		snapshot.put("total_value", totalValue);
		snapshot.put("total_alch", totalAlch);
		snapshot.put("item_count", totalCount);
		snapshot.put("unique_items", items.size());
		return snapshot;
	}

	public Map<String, Object> getBank(String username)
	{
		Map<String, Object> row = db.getProfile(username.toLowerCase());
		if (row == null)
		{
			throw ApiException.notFound("No profile found for " + username);
		}
		long profileId = J.lng(row, "id", 0);
		List<Map<String, Object>> rawItems = db.getBankItems(profileId);
		List<Map<String, Object>> snapshots = db.getBankSnapshots(profileId, 400);
		Map<String, Object> latest = snapshots.isEmpty() ? null : snapshots.get(snapshots.size() - 1);
		List<Map<String, Object>> items = new ArrayList<>();
		long totalValue = 0;
		long totalAlch = 0;
		long totalQuantity = 0;
		for (Map<String, Object> item : rawItems)
		{
			int iid = (int) J.lng(item, "item_id", 0);
			Map<String, Object> resolved = resolveItem(iid, J.lng(item, "quantity", 0), J.str(item, "name"), J.lng(item, "unit_value", 0), J.lng(item, "alch_value", 0));
			items.add(resolved);
			totalValue += J.lng(resolved, "value", 0);
			totalAlch += J.lng(resolved, "alchTotal", 0);
			totalQuantity += J.lng(resolved, "quantity", 0);
		}
		items.sort((a, b) ->
		{
			int c = Long.compare(J.lng(b, "value", 0), J.lng(a, "value", 0));
			if (c != 0)
			{
				return c;
			}
			return J.str(a, "name", "").toLowerCase().compareTo(J.str(b, "name", "").toLowerCase());
		});
		List<Map<String, Object>> topHoldings = new ArrayList<>();
		for (int i = 0; i < Math.min(6, items.size()); i++)
		{
			Map<String, Object> item = items.get(i);
			Map<String, Object> hold = new LinkedHashMap<>();
			hold.put("id", item.get("id"));
			hold.put("name", item.get("name"));
			hold.put("quantity", item.get("quantity"));
			hold.put("value", item.get("value"));
			double share = totalValue > 0 ? Math.round(J.dbl(item, "value", 0) / totalValue * 10000.0) / 100.0 : 0.0;
			hold.put("share", share);
			topHoldings.add(hold);
		}
		List<Map<String, Object>> history = new ArrayList<>();
		for (Map<String, Object> snap : snapshots)
		{
			Map<String, Object> point = new LinkedHashMap<>();
			point.put("capturedAt", J.str(snap, "captured_at"));
			point.put("totalValue", J.lng(snap, "total_value", 0));
			point.put("totalAlch", J.lng(snap, "total_alch", 0));
			point.put("uniqueItems", J.lng(snap, "unique_items", 0));
			point.put("itemCount", J.lng(snap, "item_count", 0));
			history.add(point);
		}
		Map<String, Object> totals = new LinkedHashMap<>();
		totals.put("value", totalValue);
		totals.put("alch", totalAlch);
		totals.put("items", totalQuantity);
		totals.put("uniqueItems", items.size());
		totals.put("slots", items.size());
		Map<String, Object> response = new LinkedHashMap<>();
		response.put("username", J.str(row, "username", username));
		response.put("exists", !items.isEmpty());
		response.put("updatedAt", latest != null ? latest.get("captured_at") : null);
		response.put("totals", totals);
		response.put("items", items);
		response.put("topHoldings", topHoldings);
		response.put("history", history);
		response.put("prices", prices.status());
		return response;
	}

	// ------------------------------------------------------------------------- XP
	public Map<String, Object> getXp(String username, String rangeKey)
	{
		if (!XP_RANGES.containsKey(rangeKey))
		{
			throw ApiException.validation("range must be one of 24h, 7d, 30d, all", "range");
		}
		Map<String, Object> row = db.getProfile(username.toLowerCase());
		if (row == null)
		{
			throw ApiException.notFound("No profile found for " + username);
		}
		long profileId = J.lng(row, "id", 0);
		List<Map<String, Object>> snapshots = db.getXpSnapshots(profileId);
		Map<String, Object> rawSkills;
		try
		{
			rawSkills = J.asMap(J.plain(J.parse(J.str(row, "skills_json", "{}"))));
		}
		catch (RuntimeException e)
		{
			rawSkills = Map.of();
		}
		if (rawSkills == null)
		{
			rawSkills = Map.of();
		}
		Map<String, Long> currentSkills = new LinkedHashMap<>();
		long currentTotalXp = 0;
		int currentTotalLevel = 0;
		for (String skill : game.skills)
		{
			long xp = J.lng(rawSkills, skill, 0);
			currentSkills.put(skill, xp);
			currentTotalXp += xp;
			currentTotalLevel += Xp.levelFromXp(xp);
		}
		String currentAt = J.str(row, "updated_at", J.utcNow());
		Instant currentDt = J.parseInstant(currentAt);
		if (currentDt == null)
		{
			currentDt = Instant.now();
		}
		Long rangeSeconds = XP_RANGES.get(rangeKey);
		Instant cutoffDt = rangeSeconds != null ? currentDt.minusSeconds(rangeSeconds) : null;

		boolean hasHistory = !snapshots.isEmpty();
		List<Map<String, Object>> eligible = new ArrayList<>();
		for (Map<String, Object> snap : snapshots)
		{
			Instant recorded = J.parseInstant(J.str(snap, "recorded_at"));
			if (recorded != null && !recorded.isAfter(currentDt))
			{
				eligible.add(snap);
			}
		}
		Map<String, Object> baseline = null;
		if (!eligible.isEmpty())
		{
			if (cutoffDt == null)
			{
				baseline = eligible.get(0);
			}
			else
			{
				Map<String, Object> before = null;
				for (Map<String, Object> snap : eligible)
				{
					Instant recorded = J.parseInstant(J.str(snap, "recorded_at"));
					if (recorded != null && !recorded.isAfter(cutoffDt))
					{
						before = snap;
					}
				}
				baseline = before != null ? before : eligible.get(0);
			}
		}
		Map<String, Long> baselineSkills = new LinkedHashMap<>();
		String baselineAt = currentAt;
		Instant baselineDt = currentDt;
		if (baseline != null)
		{
			Map<String, Object> baseMap = baseline.get("skills") instanceof Map<?, ?> m ? castMap(m) : Map.of();
			for (String skill : game.skills)
			{
				baselineSkills.put(skill, J.lng(baseMap, skill, 0));
			}
			baselineAt = J.str(baseline, "recorded_at", currentAt);
			Instant parsed = J.parseInstant(baselineAt);
			baselineDt = parsed != null ? parsed : currentDt;
		}
		else
		{
			baselineSkills.putAll(currentSkills);
		}
		double trackedSeconds = Math.max(0.0, (currentDt.toEpochMilli() - baselineDt.toEpochMilli()) / 1000.0);

		List<Map<String, Object>> skillsOut = new ArrayList<>();
		long totalGain = 0;
		int totalLevelGain = 0;
		for (String skill : game.skills)
		{
			long curXp = currentSkills.get(skill);
			long baseXp = baselineSkills.getOrDefault(skill, 0L);
			long gain = Math.max(0, curXp - baseXp);
			int baseLevel = Xp.levelFromXp(baseXp);
			int curLevel = Xp.levelFromXp(curXp);
			int levelGain = Math.max(0, curLevel - baseLevel);
			totalGain += gain;
			totalLevelGain += levelGain;
			Map<String, Object> entry = new LinkedHashMap<>();
			entry.put("name", skill);
			entry.put("xp", curXp);
			entry.put("level", curLevel);
			entry.put("virtualLevel", Xp.virtualLevelFromXp(curXp));
			entry.put("baselineXp", baseXp);
			entry.put("gainedXp", gain);
			entry.put("gainedLevels", levelGain);
			entry.put("share", 0.0);
			entry.put("perDay", trackedSeconds > 0 ? (long) (gain / (trackedSeconds / 86400.0)) : 0L);
			skillsOut.add(entry);
		}
		for (Map<String, Object> entry : skillsOut)
		{
			double share = totalGain > 0 ? Math.round(J.dbl(entry, "gainedXp", 0) / totalGain * 10000.0) / 100.0 : 0.0;
			entry.put("share", share);
		}
		Map<String, Object> topSkill = null;
		for (Map<String, Object> entry : skillsOut)
		{
			if (topSkill == null
				|| J.lng(entry, "gainedXp", 0) > J.lng(topSkill, "gainedXp", 0)
				|| (J.lng(entry, "gainedXp", 0) == J.lng(topSkill, "gainedXp", 0) && J.lng(entry, "xp", 0) > J.lng(topSkill, "xp", 0)))
			{
				topSkill = entry;
			}
		}

		List<Map<String, Object>> points = new ArrayList<>();
		Set<String> seenTimes = new HashSet<>();
		for (Map<String, Object> snap : eligible)
		{
			String recordedAtStr = J.str(snap, "recorded_at");
			Instant recorded = J.parseInstant(recordedAtStr);
			if (cutoffDt != null && recorded != null && recorded.isBefore(cutoffDt) && snap != baseline)
			{
				continue;
			}
			if (snap == baseline || cutoffDt == null || recorded == null || !recorded.isBefore(cutoffDt))
			{
				if (seenTimes.add(recordedAtStr))
				{
					points.add(timelinePoint(recordedAtStr, J.lng(snap, "total_xp", 0), J.lng(snap, "total_level", 0)));
				}
			}
		}
		if (baseline != null)
		{
			String baselineRecorded = J.str(baseline, "recorded_at");
			if (seenTimes.add(baselineRecorded))
			{
				points.add(0, timelinePoint(baselineRecorded, J.lng(baseline, "total_xp", 0), J.lng(baseline, "total_level", 0)));
			}
		}
		if (!seenTimes.contains(currentAt) || !points.isEmpty())
		{
			points.add(timelinePoint(currentAt, currentTotalXp, currentTotalLevel));
		}
		points.sort(Comparator.comparing(p -> J.str(p, "at", "")));
		if (points.size() > MAX_TIMELINE_POINTS)
		{
			double step = (points.size() - 1) / (double) (MAX_TIMELINE_POINTS - 1);
			List<Map<String, Object>> sampled = new ArrayList<>();
			for (int i = 0; i < MAX_TIMELINE_POINTS; i++)
			{
				int idx = (int) Math.min(points.size() - 1, Math.round(i * step));
				sampled.add(points.get(idx));
			}
			points = sampled;
		}
		List<Map<String, Object>> deduped = new ArrayList<>();
		for (Map<String, Object> point : points)
		{
			if (!deduped.isEmpty() && J.str(deduped.get(deduped.size() - 1), "at", "").equals(J.str(point, "at", "")))
			{
				deduped.set(deduped.size() - 1, point);
			}
			else
			{
				deduped.add(point);
			}
		}

		double days = trackedSeconds / 86400.0;
		Map<String, Object> gains = new LinkedHashMap<>();
		gains.put("totalXp", totalGain);
		gains.put("totalLevels", totalLevelGain);
		gains.put("perDay", days > 0 ? (long) (totalGain / days) : 0L);
		gains.put("perHour", trackedSeconds > 0 ? (long) (totalGain / (trackedSeconds / 3600.0)) : 0L);
		gains.put("topSkill", topSkill != null && J.lng(topSkill, "gainedXp", 0) > 0 ? topSkill.get("name") : null);

		long baselineTotalXp = 0;
		long baselineTotalLevel = 0;
		for (long xp : baselineSkills.values())
		{
			baselineTotalXp += xp;
			baselineTotalLevel += Xp.levelFromXp(xp);
		}
		Map<String, Object> response = new LinkedHashMap<>();
		response.put("username", J.str(row, "username", username));
		response.put("range", rangeKey);
		response.put("hasHistory", hasHistory && trackedSeconds > 0);
		response.put("effectiveSince", baselineAt);
		response.put("currentAt", currentAt);
		response.put("trackedSeconds", (long) trackedSeconds);
		response.put("baseline", J.map("totalXp", baselineTotalXp, "totalLevel", baselineTotalLevel));
		response.put("current", J.map("totalXp", currentTotalXp, "totalLevel", currentTotalLevel));
		response.put("gains", gains);
		response.put("skills", skillsOut);
		response.put("timeline", deduped);
		response.put("snapshotCount", snapshots.size());
		return response;
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> castMap(Map<?, ?> m)
	{
		return (Map<String, Object>) m;
	}

	private static Map<String, Object> timelinePoint(String at, long totalXp, long totalLevel)
	{
		Map<String, Object> point = new LinkedHashMap<>();
		point.put("at", at);
		point.put("totalXp", totalXp);
		point.put("totalLevel", totalLevel);
		return point;
	}

	// ------------------------------------------------------------------ equipment
	public static final class EquipmentResult
	{
		public List<Map<String, Object>> slots = new ArrayList<>();
		public long totalValue;
	}

	public EquipmentResult buildEquipment(Map<String, Object> row)
	{
		EquipmentResult result = new EquipmentResult();
		Map<String, Object> raw = new LinkedHashMap<>();
		try
		{
			Object parsed = J.plain(J.parse(J.str(row, "equipment_json", "{}")));
			if (parsed instanceof Map<?, ?> m)
			{
				raw = castMap(m);
			}
		}
		catch (RuntimeException ignored)
		{
		}
		for (String[] slotDef : EQUIPMENT_SLOTS)
		{
			String key = slotDef[0];
			String label = slotDef[1];
			Object entry = raw.get(key);
			Integer itemId = null;
			Map<String, Object> resolved = null;
			String fallbackName = null;
			long fallbackUnit = 0;
			long fallbackAlch = 0;
			if (entry instanceof Map<?, ?> m)
			{
				Map<String, Object> em = castMap(m);
				long rawId = em.containsKey("itemId") ? J.lng(em, "itemId", 0) : J.lng(em, "item_id", 0);
				itemId = rawId != 0 ? (int) rawId : null;
				fallbackName = J.str(em, "name");
				fallbackUnit = J.lng(em, "unitValue", 0);
				fallbackAlch = J.lng(em, "alch", 0);
			}
			else if (entry instanceof Number n)
			{
				long v = n.longValue();
				itemId = v != 0 ? (int) v : null;
			}
			if (itemId != null && itemId > 0)
			{
				resolved = resolveItem(itemId, 1, fallbackName, fallbackUnit, fallbackAlch);
				result.totalValue += J.lng(resolved, "value", 0);
			}
			Map<String, Object> slot = new LinkedHashMap<>();
			slot.put("slot", key);
			slot.put("label", label);
			slot.put("itemId", itemId);
			slot.put("name", resolved != null ? resolved.get("name") : null);
			slot.put("unitValue", resolved != null ? resolved.get("unitValue") : 0);
			slot.put("value", resolved != null ? resolved.get("value") : 0);
			slot.put("alchValue", resolved != null ? resolved.get("alchValue") : 0);
			slot.put("priceKnown", resolved != null && Boolean.TRUE.equals(resolved.get("priceKnown")));
			result.slots.add(slot);
		}
		return result;
	}

	// ------------------------------------------------------------------ summary
	public Map<String, Object> summaryForProfile(long profileId, long equipmentValue)
	{
		List<Map<String, Object>> events = db.getLootEvents(profileId);
		List<Map<String, Object>> historyRows = db.getLootHistory(profileId);
		Map<String, Map<String, Object>> liveTotals = aggregateLiveEvents(events);
		Map<String, Map<String, Object>> historyByKey = new LinkedHashMap<>();
		for (Map<String, Object> h : historyRows)
		{
			historyByKey.put(J.str(h, "source_key", ""), h);
		}
		Set<String> keys = new HashSet<>(liveTotals.keySet());
		keys.addAll(historyByKey.keySet());
		long lootValue = 0;
		long lootKills = 0;
		for (String key : keys)
		{
			Map<String, Object> hist = historyByKey.get(key);
			Map<String, Object> live = liveTotals.get(key);
			long kills = hist != null ? J.lng(hist, "kills", 0) : 0;
			Map<Integer, Long> itemsQty = new LinkedHashMap<>();
			if (hist != null)
			{
				itemsAdd(itemsQty, hist.get("items"));
				long baseKills = J.lng(hist, "baseline_live_kills", 0);
				Map<Integer, Long> baseItems = new LinkedHashMap<>();
				if (hist.get("baseline_live_items") instanceof Map<?, ?> m)
				{
					for (Map.Entry<?, ?> e : m.entrySet())
					{
						try
						{
							baseItems.put(Integer.parseInt(String.valueOf(e.getKey())), e.getValue() instanceof Number n ? n.longValue() : 0L);
						}
						catch (NumberFormatException ignored)
						{
						}
					}
				}
				if (live != null)
				{
					Map<Integer, Long> liveQty = liveItems(live);
					kills += Math.max(0, J.lng(live, "kills", 0) - baseKills);
					Set<Integer> ids = new HashSet<>(liveQty.keySet());
					ids.addAll(baseItems.keySet());
					for (int id : ids)
					{
						long delta = liveQty.getOrDefault(id, 0L) - baseItems.getOrDefault(id, 0L);
						if (delta > 0)
						{
							itemsQty.merge(id, delta, Long::sum);
						}
					}
				}
			}
			else if (live != null)
			{
				kills = J.lng(live, "kills", 0);
				liveItems(live).forEach((id, qty) -> itemsQty.merge(id, qty, Long::sum));
			}
			lootKills += kills;
			for (Map.Entry<Integer, Long> e : itemsQty.entrySet())
			{
				lootValue += prices.price(e.getKey(), 0) * e.getValue();
			}
		}
		long bankValue = 0;
		long bankAlch = 0;
		long bankQty = 0;
		List<Map<String, Object>> bankItems = db.getBankItems(profileId);
		for (Map<String, Object> item : bankItems)
		{
			int iid = (int) J.lng(item, "item_id", 0);
			long qty = J.lng(item, "quantity", 0);
			bankValue += prices.price(iid, J.lng(item, "unit_value", 0)) * qty;
			bankAlch += prices.alch(iid, J.lng(item, "alch_value", 0)) * qty;
			bankQty += qty;
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("lootValue", lootValue);
		out.put("lootKills", lootKills);
		out.put("lootSources", keys.size());
		out.put("bankValue", bankValue);
		out.put("bankAlch", bankAlch);
		out.put("bankUniqueItems", bankItems.size());
		out.put("bankItems", bankQty);
		out.put("equipmentValue", equipmentValue);
		return out;
	}
}
