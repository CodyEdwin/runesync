package net.runelite.client.plugins.runesync.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/** Generates and stores the local sync key in <dataDir>/config.json (owner-only permissions). */
public final class ConfigStore
{
	private final Path configPath;
	private String key;

	public ConfigStore(Path dataDir)
	{
		this.configPath = dataDir.resolve("config.json");
	}

	public synchronized String syncKey()
	{
		if (key != null)
		{
			return key;
		}
		Map<String, Object> data = new LinkedHashMap<>();
		if (Files.isRegularFile(configPath))
		{
			try
			{
				Object parsed = J.plain(J.parse(Files.readString(configPath, StandardCharsets.UTF_8)));
				if (parsed instanceof Map<?, ?> m)
				{
					for (Map.Entry<?, ?> e : m.entrySet())
					{
						data.put(String.valueOf(e.getKey()), e.getValue());
					}
				}
			}
			catch (Exception ignored)
			{
			}
		}
		Object stored = data.get("syncKey");
		if (stored instanceof String s && s.length() >= 24)
		{
			key = s;
			restrictPermissions();
			return key;
		}
		byte[] random = new byte[32];
		new SecureRandom().nextBytes(random);
		key = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
		data.put("syncKey", key);
		if (!data.containsKey("createdAt"))
		{
			data.put("createdAt", J.utcNow());
		}
		write(data);
		return key;
	}

	private void write(Map<String, Object> data)
	{
		try
		{
			Files.createDirectories(configPath.toAbsolutePath().getParent());
			Path tmp = configPath.resolveSibling(".config-" + System.nanoTime() + ".json");
			Files.writeString(tmp, J.jsonPretty(data) + "\n", StandardCharsets.UTF_8);
			restrictPermissions(tmp);
			try
			{
				Files.move(tmp, configPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
			}
			catch (IOException atomicFailed)
			{
				Files.move(tmp, configPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			}
		}
		catch (IOException e)
		{
			throw new IllegalStateException("Could not write RuneSync config: " + e.getMessage(), e);
		}
	}

	private void restrictPermissions()
	{
		restrictPermissions(configPath);
	}

	private static void restrictPermissions(Path path)
	{
		try
		{
			Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"));
		}
		catch (Exception ignored)
		{
			// Non-POSIX filesystems (e.g. Windows) keep default permissions.
		}
	}
}
