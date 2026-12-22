package net.runelite.client.plugins.runesync.server;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** Strict validation of plugin sync payloads. */
public final class Validation
{
	public static final Pattern USERNAME_RE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9 _-]{0,11}$");
	public static final Pattern TOKEN_RE = Pattern.compile("^[A-Za-z0-9_.:-]{1,64}$");
	public static final Pattern EVENT_ID_RE = Pattern.compile("^[A-Za-z0-9_.:-]{8,64}$");
	public static final Pattern CONTROL_RE = Pattern.compile("[\\x00-\\x1f\\x7f]");

	public static final int MAX_ITEMS = 2000;
	public static final int MAX_ACTIVITY_DROPS = 100;
	public static final long MAX_VALUABLE_VALUE = 2_147_483_647L;
	public static final long MAX_TRACKER_ITEM_VALUE = 1_000_000_000_000L;
	public static final int MAX_LOOT_EVENTS = 200;
	public static final int MAX_LOOT_HISTORY = 500;
	public static final int MAX_LOOT_EVENT_ITEMS = 80;
	public static final int MAX_BANK_ITEMS = 1500;
	public static final Set<String> EQUIPMENT_SLOT_KEYS = Set.of("head", "cape", "amulet", "weapon", "body", "shield", "arms", "legs", "gloves", "boots", "ring", "ammo");
	public static final Set<String> SOURCE_TYPES = Set.of("NPC", "EVENT", "PICKPOCKET", "PLAYER", "UNKNOWN");

	private Validation()
	{
	}

	private static boolean isInt(JsonNode v)
	{
		return v != null && v.isIntegralNumber();
	}

	private static boolean isNumber(JsonNode v)
	{
		return v != null && v.isNumber();
	}

	private static int intInRange(JsonNode v, String field, int low, int high)
	{
		if (!isInt(v))
		{
			throw ApiException.validation(field + " must be an integer", field);
		}
		long value = v.asLong();
		if (value < low || value > high)
		{
			throw ApiException.validation(field + " must be between " + low + " and " + high, field);
		}
		return (int) value;
	}

	private static long longInRange(JsonNode v, String field, long low, long high)
	{
		if (!isInt(v))
		{
			throw ApiException.validation(field + " must be an integer", field);
		}
		long value = v.asLong();
		if (value < low || value > high)
		{
			throw ApiException.validation(field + " must be between " + low + " and " + high, field);
		}
		return value;
	}

	private static String cleanText(JsonNode v, String field, int maxLen)
	{
		if (v == null || !v.isTextual())
		{
			throw ApiException.validation(field + " must be a string", field);
		}
		String cleaned = CONTROL_RE.matcher(v.asText()).replaceAll("").trim();
		if (cleaned.length() > maxLen)
		{
			throw ApiException.validation(field + " must be at most " + maxLen + " characters", field);
		}
		return cleaned;
	}

	private static String optionalText(JsonNode v, String field, int maxLen)
	{
		if (v == null || v.isNull())
		{
			return null;
		}
		String cleaned = cleanText(v, field, maxLen);
		return cleaned.isEmpty() ? null : cleaned;
	}

	private static Integer parseKey(JsonNode key)
	{
		String text = key.asText().trim();
		if (text.isEmpty())
		{
			return null;
		}
		String digits = text.startsWith("-") ? text.substring(1) : text;
		if (digits.isEmpty() || !digits.chars().allMatch(Character::isDigit))
		{
			return null;
		}
		try
		{
			return Integer.parseInt(text);
		}
		catch (NumberFormatException e)
		{
			return null;
		}
	}

	public static String[] validateUsername(JsonNode value)
	{
		if (value == null || !value.isTextual())
		{
			throw ApiException.validation("username is required", "username");
		}
		String username = value.asText().trim();
		if (username.isEmpty() || username.length() > 12 || !USERNAME_RE.matcher(username).matches())
		{
			throw ApiException.validation("username must be 1-12 characters: letters, digits, spaces, '_' or '-'", "username");
		}
		return new String[]{username, username.toLowerCase()};
	}

	public static Payload validate(JsonNode raw, GameData game)
	{
		if (raw == null || !raw.isObject())
		{
			throw ApiException.validation("Request body must be a JSON object", null);
		}
		if (raw.size() > 50)
		{
			throw ApiException.validation("Request body has too many top-level fields", null);
		}
		Payload p = new Payload();
		List<String> warnings = p.warnings;

		String[] un = validateUsername(raw.get("username"));
		p.username = un[0];
		p.usernameKey = un[1];

		JsonNode accountTypeNode = raw.get("accountType");
		int accountType = accountTypeNode == null || accountTypeNode.isNull() ? 0 : intInRange(accountTypeNode, "accountType", 0, 7);
		JsonNode hardcoreRaw = raw.get("hardcoreMain");
		int hardcoreMain = hardcoreRaw == null || hardcoreRaw.isNull() ? 0 : intInRange(hardcoreRaw, "hardcoreMain", 0, 1);
		p.accountType = GameData.resolveAccountType(accountType, hardcoreMain);

		JsonNode clanRaw = raw.get("clan");
		if (clanRaw != null && !clanRaw.isNull())
		{
			if (!clanRaw.isObject())
			{
				throw ApiException.validation("clan must be an object or null", "clan");
			}
			String clanName = cleanText(clanRaw.has("name") ? clanRaw.get("name") : J.M.nullNode(), "clan.name", 32);
			if (!clanName.isEmpty())
			{
				Map<String, Object> clan = new LinkedHashMap<>();
				clan.put("name", clanName);
				clan.put("rank", intInRange(clanRaw.has("rank") ? clanRaw.get("rank") : J.M.getNodeFactory().numberNode(0), "clan.rank", -1, 100_000));
				clan.put("icon", intInRange(clanRaw.has("icon") ? clanRaw.get("icon") : J.M.getNodeFactory().numberNode(-1), "clan.icon", -1, 100_000));
				clan.put("title", cleanText(clanRaw.has("title") ? clanRaw.get("title") : J.M.getNodeFactory().textNode(""), "clan.title", 32));
				p.clan = clan;
			}
		}
		p.groupName = optionalText(raw.get("groupName"), "groupName", 32);
		JsonNode gimRaw = raw.get("gimGroupSize");
		p.gimGroupSize = gimRaw == null || gimRaw.isNull() ? null : intInRange(gimRaw, "gimGroupSize", 0, 5);

		JsonNode eventSourceRaw = raw.get("eventSource");
		if (eventSourceRaw != null && eventSourceRaw.isTextual() && TOKEN_RE.matcher(eventSourceRaw.asText()).matches())
		{
			p.eventSource = eventSourceRaw.asText();
		}
		p.clientVersion = optionalText(raw.get("clientVersion"), "clientVersion", 32);
		p.syncId = optionalText(raw.get("syncId"), "syncId", 64);
		if (p.syncId != null && !p.syncId.matches("[A-Za-z0-9_.:-]{8,64}"))
		{
			throw ApiException.validation("syncId has an invalid format", "syncId");
		}

		// --- skills -----------------------------------------------------------
		JsonNode skillsRaw = raw.get("skills");
		if (skillsRaw == null || !skillsRaw.isObject() || skillsRaw.isEmpty())
		{
			throw ApiException.validation("skills must be a non-empty object of skill name to XP", "skills");
		}
		if (skillsRaw.size() > 64)
		{
			throw ApiException.validation("skills has too many entries", "skills");
		}
		for (String skill : game.skills)
		{
			p.skills.put(skill, 0);
		}
		boolean seenSkill = false;
		Iterator<Map.Entry<String, JsonNode>> sit = skillsRaw.fields();
		while (sit.hasNext())
		{
			Map.Entry<String, JsonNode> e = sit.next();
			if (!p.skills.containsKey(e.getKey()))
			{
				warnings.add("ignored unknown skill '" + e.getKey() + "'");
				continue;
			}
			p.skills.put(e.getKey(), intInRange(e.getValue(), "skills." + e.getKey(), 0, Xp.MAX_SKILL_XP));
			seenSkill = true;
		}
		if (!seenSkill)
		{
			throw ApiException.validation("skills contains no known skills", "skills");
		}

		// --- quests -----------------------------------------------------------
		JsonNode questsRaw = raw.get("quests");
		if (questsRaw != null && !questsRaw.isNull())
		{
			if (!questsRaw.isObject())
			{
				throw ApiException.validation("quests must be an object of quest id to state", "quests");
			}
			if (questsRaw.size() > 2000)
			{
				throw ApiException.validation("quests has too many entries", "quests");
			}
			Iterator<Map.Entry<String, JsonNode>> qit = questsRaw.fields();
			while (qit.hasNext())
			{
				Map.Entry<String, JsonNode> e = qit.next();
				Integer questId = parseKey(J.M.getNodeFactory().textNode(e.getKey()));
				if (questId == null)
				{
					throw ApiException.validation("quests keys must be numeric quest ids", "quests");
				}
				int state = intInRange(e.getValue(), "quests." + questId, 0, 2);
				if (!game.questsById.containsKey(questId))
				{
					continue;
				}
				p.quests.put(String.valueOf(questId), state);
			}
		}

		// --- achievement diaries ---------------------------------------------
		JsonNode diariesRaw = raw.get("achievementDiaryTiers");
		if (diariesRaw != null && !diariesRaw.isNull())
		{
			if (!diariesRaw.isArray())
			{
				throw ApiException.validation("achievementDiaryTiers must be an array", "achievementDiaryTiers");
			}
			if (diariesRaw.size() > 200)
			{
				throw ApiException.validation("achievementDiaryTiers has too many entries", "achievementDiaryTiers");
			}
			Map<String, Map<String, Object>> diaryMap = new TreeMap<>();
			for (int i = 0; i < diariesRaw.size(); i++)
			{
				JsonNode entry = diariesRaw.get(i);
				if (!entry.isObject())
				{
					throw ApiException.validation("achievementDiaryTiers[" + i + "] must be an object", "achievementDiaryTiers");
				}
				int areaId = intInRange(entry.get("areaId"), "achievementDiaryTiers[" + i + "].areaId", 0, 1000);
				int tierIndex = intInRange(entry.get("tierIndex"), "achievementDiaryTiers[" + i + "].tierIndex", 0, 3);
				int completed = intInRange(entry.get("completedCount"), "achievementDiaryTiers[" + i + "].completedCount", 0, 1000);
				Integer maxTasks = game.diaryTasks(areaId, tierIndex);
				if (maxTasks == null)
				{
					warnings.add("ignored unknown achievement diary area " + areaId);
					continue;
				}
				if (completed > maxTasks)
				{
					throw ApiException.validation("achievementDiaryTiers[" + i + "].completedCount cannot exceed " + maxTasks, "achievementDiaryTiers");
				}
				diaryMap.put(String.format("%04d:%d", areaId, tierIndex), J.map("areaId", areaId, "tierIndex", tierIndex, "completedCount", completed));
			}
			p.diaries.addAll(diaryMap.values());
		}

		// --- combat achievement varps ---------------------------------------
		Map<String, Long> caVarps = new LinkedHashMap<>();
		for (int varp : game.caVarps)
		{
			caVarps.put(String.valueOf(varp), 0L);
		}
		JsonNode varpsRaw = raw.get("combatAchievementVarps");
		if (varpsRaw != null && !varpsRaw.isNull())
		{
			if (!varpsRaw.isObject())
			{
				throw ApiException.validation("combatAchievementVarps must be an object", "combatAchievementVarps");
			}
			if (varpsRaw.size() > 200)
			{
				throw ApiException.validation("combatAchievementVarps has too many entries", "combatAchievementVarps");
			}
			Iterator<Map.Entry<String, JsonNode>> vit = varpsRaw.fields();
			while (vit.hasNext())
			{
				Map.Entry<String, JsonNode> e = vit.next();
				Integer varpId = parseKey(J.M.getNodeFactory().textNode(e.getKey()));
				if (varpId == null)
				{
					throw ApiException.validation("combatAchievementVarps keys must be numeric", "combatAchievementVarps");
				}
				if (!isInt(e.getValue()))
				{
					throw ApiException.validation("combatAchievementVarps." + e.getKey() + " must be an integer", "combatAchievementVarps");
				}
				long value = e.getValue().asLong();
				if (value < -2_147_483_648L || value > 4_294_967_295L)
				{
					throw ApiException.validation("combatAchievementVarps." + e.getKey() + " is out of range", "combatAchievementVarps");
				}
				if (game.caVarps.contains(varpId))
				{
					caVarps.put(String.valueOf(varpId), value & 0xFFFFFFFFL);
				}
			}
		}
		p.caVarps = caVarps;

		// --- kill counts / personal bests -----------------------------------
		p.killCounts = validateBossMapInt(raw.get("killCounts"), "killCounts", 500);
		p.personalBests = validatePersonalBests(raw.get("personalBests"));

		// --- collection log items -------------------------------------------
		JsonNode itemsRaw = raw.get("items");
		if (itemsRaw != null && !itemsRaw.isNull())
		{
			if (!itemsRaw.isObject())
			{
				throw ApiException.validation("items must be an object of item id to quantity", "items");
			}
			if (itemsRaw.size() > MAX_ITEMS + 2000)
			{
				throw ApiException.validation("items has too many entries", "items");
			}
			int ignored = 0;
			Iterator<Map.Entry<String, JsonNode>> iit = itemsRaw.fields();
			while (iit.hasNext())
			{
				Map.Entry<String, JsonNode> e = iit.next();
				Integer itemId = parseKey(J.M.getNodeFactory().textNode(e.getKey()));
				if (itemId == null)
				{
					throw ApiException.validation("items keys must be numeric item ids", "items");
				}
				if (!isInt(e.getValue()))
				{
					throw ApiException.validation("items." + e.getKey() + " must be an integer quantity", "items");
				}
				int qty = e.getValue().asInt();
				if (qty <= 0)
				{
					continue;
				}
				if (qty > 1_000_000)
				{
					throw ApiException.validation("items." + e.getKey() + " quantity is too large", "items");
				}
				if (!game.clogItems.containsKey(itemId))
				{
					ignored++;
					continue;
				}
				if (p.items.size() >= MAX_ITEMS && !p.items.containsKey(itemId))
				{
					throw ApiException.validation("items has too many known entries", "items");
				}
				p.items.put(itemId, qty);
			}
			if (ignored > 0)
			{
				warnings.add("ignored " + ignored + " collection log item(s) not in the game-data snapshot");
			}
		}

		// --- valuable drops (legacy direct path) ----------------------------
		JsonNode dropsRaw = raw.get("valuableDrops");
		if (dropsRaw != null && !dropsRaw.isNull())
		{
			if (!dropsRaw.isArray())
			{
				throw ApiException.validation("valuableDrops must be an array", "valuableDrops");
			}
			if (dropsRaw.size() > MAX_ACTIVITY_DROPS)
			{
				throw ApiException.validation("valuableDrops may contain at most " + MAX_ACTIVITY_DROPS + " entries", "valuableDrops");
			}
			for (int i = 0; i < dropsRaw.size(); i++)
			{
				JsonNode entry = dropsRaw.get(i);
				if (!entry.isObject())
				{
					throw ApiException.validation("valuableDrops[" + i + "] must be an object", "valuableDrops");
				}
				int itemId = intInRange(entry.get("itemId"), "valuableDrops[" + i + "].itemId", 0, 10_000_000);
				int value = (int) longInRange(entry.get("value"), "valuableDrops[" + i + "].value", 0, MAX_VALUABLE_VALUE);
				int quantity = entry.has("quantity") ? intInRange(entry.get("quantity"), "valuableDrops[" + i + "].quantity", 1, 10_000) : 1;
				if (value < 1_000_000)
				{
					continue;
				}
				p.valuableDrops.add(J.map("itemId", itemId, "value", value, "quantity", quantity));
			}
		}

		p.equipment = validateEquipment(raw.get("equipment"), warnings);
		p.lootEvents = validateLootEvents(raw.get("lootEvents"), warnings);
		p.lootHistory = validateLootHistory(raw.get("lootHistory"), warnings);
		p.bank = validateBank(raw.get("bank"), warnings);
		return p;
	}

	private static List<Map<String, Object>> validateTrackerItems(JsonNode raw, String fieldName, int maxEntries, boolean allowMeta)
	{
		List<Map<String, Object>> result = new ArrayList<>();
		if (raw == null || raw.isNull())
		{
			throw ApiException.validation(fieldName + " must be an array of items", fieldName);
		}
		if (raw.isObject())
		{
			if (raw.size() > maxEntries)
			{
				throw ApiException.validation(fieldName + " has too many entries", fieldName);
			}
			Iterator<Map.Entry<String, JsonNode>> it = raw.fields();
			while (it.hasNext())
			{
				Map.Entry<String, JsonNode> e = it.next();
				Integer itemId = parseKey(J.M.getNodeFactory().textNode(e.getKey()));
				if (itemId == null || itemId <= 0 || itemId > 10_000_000)
				{
					throw ApiException.validation(fieldName + " keys must be valid item ids", fieldName);
				}
				if (!isInt(e.getValue()))
				{
					throw ApiException.validation(fieldName + "." + e.getKey() + " must be an integer quantity", fieldName);
				}
				int qty = e.getValue().asInt();
				if (qty <= 0)
				{
					continue;
				}
				if (qty > 1_000_000_000)
				{
					throw ApiException.validation(fieldName + "." + e.getKey() + " quantity is too large", fieldName);
				}
				result.add(J.map("id", itemId, "quantity", qty));
			}
			return result;
		}
		if (!raw.isArray())
		{
			throw ApiException.validation(fieldName + " must be an array of items", fieldName);
		}
		if (raw.size() > maxEntries)
		{
			throw ApiException.validation(fieldName + " has too many entries", fieldName);
		}
		for (int i = 0; i < raw.size(); i++)
		{
			JsonNode entry = raw.get(i);
			if (!entry.isObject())
			{
				throw ApiException.validation(fieldName + "[" + i + "] must be an object", fieldName);
			}
			JsonNode idNode = entry.has("id") ? entry.get("id") : entry.get("itemId");
			int itemId = intInRange(idNode, fieldName + "[" + i + "].id", 1, 10_000_000);
			JsonNode qtyNode = entry.has("quantity") ? entry.get("quantity") : entry.get("qty");
			int quantity = intInRange(qtyNode, fieldName + "[" + i + "].quantity", 1, 1_000_000_000);
			Map<String, Object> item = J.map("id", itemId, "quantity", quantity);
			if (allowMeta)
			{
				if (entry.has("name") && !entry.get("name").isNull())
				{
					String name = cleanText(entry.get("name"), fieldName + "[" + i + "].name", 80);
					if (!name.isEmpty())
					{
						item.put("name", name);
					}
				}
				if (entry.has("unitValue") && !entry.get("unitValue").isNull())
				{
					item.put("unitValue", (int) Math.min(Integer.MAX_VALUE, longInRange(entry.get("unitValue"), fieldName + "[" + i + "].unitValue", 0, MAX_TRACKER_ITEM_VALUE)));
				}
				if (entry.has("alch") && !entry.get("alch").isNull())
				{
					item.put("alch", intInRange(entry.get("alch"), fieldName + "[" + i + "].alch", 0, 2_147_483_647));
				}
			}
			result.add(item);
		}
		return result;
	}

	private static Map<String, Map<String, Object>> validateEquipment(JsonNode raw, List<String> warnings)
	{
		if (raw == null || raw.isNull())
		{
			return null;
		}
		List<JsonNode> entries = new ArrayList<>();
		if (raw.isObject())
		{
			Iterator<Map.Entry<String, JsonNode>> it = raw.fields();
			while (it.hasNext())
			{
				Map.Entry<String, JsonNode> e = it.next();
				com.fasterxml.jackson.databind.node.ObjectNode entry = J.obj();
				if (e.getValue().isObject())
				{
					e.getValue().fields().forEachRemaining(f -> entry.set(f.getKey(), f.getValue()));
				}
				else
				{
					entry.set("itemId", e.getValue());
				}
				entry.put("slot", e.getKey());
				entries.add(entry);
			}
		}
		else if (raw.isArray())
		{
			raw.forEach(entries::add);
		}
		else
		{
			throw ApiException.validation("equipment must be an array of equipped items", "equipment");
		}
		if (entries.size() > 40)
		{
			throw ApiException.validation("equipment has too many entries", "equipment");
		}
		Map<String, Map<String, Object>> equipment = new LinkedHashMap<>();
		for (int i = 0; i < entries.size(); i++)
		{
			JsonNode entry = entries.get(i);
			if (!entry.isObject())
			{
				throw ApiException.validation("equipment[" + i + "] must be an object", "equipment");
			}
			JsonNode slotNode = entry.get("slot");
			if (slotNode == null || !slotNode.isTextual())
			{
				throw ApiException.validation("equipment[" + i + "].slot must be a string", "equipment");
			}
			String slotKey = slotNode.asText().trim().toLowerCase();
			JsonNode rawId = entry.has("itemId") ? entry.get("itemId") : entry.get("id");
			if (rawId == null || rawId.isNull() || (rawId.isIntegralNumber() && rawId.asLong() == 0L))
			{
				continue;
			}
			if (!EQUIPMENT_SLOT_KEYS.contains(slotKey))
			{
				warnings.add("ignored unknown equipment slot '" + slotNode.asText() + "'");
				continue;
			}
			int itemId = intInRange(rawId, "equipment[" + i + "].itemId", 1, 10_000_000);
			Map<String, Object> item = new LinkedHashMap<>();
			item.put("itemId", itemId);
			if (entry.has("name") && !entry.get("name").isNull())
			{
				String name = cleanText(entry.get("name"), "equipment[" + i + "].name", 80);
				if (!name.isEmpty())
				{
					item.put("name", name);
				}
			}
			if (entry.has("unitValue") && !entry.get("unitValue").isNull())
			{
				item.put("unitValue", (int) Math.min(Integer.MAX_VALUE, longInRange(entry.get("unitValue"), "equipment[" + i + "].unitValue", 0, MAX_TRACKER_ITEM_VALUE)));
			}
			if (entry.has("alch") && !entry.get("alch").isNull())
			{
				item.put("alch", intInRange(entry.get("alch"), "equipment[" + i + "].alch", 0, 2_147_483_647));
			}
			equipment.put(slotKey, item);
		}
		return equipment;
	}

	private static String validateSourceType(JsonNode value, String fieldName)
	{
		if (value == null || value.isNull())
		{
			return "NPC";
		}
		if (!value.isTextual())
		{
			throw ApiException.validation(fieldName + " must be a string", fieldName);
		}
		String normalized = value.asText().trim().toUpperCase();
		return SOURCE_TYPES.contains(normalized) ? normalized : "UNKNOWN";
	}

	private static List<Map<String, Object>> validateLootEvents(JsonNode raw, List<String> warnings)
	{
		List<Map<String, Object>> events = new ArrayList<>();
		if (raw == null || raw.isNull())
		{
			return events;
		}
		if (!raw.isArray())
		{
			throw ApiException.validation("lootEvents must be an array", "lootEvents");
		}
		if (raw.size() > MAX_LOOT_EVENTS)
		{
			throw ApiException.validation("lootEvents may contain at most " + MAX_LOOT_EVENTS + " entries", "lootEvents");
		}
		int totalItems = 0;
		for (int i = 0; i < raw.size(); i++)
		{
			JsonNode entry = raw.get(i);
			if (!entry.isObject())
			{
				throw ApiException.validation("lootEvents[" + i + "] must be an object", "lootEvents");
			}
			JsonNode sourceNode = entry.has("source") ? entry.get("source") : entry.get("name");
			String source = cleanText(sourceNode, "lootEvents[" + i + "].source", 100);
			if (source.isEmpty())
			{
				throw ApiException.validation("lootEvents[" + i + "].source is required", "lootEvents");
			}
			JsonNode eventIdNode = entry.get("eventId");
			String eventId = null;
			if (eventIdNode != null && !eventIdNode.isNull())
			{
				if (!eventIdNode.isTextual() || !EVENT_ID_RE.matcher(eventIdNode.asText()).matches())
				{
					throw ApiException.validation("lootEvents[" + i + "].eventId has an invalid format", "lootEvents");
				}
				eventId = eventIdNode.asText();
			}
			JsonNode itemsNode = entry.has("items") ? entry.get("items") : J.arr();
			List<Map<String, Object>> items = validateTrackerItems(itemsNode, "lootEvents[" + i + "].items", MAX_LOOT_EVENT_ITEMS, true);
			totalItems += items.size();
			if (totalItems > 2000)
			{
				throw ApiException.validation("lootEvents contain too many items in total", "lootEvents");
			}
			if (items.isEmpty())
			{
				warnings.add("dropped empty loot event for '" + source + "'");
				continue;
			}
			Map<String, Object> event = new LinkedHashMap<>();
			event.put("event_id", eventId);
			event.put("source", source);
			event.put("source_type", validateSourceType(entry.get("sourceType"), "lootEvents[" + i + "].sourceType"));
			event.put("combat_level", entry.has("combatLevel") ? intInRange(entry.get("combatLevel"), "lootEvents[" + i + "].combatLevel", -1, 10_000) : 0);
			event.put("amount", entry.has("amount") ? intInRange(entry.get("amount"), "lootEvents[" + i + "].amount", 1, 100_000) : 1);
			event.put("items", items);
			JsonNode created = entry.get("createdAt");
			event.put("created_at", created != null && !created.isNull() ? J.normalizeTimestamp(created.isTextual() ? created.asText() : null) : null);
			events.add(event);
		}
		return events;
	}

	private static List<Map<String, Object>> validateLootHistory(JsonNode raw, List<String> warnings)
	{
		List<Map<String, Object>> history = new ArrayList<>();
		if (raw == null || raw.isNull())
		{
			return history;
		}
		if (!raw.isArray())
		{
			throw ApiException.validation("lootHistory must be an array", "lootHistory");
		}
		if (raw.size() > MAX_LOOT_HISTORY)
		{
			throw ApiException.validation("lootHistory may contain at most " + MAX_LOOT_HISTORY + " entries", "lootHistory");
		}
		for (int i = 0; i < raw.size(); i++)
		{
			JsonNode entry = raw.get(i);
			if (!entry.isObject())
			{
				throw ApiException.validation("lootHistory[" + i + "] must be an object", "lootHistory");
			}
			JsonNode sourceNode = entry.has("source") ? entry.get("source") : entry.get("name");
			String source = cleanText(sourceNode, "lootHistory[" + i + "].source", 100);
			if (source.isEmpty())
			{
				throw ApiException.validation("lootHistory[" + i + "].source is required", "lootHistory");
			}
			int kills = entry.has("kills") ? intInRange(entry.get("kills"), "lootHistory[" + i + "].kills", 0, 1_000_000_000) : 0;
			JsonNode itemsNode = entry.has("items") ? entry.get("items") : J.arr();
			List<Map<String, Object>> items = validateTrackerItems(itemsNode, "lootHistory[" + i + "].items", 500, true);
			if (kills <= 0 && items.isEmpty())
			{
				warnings.add("dropped empty loot history entry for '" + source + "'");
				continue;
			}
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("source", source);
			row.put("source_type", validateSourceType(entry.get("sourceType"), "lootHistory[" + i + "].sourceType"));
			row.put("kills", kills);
			row.put("items", items);
			JsonNode first = entry.get("firstAt");
			JsonNode last = entry.get("lastAt");
			row.put("first_at", first != null && first.isTextual() && !first.asText().isEmpty() ? J.normalizeTimestamp(first.asText()) : null);
			row.put("last_at", last != null && last.isTextual() && !last.asText().isEmpty() ? J.normalizeTimestamp(last.asText()) : null);
			history.add(row);
		}
		return history;
	}

	private static Map<String, Object> validateBank(JsonNode raw, List<String> warnings)
	{
		if (raw == null || raw.isNull())
		{
			return null;
		}
		if (!raw.isObject())
		{
			throw ApiException.validation("bank must be an object", "bank");
		}
		JsonNode itemsNode = raw.has("items") ? raw.get("items") : J.arr();
		List<Map<String, Object>> items = validateTrackerItems(itemsNode, "bank.items", MAX_BANK_ITEMS, true);
		Map<Integer, Map<String, Object>> merged = new LinkedHashMap<>();
		for (Map<String, Object> item : items)
		{
			int id = J.integer(item, "id", 0);
			if (merged.containsKey(id))
			{
				long qty = J.lng(merged.get(id), "quantity", 0) + J.lng(item, "quantity", 0);
				merged.get(id).put("quantity", (int) Math.min(1_000_000_000L, qty));
			}
			else
			{
				merged.put(id, new LinkedHashMap<>(item));
			}
		}
		JsonNode allowEmpty = raw.get("allowEmpty");
		boolean allow = allowEmpty != null && !allowEmpty.isNull() && (allowEmpty.isBoolean() ? allowEmpty.asBoolean() : allowEmpty.isNumber() ? allowEmpty.asDouble() != 0 : allowEmpty.isTextual() && !allowEmpty.asText().isEmpty());
		if (merged.isEmpty() && !allow)
		{
			warnings.add("bank snapshot was empty and ignored");
			return null;
		}
		JsonNode captured = raw.get("capturedAt");
		String capturedAt = captured != null && captured.isTextual() && !captured.asText().isEmpty() ? J.normalizeTimestamp(captured.asText()) : null;
		Map<String, Object> bank = new LinkedHashMap<>();
		bank.put("items", new ArrayList<>(merged.values()));
		bank.put("captured_at", capturedAt);
		return bank;
	}

	private static Map<String, Integer> validateBossMapInt(JsonNode raw, String fieldName, int limit)
	{
		Map<String, Integer> result = new LinkedHashMap<>();
		if (raw == null || raw.isNull())
		{
			return result;
		}
		if (!raw.isObject())
		{
			throw ApiException.validation(fieldName + " must be an object", fieldName);
		}
		if (raw.size() > limit)
		{
			throw ApiException.validation(fieldName + " has too many entries", fieldName);
		}
		Iterator<Map.Entry<String, JsonNode>> it = raw.fields();
		while (it.hasNext())
		{
			Map.Entry<String, JsonNode> e = it.next();
			String cleanedKey = CONTROL_RE.matcher(e.getKey()).replaceAll("").trim().toLowerCase();
			if (cleanedKey.isEmpty() || cleanedKey.length() > 80)
			{
				throw ApiException.validation(fieldName + " keys must be 1-80 characters", fieldName);
			}
			JsonNode value = e.getValue();
			if (!isInt(value))
			{
				throw ApiException.validation(fieldName + "." + cleanedKey + " must be an integer", fieldName);
			}
			long v = value.asLong();
			if (v < 0 || v > 2_147_483_647L)
			{
				throw ApiException.validation(fieldName + "." + cleanedKey + " is out of range", fieldName);
			}
			if (v > 0)
			{
				result.put(cleanedKey, (int) v);
			}
		}
		return result;
	}

	public static Map<String, Double> validatePersonalBests(JsonNode raw)
	{
		Map<String, Double> result = new LinkedHashMap<>();
		if (raw == null || raw.isNull())
		{
			return result;
		}
		if (!raw.isObject())
		{
			throw ApiException.validation("personalBests must be an object", "personalBests");
		}
		if (raw.size() > 500)
		{
			throw ApiException.validation("personalBests has too many entries", "personalBests");
		}
		Iterator<Map.Entry<String, JsonNode>> it = raw.fields();
		while (it.hasNext())
		{
			Map.Entry<String, JsonNode> e = it.next();
			String cleanedKey = CONTROL_RE.matcher(e.getKey()).replaceAll("").trim().toLowerCase();
			if (cleanedKey.isEmpty() || cleanedKey.length() > 80)
			{
				throw ApiException.validation("personalBests keys must be 1-80 characters", "personalBests");
			}
			JsonNode value = e.getValue();
			if (!isNumber(value))
			{
				throw ApiException.validation("personalBests." + cleanedKey + " must be a number", "personalBests");
			}
			double v = value.asDouble();
			if (!(v > 0) || v > 1_000_000_000d || Double.isNaN(v) || Double.isInfinite(v))
			{
				throw ApiException.validation("personalBests." + cleanedKey + " is out of range", "personalBests");
			}
			result.put(cleanedKey, Math.round(v * 1000d) / 1000d);
		}
		return result;
	}
}
