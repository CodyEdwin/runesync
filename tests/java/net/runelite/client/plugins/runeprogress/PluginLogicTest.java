package net.runelite.client.plugins.runeprogress;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Standalone logic tests for the RuneProgress plugin (run by plugin/test.sh). */
public final class PluginLogicTest
{
	private static int checks = 0;

	public static void main(String[] args) throws Exception
	{
		Gson gson = new Gson();
		testUrls();
		testManifestParsing(gson);
		testLootHistoryParser(gson);
		testPendingStore(gson);
		testSyncResponse(gson);
		testPanelConstructionAndRendering();
		System.out.println("PluginLogicTest: " + checks + " checks passed");
	}

	private static void testUrls()
	{
		eq("http://127.0.0.1:8765", SyncClient.normalizeBase(" http://127.0.0.1:8765/// "));
		eq("http://127.0.0.1:8765", SyncClient.normalizeBase("http://127.0.0.1:8765/api/sync"));
		eq("https://host", SyncClient.normalizeBase("https://host/api/sync/"));
		eq("http://127.0.0.1:8765/api/sync", SyncClient.syncUrl("http://127.0.0.1:8765/"));
		eq("http://127.0.0.1:8765/api/manifest", SyncClient.manifestUrl("http://127.0.0.1:8765"));
		eq("", SyncClient.normalizeBase(null));
	}

	private static void testManifestParsing(Gson gson)
	{
		JsonObject root = gson.fromJson("{\"version\":\"1.0.0\",\"questIds\":[0,4,6],\"combatAchievementVarps\":[3116,3117],"
			+ "\"valuableDropThreshold\":1000000,\"diaries\":[{\"areaId\":0,\"name\":\"Karamja\",\"taskCounts\":[10,19,10,5]}],"
			+ "\"itemLookup\":{\"abyssal whip\":4151,\"fire cape\":6570}}", JsonObject.class);
		ManifestData manifest = SyncClient.parseManifest(root);
		eq("1.0.0", manifest.version);
		eq(3, manifest.questIds.length);
		eq(4, manifest.questIds[1]);
		eq(2, manifest.combatAchievementVarps.length);
		eq(3117, manifest.combatAchievementVarps[1]);
		eq(1, manifest.diaries.size());
		eq(0, manifest.diaries.get(0).areaId);
		eq(19, manifest.diaries.get(0).taskCounts[1]);
		eq(4151, manifest.itemLookup.get("abyssal whip"));
		eq(6570, manifest.itemLookup.get("fire cape"));
		eq(1_000_000, manifest.valuableDropThreshold);

		ManifestData empty = SyncClient.parseManifest(null);
		eq(0, empty.questIds.length);
		eq(0, empty.diaries.size());
	}

	private static void testLootHistoryParser(Gson gson)
	{
		String json = "{\"type\":\"NPC\",\"name\":\"Zulrah\",\"kills\":12,\"first\":\"2026-01-01T10:00:00Z\",\"last\":\"2026-02-01T11:30:00Z\","
			+ "\"drops\":[12932,1,995,5000,12932,2,0,5,-3,7]}";
		JsonObject entry = LootHistoryImporter.parseEntry(json, gson, id -> id);
		notNull(entry);
		eq("Zulrah", entry.get("source").getAsString());
		eq("NPC", entry.get("sourceType").getAsString());
		eq(12, entry.get("kills").getAsInt());
		eq("2026-01-01T10:00:00Z", entry.get("firstAt").getAsString());
		JsonArray items = entry.getAsJsonArray("items");
		eq(2, items.size());
		eq(12932, items.get(0).getAsJsonObject().get("id").getAsInt());
		eq(3, items.get(0).getAsJsonObject().get("quantity").getAsInt());
		eq(995, items.get(1).getAsJsonObject().get("id").getAsInt());
		eq(5000, items.get(1).getAsJsonObject().get("quantity").getAsInt());

		// Canonicalizer maps noted ids to unnoted ids before merging.
		JsonObject canonical = LootHistoryImporter.parseEntry("{\"type\":\"EVENT\",\"name\":\"Wintertodt\",\"kills\":3,\"drops\":[100,2,200,1]}", gson, id -> id == 200 ? 100 : id);
		notNull(canonical);
		eq("EVENT", canonical.get("sourceType").getAsString());
		eq(1, canonical.getAsJsonArray("items").size());
		eq(3, canonical.getAsJsonArray("items").get(0).getAsJsonObject().get("quantity").getAsInt());

		// Bad inputs are rejected gracefully.
		eq(null, LootHistoryImporter.parseEntry("not json", gson, id -> id));
		eq(null, LootHistoryImporter.parseEntry("{\"name\":\"\",\"kills\":2}", gson, id -> id));
		eq(null, LootHistoryImporter.parseEntry("{\"name\":\"Empty\",\"kills\":0,\"drops\":[]}", gson, id -> id));
		eq("UNKNOWN", LootHistoryImporter.normalizeType("weird"));
		eq("PICKPOCKET", LootHistoryImporter.normalizeType(" pickpocket "));
		eq("NPC", LootHistoryImporter.normalizeType(null));
		JsonObject noKills = LootHistoryImporter.parseEntry("{\"type\":\"NPC\",\"name\":\"Odd\",\"drops\":[4151,4]}", gson, id -> id);
		notNull(noKills);
		eq(0, noKills.get("kills").getAsInt());
		eq(4, noKills.getAsJsonArray("items").get(0).getAsJsonObject().get("quantity").getAsInt());
	}

	private static void testPendingStore(Gson gson) throws Exception
	{
		Path dir = Files.createTempDirectory("runeprogress-pending-test");
		File file = dir.resolve("pending.json").toFile();
		PendingStore store = new PendingStore(file, gson);
		eq(0, store.pendingCount());
		JsonObject first = new JsonObject();
		first.addProperty("eventId", "evt-1");
		first.addProperty("source", "Zulrah");
		JsonObject second = new JsonObject();
		second.addProperty("eventId", "evt-2");
		second.addProperty("source", "Vorkath");
		store.addLootEvent(first);
		store.addLootEvent(second);
		store.save();
		eq(2, store.pendingCount());

		PendingStore reloaded = new PendingStore(file, gson);
		eq(2, reloaded.pendingCount());
		List<JsonObject> snapshot = reloaded.snapshotLootEvents();
		eq("Zulrah", snapshot.get(0).get("source").getAsString());
		eq(2, PendingStore.eventIds(snapshot).size());
		// Modifying the returned snapshot must not mutate the store.
		snapshot.clear();
		eq(2, reloaded.pendingCount());

		// Acknowledge only the first event, persist and verify.
		reloaded.acknowledge(java.util.Collections.singleton("evt-1"));
		eq(1, reloaded.pendingCount());
		reloaded.save();
		PendingStore afterAck = new PendingStore(file, gson);
		eq(1, afterAck.pendingCount());
		eq("evt-2", afterAck.snapshotLootEvents().get(0).get("eventId").getAsString());
		// Unknown ids are harmless.
		eq(1, afterAck.acknowledge(java.util.Collections.singleton("missing")));
		// Queue is bounded to protect disk and payload size.
		for (int i = 0; i < PendingStore.MAX_PENDING_EVENTS + 10; i++)
		{
			JsonObject event = new JsonObject();
			event.addProperty("eventId", "bulk-" + i);
			afterAck.addLootEvent(event);
		}
		eq(PendingStore.MAX_PENDING_EVENTS, afterAck.pendingCount());
		eq("bulk-10", afterAck.snapshotLootEvents().get(0).get("eventId").getAsString());
		afterAck.addLootEvent(new JsonObject());
		eq(PendingStore.MAX_PENDING_EVENTS, afterAck.pendingCount());
		Files.deleteIfExists(file.toPath());
		Files.deleteIfExists(dir);
	}

	private static void testSyncResponse(Gson gson)
	{
		JsonObject root = gson.fromJson("{\"ok\":true,\"duplicate\":false,\"username\":\"Bakerisbeter\",\"newItems\":3,"
			+ "\"newActivities\":[{\"type\":\"level_up\"},{\"type\":\"quest_completed\"}],"
			+ "\"trackers\":{\"lootEvents\":4,\"lootHistory\":2,\"bankSnapshot\":true,\"equipmentUpdated\":false}}", JsonObject.class);
		SyncClient.SyncResponse response = SyncClient.SyncResponse.from(root);
		eq(true, response.ok);
		eq(false, response.duplicate);
		eq("Bakerisbeter", response.username);
		eq(3, response.newItems);
		eq(2, response.newActivities);
		eq(4, response.newLootEvents);
		eq(2, response.newLootHistory);
		eq(true, response.bankSnapshot);
		eq(false, response.equipmentUpdated);
	}

	private static void testPanelConstructionAndRendering() throws Exception
	{
		System.setProperty("java.awt.headless", "true");
		javax.swing.SwingUtilities.invokeAndWait(() ->
		{
			RuneProgressPanel panel = new RuneProgressPanel(null);
			panel.setEndpoint("http://127.0.0.1:8765");
			panel.setAccount("Bakerisbeter");
			panel.setStatus("Synced successfully", 1);
			panel.setPending(3);
			panel.setBankStatus("105 items captured");
			panel.setEquipmentStatus("11 slots captured");
			panel.setHistoryStatus("15 sources imported");
			panel.setLastSync("12:34:56 · 2 new activities", "Source: manual · 3 drop(s) sent");
			panel.setSyncing(true);
			panel.setSyncing(false);
			panel.setSize(225, 620);
			panel.doLayout();
			java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(225, 620, java.awt.image.BufferedImage.TYPE_INT_ARGB);
			java.awt.Graphics2D g = image.createGraphics();
			try
			{
				panel.paint(g);
			}
			finally
			{
				g.dispose();
			}
			// The panel must actually draw something (non-transparent pixels).
			int painted = 0;
			for (int y = 0; y < 620; y += 8)
			{
				for (int x = 0; x < 225; x += 8)
				{
					if ((image.getRGB(x, y) >>> 24) != 0)
					{
						painted++;
					}
				}
			}
			if (painted < 100)
			{
				throw new AssertionError("panel appears blank (" + painted + " sampled pixels)");
			}
		});
		checks++;
	}

	private static void eq(Object expected, Object actual)
	{
		checks++;
		if (expected == null ? actual != null : !expected.equals(actual))
		{
			throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
		}
	}

	private static void notNull(Object value)
	{
		checks++;
		if (value == null)
		{
			throw new AssertionError("expected non-null value");
		}
	}
}
