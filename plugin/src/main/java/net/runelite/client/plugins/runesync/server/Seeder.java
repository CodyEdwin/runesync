package net.runelite.client.plugins.runesync.server;

/** Seeds the real Bakerisbeter snapshot on first start. */
public final class Seeder
{
	private Seeder()
	{
	}

	/**
	 * Imports the real Bakerisbeter snapshot when missing and removes the legacy synthetic Demo
	 * profile that older builds seeded into existing databases. Idempotent; returns usernames added.
	 */
	public static java.util.List<String> ensureSeeded(Service service, GameData game, Database db)
	{
		java.util.List<String> added = new java.util.ArrayList<>();
		try
		{
			// Older builds shipped a synthetic "Demo" showcase profile. Only remove it when it is
			// still the seeded row, never a real player who happens to have that name and synced it.
			Object demoRow = db.getProfile("demo");
			if (demoRow instanceof java.util.Map<?, ?> m && "seed".equals(String.valueOf(m.get("source"))))
			{
				if (db.deleteProfile("demo"))
				{
					System.out.println("RuneSync: removed legacy seeded Demo profile");
				}
			}
			if (db.getProfile("bakerisbeter") == null)
			{
				String bakerText = Resources.text("runesync/seed/bakerisbeter.json");
				if (bakerText != null)
				{
					added.add(service.seedSnapshot(J.parseObj(bakerText), "Bakerisbeter", null, null, null, null, "seed", null));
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
