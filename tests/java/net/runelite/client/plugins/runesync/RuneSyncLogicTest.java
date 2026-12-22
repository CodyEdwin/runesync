package net.runelite.client.plugins.runesync;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javax.swing.SwingUtilities;
import net.runelite.client.plugins.runesync.server.ApiException;
import net.runelite.client.plugins.runesync.server.GameData;
import net.runelite.client.plugins.runesync.server.J;
import net.runelite.client.plugins.runesync.server.Payload;
import net.runelite.client.plugins.runesync.server.Prices;
import net.runelite.client.plugins.runesync.server.Progress;
import net.runelite.client.plugins.runesync.server.Validation;
import net.runelite.client.plugins.runesync.server.Xp;

/** Pure logic checks for the RuneSync plugin and its embedded server (no network, no RuneLite client). */
public final class RuneSyncLogicTest
{
	private static int checks = 0;

	public static void main(String[] args) throws Exception
	{
		testPendingStore();
		testLootHistoryImporter();
		testSyncResponse();
		testManifestParser();
		testXp();
		testValidationAndProgress();
		testPrices();
		testPanelRendering();
		System.out.println("RuneSyncLogicTest: " + checks + " checks passed");
	}

	private static void check(boolean condition, String name)
	{
		checks++;
		if (!condition)
		{
			throw new AssertionError("FAILED: " + name);
		}
	}

	private static void eq(Object expected, Object actual, String name)
	{
		checks++;
		if (expected == null ? actual != null : !expected.equals(actual))
		{
			throw new AssertionError("FAILED: " + name + " expected=" + expected + " actual=" + actual);
		}
	}

	private static void testPendingStore() throws Exception
	{
		Gson gson = new Gson();
		Path dir = Files.createTempDirectory("runesync-pending-");
		Path file = dir.resolve("state.json");
		PendingStore store = new PendingStore(file.toFile(), gson);
		JsonObject a = new JsonObject();
		a.addProperty("eventId", "evt-0001");
		a.addProperty("source", "Vorkath");
		JsonObject b = new JsonObject();
		b.addProperty("eventId", "evt-0002");
		store.addLootEvent(a);
		store.addLootEvent(b);
		eq(2, store.pendingCount(), "pending count after add");
		store.save();
		check(Files.isRegularFile(file), "pending state file written");
		PendingStore loaded = new PendingStore(file.toFile(), gson);
		eq(2, loaded.pendingCount(), "pending count after reload");
		List<JsonObject> snapshot = loaded.snapshotLootEvents();
		eq("Vorkath", snapshot.get(0).get("source").getAsString(), "reloaded event content");
		eq(1, loaded.acknowledge(PendingStore.eventIds(List.of(a))), "acknowledge removes only sent events");
		eq(1, loaded.pendingCount(), "remaining pending events");
		loaded.save();
		eq(1, new PendingStore(file.toFile(), gson).pendingCount(), "ack survives restart");
		loaded.addLootEvent(new JsonObject());
		eq(1, loaded.pendingCount(), "event without id ignored");
		Files.deleteIfExists(file);
		Files.deleteIfExists(dir);
	}

	private static void testLootHistoryImporter()
	{
		Gson gson = new Gson();
		JsonObject raw = LootHistoryImporter.parseEntry(
			"{\"name\":\"Zulrah\",\"type\":\"npc\",\"kills\":12,\"drops\":[12932,2,12934,5,12932,1],\"first\":\"2025-01-01 10:00:00\",\"last\":\"2025-02-01 11:00:00\"}",
			gson, id -> id == 12934 ? 12934 : id);
		check(raw != null, "loot history entry parsed");
		eq("Zulrah", raw.get("source").getAsString(), "history source");
		eq("NPC", raw.get("sourceType").getAsString(), "history source type");
		eq(12, raw.get("kills").getAsInt(), "history kills");
		eq(3, raw.getAsJsonArray("items").get(0).getAsJsonObject().get("quantity").getAsInt(), "history items merge by id");
		eq("2025-01-01 10:00:00", raw.get("firstAt").getAsString(), "history first timestamp");
		check(LootHistoryImporter.parseEntry("{\"name\":\"\"}", gson, id -> id) == null, "empty name rejected");
		check(LootHistoryImporter.parseEntry("{\"name\":\"X\",\"kills\":0,\"drops\":[]}", gson, id -> id) == null, "empty history rejected");
		eq("UNKNOWN", LootHistoryImporter.normalizeType("something"), "unknown source type");
		eq("PICKPOCKET", LootHistoryImporter.normalizeType("pickpocket"), "pickpocket type");
	}

	private static void testSyncResponse()
	{
		JsonObject root = new JsonParser().parse("{\"ok\":true,\"duplicate\":false,\"username\":\"Tester\",\"newItems\":2,\"newActivities\":[{\"type\":\"level_up\"},{\"type\":\"quest_completed\"}],\"trackers\":{\"lootEvents\":3,\"lootHistory\":1,\"bankSnapshot\":true,\"equipmentUpdated\":false}}").getAsJsonObject();
		SyncResponse r = SyncResponse.from(root);
		check(r.ok && !r.duplicate, "sync response ok");
		eq("Tester", r.username, "sync response username");
		eq(2, r.newItems, "sync response new items");
		eq(2, r.newActivities, "sync response activity count");
		eq(3, r.newLootEvents, "sync response loot events");
		eq(1, r.newLootHistory, "sync response loot history");
		check(r.bankSnapshot && !r.equipmentUpdated, "sync response flags");
		check(!SyncResponse.from(null).ok, "null response handled");
	}

	private static void testManifestParser()
	{
		JsonObject manifest = new JsonParser().parse("{\"version\":\"2.1.0\",\"questIds\":[6,7],\"combatAchievementVarps\":[3116,3117],\"valuableDropThreshold\":1000000,\"diaries\":[{\"areaId\":1,\"name\":\"Ardougne\",\"taskCounts\":[10,12,12,8]}],\"itemLookup\":{\"abyssal whip\":4151}}").getAsJsonObject();
		ManifestData data = ManifestParser.parse(manifest);
		eq("2.1.0", data.version, "manifest version");
		eq(2, data.questIds.length, "manifest quest ids");
		eq(3117, data.combatAchievementVarps[1], "manifest varps");
		eq(1, data.diaries.size(), "manifest diaries");
		eq(12, data.diaries.get(0).taskCounts[1], "manifest diary task counts");
		eq(Integer.valueOf(4151), data.itemLookup.get("abyssal whip"), "manifest item lookup");
		eq(1_000_000, data.valuableDropThreshold, "manifest threshold");
	}

	private static void testXp()
	{
		eq(1, Xp.levelFromXp(0), "level 1 at 0 xp");
		eq(2, Xp.levelFromXp(83), "level 2 at 83 xp");
		eq(92, Xp.levelFromXp(6_517_253), "level 92");
		eq(99, Xp.levelFromXp(13_034_431), "level 99");
		eq(99, Xp.levelFromXp(200_000_000), "level capped at 99");
		eq(126, Xp.virtualLevelFromXp(200_000_000), "virtual level 126");
		eq(0L, Xp.xpUntilNextLevel(200_000_000), "no xp to next at 200m");
		eq(83L, Xp.xpUntilNextLevel(0), "xp to level 2");
		eq(126, Xp.combatLevel(Map.of("Attack", 99, "Strength", 99, "Defence", 99, "Hitpoints", 99, "Ranged", 99, "Prayer", 99, "Magic", 99)), "max combat level");
		eq(3, Xp.combatLevel(Map.of("Attack", 1, "Strength", 1, "Defence", 1, "Hitpoints", 10, "Ranged", 1, "Prayer", 1, "Magic", 1)), "level 3 combat");
		Map<String, Object> entry = Xp.skillEntry("Attack", 9_103_031);
		eq(95, ((Number) entry.get("level")).intValue(), "skill entry level");
		eq(95, ((Number) entry.get("virtualLevel")).intValue(), "skill entry virtual level");
	}

	private static Payload validate(String json)
	{
		GameData game = GameData.loadBundled();
		return Validation.validate(J.parse(json), game);
	}

	private static void expectValidationError(String json, String field, String name)
	{
		try
		{
			validate(json);
			check(false, name + " (expected validation error)");
		}
		catch (ApiException e)
		{
			checks++;
			if (e.status != 400 || !"validation_error".equals(e.code) || (field != null && !field.equals(e.field)))
			{
				throw new AssertionError("FAILED: " + name + " status=" + e.status + " code=" + e.code + " field=" + e.field + " msg=" + e.getMessage());
			}
		}
	}

	private static void testValidationAndProgress()
	{
		GameData game = GameData.loadBundled();
		check(game.skills.size() == 24 && game.quests.size() == 211 && game.caVarps.size() == 21, "bundled game data loaded");
		eq(1738, game.clogItems.size(), "collection log item count");
		eq(211, game.manifest("2.1.0").get("questIds") instanceof List<?> l ? l.size() : -1, "manifest quest count");

		Payload p = validate("{\"username\":\"Tester\",\"skills\":{\"Attack\":1000,\"UnknownSkill\":5},\"items\":{\"4151\":2,\"999999\":1},\"syncId\":\"sync-abc-123\"}");
		eq("Tester", p.username, "username parsed");
		eq("tester", p.usernameKey, "username key");
		eq(1000, p.skills.get("Attack"), "skill value");
		eq(24, p.skills.size(), "all skills defaulted");
		eq(2, p.items.get(4151), "known item kept");
		check(p.warnings.stream().anyMatch(w -> w.contains("UnknownSkill")), "unknown skill warning");
		check(p.warnings.stream().anyMatch(w -> w.contains("not in the game-data")), "unknown item warning");

		expectValidationError("{\"username\":\"bad name!!\",\"skills\":{\"Attack\":1}}", "username", "bad username rejected");
		expectValidationError("{\"username\":\"Tester\",\"skills\":{}}", "skills", "empty skills rejected");
		expectValidationError("{\"username\":\"Tester\",\"skills\":{\"Attack\":-5}}", "skills.Attack", "negative xp rejected");
		expectValidationError("{\"username\":\"Tester\",\"skills\":{\"Attack\":1},\"quests\":{\"x\":1}}", "quests", "non numeric quest key rejected");
		expectValidationError("{\"username\":\"Tester\",\"skills\":{\"Attack\":1},\"achievementDiaryTiers\":[{\"areaId\":1,\"tierIndex\":0,\"completedCount\":99}]}", "achievementDiaryTiers", "diary count above total rejected");
		expectValidationError("{\"username\":\"Tester\",\"skills\":{\"Attack\":1},\"lootEvents\":[{\"eventId\":\"bad\",\"source\":\"X\",\"items\":[{\"id\":1,\"quantity\":1}]}]}", "lootEvents", "short eventId rejected");
		expectValidationError("{\"username\":\"Tester\",\"skills\":{\"Attack\":1},\"equipment\":[{\"slot\":\"head\",\"itemId\":-1}]}", "equipment[0].itemId", "negative equipment id rejected");
		check(validate("{\"username\":\"Tester\",\"skills\":{\"Attack\":1},\"bank\":{\"items\":[]}}").bank == null, "empty bank ignored");

		// Progress: level up, quest completion, new item, valuable drop, maxed
		Payload before = validate("{\"username\":\"Tester\",\"skills\":{\"Attack\":100000,\"Hitpoints\":1154},\"quests\":{\"6\":0},\"items\":{}}");
		Payload after = validate("{\"username\":\"Tester\",\"skills\":{\"Attack\":1210421,\"Hitpoints\":1154,\"Defence\":200000000},\"quests\":{\"6\":2},\"items\":{\"4151\":1}}");
		com.fasterxml.jackson.databind.node.ObjectNode oldSkills = J.obj();
		for (String s : game.skills)
		{
			oldSkills.put(s, before.skills.get(s));
		}
		com.fasterxml.jackson.databind.node.ObjectNode oldState = J.obj();
		oldState.set("skills", oldSkills);
		oldState.set("quests", J.parse("{\"6\":0}"));
		oldState.set("diaries", J.parse("[]"));
		oldState.set("caVarps", J.obj());
		oldState.put("accountType", 0);
		java.util.Map<Integer, Integer> oldItems = new java.util.HashMap<>();
		for (int i = 0; i < 25; i++)
		{
			oldItems.put(i + 1, 1);
		}
		List<Map<String, Object>> events = Progress.deriveActivities(oldState, after, oldItems, game);
		List<String> types = events.stream().map(e -> String.valueOf(e.get("type"))).toList();
		check(types.contains("level_up"), "progress level up");
		check(types.contains("quest_completed"), "progress quest completed");
		check(types.contains("new_item_obtained"), "progress new item");
		check(Progress.deriveActivities(null, after, oldItems, game).isEmpty(), "first sync is baseline (no events)");
		StringBuilder beforeMaxed = new StringBuilder("{\"username\":\"Tester\",\"skills\":{");
		StringBuilder afterMaxed = new StringBuilder("{\"username\":\"Tester\",\"skills\":{");
		for (int i = 0; i < game.skills.size(); i++)
		{
			String skill = game.skills.get(i);
			if (i > 0)
			{
				beforeMaxed.append(",");
				afterMaxed.append(",");
			}
			beforeMaxed.append("\"").append(skill).append("\":").append(skill.equals("Mining") ? 13_034_430 : 13_034_431);
			afterMaxed.append("\"").append(skill).append("\":").append(13_034_431);
		}
		beforeMaxed.append("}}");
		afterMaxed.append("}}");
		Payload preMax = validate(beforeMaxed.toString());
		Payload maxed = validate(afterMaxed.toString());
		com.fasterxml.jackson.databind.node.ObjectNode preMaxState = J.obj();
		com.fasterxml.jackson.databind.node.ObjectNode preMaxSkills = J.obj();
		for (String s : game.skills)
		{
			preMaxSkills.put(s, preMax.skills.get(s));
		}
		preMaxState.set("skills", preMaxSkills);
		preMaxState.set("quests", J.obj());
		preMaxState.set("diaries", J.arr());
		preMaxState.set("caVarps", J.obj());
		preMaxState.put("accountType", 0);
		List<String> maxedTypes = Progress.deriveActivities(preMaxState, maxed, oldItems, game).stream().map(e -> String.valueOf(e.get("type"))).toList();
		check(maxedTypes.contains("maxed"), "progress maxed when last skill reaches 99 for max total");
	}

	private static void testPrices()
	{
		try
		{
			var mapping = J.parse("[{\"id\":4151,\"name\":\"Abyssal whip\",\"highalch\":72000},{\"id\":2,\"name\":\"Cannonball\",\"highalch\":3},{\"id\":995,\"name\":\"Coins\"}]");
			java.util.Map<String, Prices.Entry> prior = new java.util.HashMap<>();
			prior.put("4151", new Prices.Entry("Abyssal whip", 650000, 72000));
			prior.put("2", new Prices.Entry("Cannonball", 250, 3));
			var merged = Prices.buildPriceItems(mapping, J.parse("{\"4151\":{\"high\":700000,\"low\":690000},\"995\":{\"high\":null,\"low\":null}}"), prior);
			eq(700000L, merged.get("4151").p, "fresh high price wins");
			eq(250L, merged.get("2").p, "missing latest quote keeps prior price");
			eq(1L, merged.get("995").p, "coins price is 1");
			eq(72000L, merged.get("4151").a, "alch kept");
			var fresh = Prices.buildPriceItems(mapping, J.parse("{\"2\":{\"high\":null,\"low\":260}}"), null);
			eq(260L, fresh.get("2").p, "low price used when high missing");
			eq(0L, fresh.get("4151").p, "no quote and no prior price is 0");
		}
		catch (Exception e)
		{
			throw new AssertionError("price test failed: " + e, e);
		}
		Path cache = Path.of(System.getProperty("java.io.tmpdir"), "runesync-logic-prices-" + System.nanoTime() + ".json");
		Prices svc = new Prices(cache, false);
		check(svc.price(4151, 0) > 100_000, "bundled price snapshot loaded");
		eq("Abyssal whip", svc.name(4151, null), "bundled item name");
		eq(1L, svc.price(995, 0), "coins");
		check(svc.status().get("itemCount") instanceof Integer n && n > 6000, "price catalog size");
	}

	private static void testPanelRendering() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			RuneSyncPanel panel = new RuneSyncPanel(null);
			panel.setSiteUrl("http://127.0.0.1:8765");
			panel.setSiteStatus("Running", 1);
			panel.setProfiles("1 profile: Bakerisbeter");
			panel.setAccount("Bakerisbeter");
			panel.setStatus("Synced successfully", 1);
			panel.setPending(3);
			panel.setBankStatus("105 items captured");
			panel.setEquipmentStatus("11 slots captured");
			panel.setHistoryStatus("15 sources imported");
			panel.setLastSync("12:34:56 · 2 new activities", "Source: manual · 3 drop(s) sent");
			panel.setSyncing(true);
			panel.setSyncing(false);
			panel.setServerRunning(true, false);
			eq("Stop server", panel.serverButtonLabel(), "panel offers stopping a running server");
			check(panel.serverButtonEnabled(), "server toggle enabled when idle");
			panel.setServerRunning(false, false);
			eq("Start server", panel.serverButtonLabel(), "panel offers starting a stopped server");
			check(panel.serverButtonEnabled(), "start button enabled when stopped");
			panel.setServerRunning(false, true);
			eq("Please wait…", panel.serverButtonLabel(), "server toggle shows busy state");
			check(!panel.serverButtonEnabled(), "server toggle disabled while changing state");
			panel.setServerRunning(true, false);
			panel.setSize(225, 700);
			panel.doLayout();
			BufferedImage image = new BufferedImage(225, 700, BufferedImage.TYPE_INT_ARGB);
			Graphics2D g = image.createGraphics();
			try
			{
				panel.paint(g);
			}
			finally
			{
				g.dispose();
			}
			int painted = 0;
			for (int y = 0; y < 700; y += 8)
			{
				for (int x = 0; x < 225; x += 8)
				{
					if ((image.getRGB(x, y) >>> 24) != 0)
					{
						painted++;
					}
				}
			}
			check(painted > 120, "panel paints visible content");
		});
	}
}
