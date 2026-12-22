package net.runelite.client.plugins.runesync.server;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** On-demand item icon store: runtime cache, bundled seed icons, then RuneProfile's public CDN. */
public final class Icons
{
	public static final String CDN_URL = "https://cdn.runeprofile.com/item/%d.png";
	public static final String USER_AGENT = "RuneSync/2.0 (local OSRS progress tracker; personal use)";
	public static final byte[] PNG_MAGIC = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
	public static final int MAX_ICON_BYTES = 200_000;
	public static final int MAX_ITEM_ID = 10_000_000;

	public interface Fetcher
	{
		byte[] fetch(String url) throws IOException;
	}

	private final Path cacheDir;
	private final boolean allowNetwork;
	private final Fetcher fetcher;
	private final Map<Integer, CompletableFuture<byte[]>> inflight = new ConcurrentHashMap<>();

	public Icons(Path cacheDir, boolean allowNetwork)
	{
		this(cacheDir, allowNetwork, null);
	}

	public Icons(Path cacheDir, boolean allowNetwork, Fetcher fetcher)
	{
		this.cacheDir = cacheDir;
		this.allowNetwork = allowNetwork;
		this.fetcher = fetcher != null ? fetcher : defaultFetcher();
	}

	public static Fetcher defaultFetcher()
	{
		HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NORMAL).build();
		return url ->
		{
			HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8))
				.header("User-Agent", USER_AGENT).header("Accept", "image/png").GET().build();
			try
			{
				HttpResponse<byte[]> resp = client.send(req, HttpResponse.BodyHandlers.ofByteArray());
				if (resp.statusCode() != 200)
				{
					throw new IOException("HTTP " + resp.statusCode());
				}
				if (resp.body().length > MAX_ICON_BYTES)
				{
					throw new IOException("icon too large");
				}
				return resp.body();
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
				throw new IOException("interrupted", e);
			}
		};
	}

	private static boolean isPng(byte[] data)
	{
		return data != null && data.length > PNG_MAGIC.length && Arrays.equals(Arrays.copyOf(data, PNG_MAGIC.length), PNG_MAGIC);
	}

	private static byte[] readPng(Path path)
	{
		try
		{
			byte[] data = Files.readAllBytes(path);
			return isPng(data) ? data : null;
		}
		catch (IOException e)
		{
			return null;
		}
	}

	public byte[] getIcon(int itemId)
	{
		if (itemId < 1 || itemId > MAX_ITEM_ID)
		{
			return null;
		}
		Path cachePath = cacheDir.resolve(itemId + ".png");
		byte[] data = readPng(cachePath);
		if (data != null)
		{
			return data;
		}
		try
		{
			byte[] seeded = Resources.bytes("runesync/seed/icons/" + itemId + ".png");
			if (isPng(seeded))
			{
				return seeded;
			}
		}
		catch (IOException ignored)
		{
		}
		if (!allowNetwork)
		{
			return null;
		}
		CompletableFuture<byte[]> mine = new CompletableFuture<>();
		CompletableFuture<byte[]> existing = inflight.putIfAbsent(itemId, mine);
		if (existing != null)
		{
			try
			{
				return existing.get(10, TimeUnit.SECONDS);
			}
			catch (Exception e)
			{
				return null;
			}
		}
		try
		{
			byte[] fetched = fetcher.fetch(String.format(CDN_URL, itemId));
			if (!isPng(fetched) || fetched.length > MAX_ICON_BYTES)
			{
				mine.complete(null);
				return null;
			}
			writeCache(cachePath, fetched);
			mine.complete(fetched);
			return fetched;
		}
		catch (Exception e)
		{
			mine.complete(null);
			return null;
		}
		finally
		{
			inflight.remove(itemId, mine);
		}
	}

	private void writeCache(Path path, byte[] data)
	{
		try
		{
			Files.createDirectories(path.getParent());
			Path tmp = path.resolveSibling(".icon-" + System.nanoTime() + ".png");
			Files.write(tmp, data);
			try
			{
				Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			}
			catch (IOException atomicFailed)
			{
				Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
			}
		}
		catch (IOException ignored)
		{
		}
	}
}
