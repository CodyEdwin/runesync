package net.runelite.client.plugins.runesync.server;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.Map;

/** Seeds the real Bakerisbeter snapshot and the synthetic Demo showcase profile on first start. */
public final class Seeder
{
	private static final Map<String, Integer> DEMO_KC = Map.ofEntries(
		Map.entry("Abyssal Sire", 143),
		Map.entry("Alchemical Hydra", 327),
		Map.entry("Amoxliatl", 12),
		Map.entry("Araxxor", 54),
		Map.entry("Barrows Chests", 212),
		Map.entry("Brutus", 21),
		Map.entry("Bryophyta", 19),
		Map.entry("Callisto and Artio", 47),
		Map.entry("Cerberus", 388),
		Map.entry("Chaos Elemental", 36),
		Map.entry("Chaos Fanatic", 42),
		Map.entry("Commander Zilyana", 198),
		Map.entry("Corporeal Beast", 120),
		Map.entry("Crazy Archaeologist", 25),
		Map.entry("Dagannoth Kings", 604),
		Map.entry("Deranged Archaeologist", 17),
		Map.entry("Doom of Mokhaiotl", 8),
		Map.entry("Duke Sucellus", 63),
		Map.entry("The Fight Caves", 11),
		Map.entry("Fortis Colosseum", 27),
		Map.entry("The Gauntlet", 221),
		Map.entry("General Graardor", 231),
		Map.entry("Giant Mole", 250),
		Map.entry("Grotesque Guardians", 164),
		Map.entry("Hespori", 58),
		Map.entry("The Hueycoatl", 17),
		Map.entry("The Inferno", 4),
		Map.entry("Kalphite Queen", 95),
		Map.entry("King Black Dragon", 310),
		Map.entry("Kraken", 275),
		Map.entry("Kree'arra", 176),
		Map.entry("K'ril Tsutsaroth", 202),
		Map.entry("The Leviathan", 72),
		Map.entry("Maggot King", 15),
		Map.entry("Moons of Peril", 76),
		Map.entry("Nex", 41),
		Map.entry("The Nightmare", 57),
		Map.entry("Obor", 14),
		Map.entry("Phantom Muspah", 94),
		Map.entry("Royal Titans", 22),
		Map.entry("Sarachnis", 221),
		Map.entry("Scorpia", 33),
		Map.entry("Scurrius", 33),
		Map.entry("Shellbane Gryphon", 6),
		Map.entry("Skotizo", 27),
		Map.entry("Tempoross", 142),
		Map.entry("The Mad Angel", 5),
		Map.entry("Thermonuclear Smoke Devil", 188),
		Map.entry("Vardorvis", 118),
		Map.entry("Venenatis and Spindel", 64),
		Map.entry("Vet'ion and Calvar'ion", 59),
		Map.entry("Vorkath", 412),
		Map.entry("The Whisperer", 81),
		Map.entry("Wintertodt", 187),
		Map.entry("Yama", 9),
		Map.entry("Zalcano", 65),
		Map.entry("Zulrah", 509),
		Map.entry("Chambers of Xeric", 87),
		Map.entry("Chambers of Xeric: Challenge Mode", 12),
		Map.entry("Theatre of Blood", 34),
		Map.entry("Tombs of Amascut", 46),
		Map.entry("Tombs of Amascut: Expert Mode", 7));

	private static final Map<String, Double> DEMO_PB = Map.ofEntries(
		Map.entry("Abyssal Sire", 71.4),
		Map.entry("Alchemical Hydra", 64.8),
		Map.entry("Araxxor", 118.2),
		Map.entry("Cerberus", 52.6),
		Map.entry("Commander Zilyana", 58.1),
		Map.entry("Duke Sucellus", 79.3),
		Map.entry("The Gauntlet", 412.5),
		Map.entry("General Graardor", 54.9),
		Map.entry("The Inferno", 4021.7),
		Map.entry("Kree'arra", 61.2),
		Map.entry("K'ril Tsutsaroth", 67.3),
		Map.entry("The Leviathan", 96.4),
		Map.entry("Phantom Muspah", 123.7),
		Map.entry("The Fight Caves", 1987.2),
		Map.entry("Theatre of Blood", 1342.8),
		Map.entry("Tombs of Amascut", 1560.2),
		Map.entry("Vardorvis", 104.1),
		Map.entry("Vorkath", 91.2),
		Map.entry("The Whisperer", 88.6),
		Map.entry("Zulrah", 58.4),
		Map.entry("Chambers of Xeric", 1622.9),
		Map.entry("Chambers of Xeric: Challenge Mode", 2114.3));

	private Seeder()
	{
	}

	public static Map<String, Integer> collectDemoKillCounts(GameData game)
	{
		Map<String, Integer> killCounts = new LinkedHashMap<>();
		for (JsonNode tab : game.clogTabs)
		{
			for (JsonNode page : tab.path("pages"))
			{
				String name = page.path("name").asText();
				for (JsonNode counter : page.path("counters"))
				{
					JsonNode keys = counter.path("keys");
					if (!keys.isArray() || keys.isEmpty())
					{
						continue;
					}
					if ("kc".equals(counter.path("type").asText()) && DEMO_KC.containsKey(name))
					{
						killCounts.put(keys.get(0).asText(), DEMO_KC.get(name));
					}
				}
			}
		}
		return killCounts;
	}

	public static Map<String, Double> collectDemoPersonalBests(GameData game)
	{
		Map<String, Double> personalBests = new LinkedHashMap<>();
		for (JsonNode tab : game.clogTabs)
		{
			for (JsonNode page : tab.path("pages"))
			{
				String name = page.path("name").asText();
				for (JsonNode counter : page.path("counters"))
				{
					JsonNode keys = counter.path("keys");
					if (!keys.isArray() || keys.isEmpty())
					{
						continue;
					}
					if ("pb".equals(counter.path("type").asText()) && DEMO_PB.containsKey(name))
					{
						personalBests.put(keys.get(0).asText(), DEMO_PB.get(name));
					}
				}
			}
		}
		return personalBests;
	}

	/** Imports missing seed profiles. Idempotent; returns the usernames added. */
	public static java.util.List<String> ensureSeeded(Service service, GameData game, Database db)
	{
		java.util.List<String> added = new java.util.ArrayList<>();
		try
		{
			if (db.getProfile("bakerisbeter") == null)
			{
				String bakerText = Resources.text("runesync/seed/bakerisbeter.json");
				if (bakerText != null)
				{
					added.add(service.seedSnapshot(J.parseObj(bakerText), "Bakerisbeter", null, null, null, null, "seed", null));
				}
			}
			if (db.getProfile("demo") == null)
			{
				String demoText = Resources.text("runesync/seed/demo.json");
				if (demoText != null)
				{
					Map<String, Integer> kc = collectDemoKillCounts(game);
					Map<String, Double> pb = collectDemoPersonalBests(game);
					String trackerText = Resources.text("runesync/seed/demo_trackers.json");
					JsonNode trackerData = trackerText != null ? J.parseObj(trackerText) : null;
					added.add(service.seedSnapshot(J.parseObj(demoText), "Demo", kc, pb, null, null, "seed", trackerData));
				}
			}
		}
		catch (java.io.IOException e)
		{
			throw new IllegalStateException("Could not read bundled seed data", e);
		}
		return added;
	}
}
