package net.runelite.client.plugins.runesync.server;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.locks.ReentrantLock;

/** Offline-first Grand Exchange pricing with OSRS Wiki refresh and a bundled snapshot. */
public final class Prices
{
	public static final String LATEST_URL = "https://prices.runescape.wiki/api/v1/osrs/latest";
	public static final String MAPPING_URL = "https://prices.runescape.wiki/api/v1/osrs/mapping";
	public static final String USER_AGENT = "RuneSync/2.0 (local OSRS progress tracker; personal use)";
	public static final int COINS_ID = 995;
	public static final long REFRESH_TTL_SECONDS = 15 * 60;

	public interface Fetcher
	{
		String fetch(String url) throws IOException;
	}

	public static final class Entry
	{
		public String n;
		public long p;
		public long a;

		public Entry(String n, long p, long a)
		{
			this.n = n;
			this.p = p;
			this.a = a;
		}
	}

	private final Path cachePath;
	private final Fetcher fetcher;
	private final boolean allowRefresh;
	private final ReentrantLock lock = new ReentrantLock();
	private Map<String, Entry> items = new LinkedHashMap<>();
	private String source = "OSRS Wiki Real-time Prices API (prices.runescape.wiki)";
	private String fetchedAt = "";
	private long fetchedEpoch = 0L;
	private boolean refreshing = false;
	private String lastError = null;
	private Thread thread;

	public Prices(Path cachePath, boolean allowRefresh)
	{
		this(cachePath, allowRefresh, defaultFetcher());
	}

	public Prices(Path cachePath, boolean allowRefresh, Fetcher fetcher)
	{
		this.cachePath = cachePath;
		this.allowRefresh = allowRefresh;
		this.fetcher = fetcher != null ? fetcher : defaultFetcher();
		load();
	}

	public static Fetcher defaultFetcher()
	{
		HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NORMAL).build();
		return url ->
		{
			HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(12))
				.header("User-Agent", USER_AGENT).header("Accept", "application/json").GET().build();
			try
			{
				HttpResponse<byte[]> resp = client.send(req, HttpResponse.BodyHandlers.ofByteArray());
				if (resp.statusCode() != 200)
				{
					throw new IOException("HTTP " + resp.statusCode());
				}
				if (resp.body().length > 4_000_000)
				{
					throw new IOException("price response too large");
				}
				return new String(resp.body(), StandardCharsets.UTF_8);
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
				throw new IOException("interrupted", e);
			}
		};
	}

	// --------------------------------------------------------------- loading
	private void load()
	{
		Map<String, Object> seed = readPriceFile(Resources.open("runesync/seed/prices.json"));
		Map<String, Object> cache = Files.isRegularFile(cachePath) ? readPriceFile(cachePath) : null;
		Map<String, Object> chosen = cache;
		if (cache == null || seed != null && J.lng(cache, "fetchedEpoch", 0) < J.lng(seed, "fetchedEpoch", 0))
		{
			chosen = cache != null && (seed == null || J.lng(cache, "fetchedEpoch", 0) >= J.lng(seed, "fetchedEpoch", 0)) ? cache : seed;
		}
		if (chosen == null)
		{
			chosen = J.map("source", source, "fetchedAt", J.utcNow(), "items", new LinkedHashMap<>());
		}
		apply(chosen);
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> readPriceFile(java.io.InputStream in)
	{
		if (in == null)
		{
			return null;
		}
		try (in)
		{
			Object parsed = J.plain(J.M.readTree(in));
			if (parsed instanceof Map<?, ?> m && m.get("items") instanceof Map<?, ?>)
			{
				return (Map<String, Object>) m;
			}
			return null;
		}
		catch (Exception e)
		{
			return null;
		}
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> readPriceFile(Path path)
	{
		try
		{
			return readPriceFile(Files.newInputStream(path));
		}
		catch (IOException e)
		{
			return null;
		}
	}

	@SuppressWarnings("unchecked")
	private void apply(Map<String, Object> data)
	{
		Object rawItems = data.get("items");
		Map<String, Entry> loaded = new LinkedHashMap<>();
		if (rawItems instanceof Map<?, ?> map)
		{
			for (Map.Entry<?, ?> e : map.entrySet())
			{
				if (!(e.getValue() instanceof Map<?, ?> value))
				{
					continue;
				}
				Map<String, Object> v = (Map<String, Object>) value;
				String name = J.str(v, "n");
				if (name == null)
				{
					name = J.str(v, "name");
				}
				if (name == null)
				{
					name = "Item #" + e.getKey();
				}
				long p = v.containsKey("p") ? J.lng(v, "p", 0) : J.lng(v, "price", 0);
				long a = v.containsKey("a") ? J.lng(v, "a", 0) : J.lng(v, "alch", 0);
				loaded.put(String.valueOf(e.getKey()), new Entry(name, Math.max(0, p), Math.max(0, a)));
			}
		}
		long epoch = J.lng(data, "fetchedEpoch", 0);
		if (epoch == 0 && data.get("fetchedAt") instanceof String fa)
		{
			Instant parsed = J.parseInstant(fa);
			if (parsed != null)
			{
				epoch = parsed.getEpochSecond();
			}
		}
		lock.lock();
		try
		{
			this.items = loaded;
			String src = J.str(data, "source");
			if (src != null)
			{
				this.source = src;
			}
			String fa = J.str(data, "fetchedAt");
			this.fetchedAt = fa != null ? fa : J.utcNow();
			this.fetchedEpoch = epoch;
		}
		finally
		{
			lock.unlock();
		}
	}

	// -------------------------------------------------------------- querying
	public Entry entry(int itemId)
	{
		lock.lock();
		try
		{
			return items.get(String.valueOf(itemId));
		}
		finally
		{
			lock.unlock();
		}
	}

	public String name(int itemId, String fallback)
	{
		Entry e = entry(itemId);
		if (e != null && e.n != null && !e.n.isEmpty())
		{
			return e.n;
		}
		return fallback != null && !fallback.isEmpty() ? fallback : "Item #" + itemId;
	}

	public long price(int itemId, long fallback)
	{
		if (itemId == COINS_ID)
		{
			return 1;
		}
		Entry e = entry(itemId);
		if (e != null && e.p > 0)
		{
			return e.p;
		}
		return Math.max(0, fallback);
	}

	public long alch(int itemId, long fallback)
	{
		if (itemId == COINS_ID)
		{
			return 1;
		}
		Entry e = entry(itemId);
		if (e != null && e.a > 0)
		{
			return e.a;
		}
		return Math.max(0, fallback);
	}

	public boolean isStale()
	{
		lock.lock();
		try
		{
			return fetchedAt.isEmpty() || (Instant.now().getEpochSecond() - fetchedEpoch) > REFRESH_TTL_SECONDS;
		}
		finally
		{
			lock.unlock();
		}
	}

	public Map<String, Object> status()
	{
		lock.lock();
		try
		{
			boolean stale = fetchedAt.isEmpty() || (Instant.now().getEpochSecond() - fetchedEpoch) > REFRESH_TTL_SECONDS;
			return J.map("source", source, "updatedAt", fetchedAt, "itemCount", items.size(), "stale", stale, "refreshing", refreshing, "lastError", lastError);
		}
		finally
		{
			lock.unlock();
		}
	}

	// -------------------------------------------------------------- refreshing
	public boolean refresh(boolean force)
	{
		if (!allowRefresh)
		{
			return false;
		}
		lock.lock();
		try
		{
			if (refreshing)
			{
				return false;
			}
			if (!force && !isStale())
			{
				return false;
			}
			refreshing = true;
		}
		finally
		{
			lock.unlock();
		}
		try
		{
			String mappingRaw = fetcher.fetch(MAPPING_URL);
			String latestRaw = fetcher.fetch(LATEST_URL);
			JsonNode mapping = J.parse(mappingRaw);
			JsonNode latest = J.parse(latestRaw);
			JsonNode latestData = latest != null && latest.isObject() ? latest.get("data") : null;
			if (mapping == null || !mapping.isArray() || mapping.isEmpty() || latestData == null || !latestData.isObject() || latestData.isEmpty())
			{
				throw new IOException("price API returned an empty payload");
			}
			Map<String, Entry> existing;
			lock.lock();
			try
			{
				existing = new LinkedHashMap<>(items);
			}
			finally
			{
				lock.unlock();
			}
			Map<String, Entry> merged = buildPriceItems(mapping, latestData, existing);
			long nowEpoch = Instant.now().getEpochSecond();
			String nowIso = J.utcNow();
			Map<String, Object> data = J.map("source", source, "fetchedAt", nowIso, "fetchedEpoch", nowEpoch, "items", entriesToMaps(merged));
			lock.lock();
			try
			{
				apply(data);
				lastError = null;
			}
			finally
			{
				lock.unlock();
			}
			writeCache(data);
			return true;
		}
		catch (Exception e)
		{
			lock.lock();
			try
			{
				lastError = (e.getClass().getSimpleName() + ": " + e.getMessage());
				if (lastError.length() > 200)
				{
					lastError = lastError.substring(0, 200);
				}
			}
			finally
			{
				lock.unlock();
			}
			return false;
		}
		finally
		{
			lock.lock();
			try
			{
				refreshing = false;
			}
			finally
			{
				lock.unlock();
			}
		}
	}

	public boolean refreshAsync(boolean force)
	{
		if (!allowRefresh)
		{
			return false;
		}
		lock.lock();
		try
		{
			if (refreshing || (!force && !isStale()))
			{
				return false;
			}
			if (thread != null && thread.isAlive())
			{
				return false;
			}
			thread = new Thread(() -> refresh(force), "runesync-price-refresh");
			thread.setDaemon(true);
			thread.start();
			return true;
		}
		finally
		{
			lock.unlock();
		}
	}

	private static Map<String, Object> entriesToMaps(Map<String, Entry> entries)
	{
		Map<String, Object> out = new LinkedHashMap<>();
		for (Map.Entry<String, Entry> e : entries.entrySet())
		{
			out.put(e.getKey(), J.map("n", e.getValue().n, "p", e.getValue().p, "a", e.getValue().a));
		}
		return out;
	}

	private void writeCache(Map<String, Object> data)
	{
		try
		{
			Files.createDirectories(cachePath.getParent());
			Path tmp = cachePath.resolveSibling(".prices-" + System.nanoTime() + ".json");
			Files.writeString(tmp, J.json(data), StandardCharsets.UTF_8);
			try
			{
				Files.move(tmp, cachePath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			}
			catch (IOException atomicFailed)
			{
				Files.move(tmp, cachePath, StandardCopyOption.REPLACE_EXISTING);
			}
		}
		catch (IOException ignored)
		{
		}
	}

	/** Merge the wiki mapping + latest endpoints, keeping prior prices for items without quotes. */
	public static Map<String, Entry> buildPriceItems(JsonNode mapping, JsonNode latestData, Map<String, Entry> existing)
	{
		Map<String, Entry> items = new LinkedHashMap<>();
		if (existing != null)
		{
			existing.forEach((k, v) -> items.put(k, new Entry(v.n, v.p, v.a)));
		}
		for (JsonNode entry : mapping)
		{
			if (!entry.isObject())
			{
				continue;
			}
			int id = entry.path("id").asInt(0);
			String name = entry.path("name").asText("");
			if (id <= 0 || name.isEmpty())
			{
				continue;
			}
			String key = String.valueOf(id);
			Entry prior = items.get(key);
			JsonNode quote = latestData.get(key);
			long high = quote != null && quote.isObject() && quote.has("high") && quote.get("high").isNumber() ? quote.get("high").asLong() : 0;
			long low = quote != null && quote.isObject() && quote.has("low") && quote.get("low").isNumber() ? quote.get("low").asLong() : 0;
			long price;
			if (id == COINS_ID)
			{
				price = 1;
			}
			else if (high > 0)
			{
				price = high;
			}
			else if (low > 0)
			{
				price = low;
			}
			else
			{
				price = prior != null ? Math.max(0, prior.p) : 0;
			}
			long alch = entry.has("highalch") && entry.get("highalch").isNumber() ? entry.get("highalch").asLong() : 0;
			if (alch <= 0 && prior != null)
			{
				alch = Math.max(0, prior.a);
			}
			items.put(key, new Entry(name, price, alch));
		}
		items.put(String.valueOf(COINS_ID), new Entry("Coins", 1, 1));
		return items;
	}
}
