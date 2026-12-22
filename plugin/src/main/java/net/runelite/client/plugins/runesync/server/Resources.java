package net.runelite.client.plugins.runesync.server;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Classpath resource access that works both in tests and inside the Quarkus uber-jar. */
public final class Resources
{
	private Resources()
	{
	}

	public static InputStream open(String path)
	{
		ClassLoader tccl = Thread.currentThread().getContextClassLoader();
		InputStream in = tccl != null ? tccl.getResourceAsStream(path) : null;
		if (in == null)
		{
			in = Resources.class.getClassLoader().getResourceAsStream(path);
		}
		return in;
	}

	public static byte[] bytes(String path) throws IOException
	{
		try (InputStream in = open(path))
		{
			return in == null ? null : in.readAllBytes();
		}
	}

	public static String text(String path) throws IOException
	{
		byte[] data = bytes(path);
		return data == null ? null : new String(data, StandardCharsets.UTF_8);
	}
}
