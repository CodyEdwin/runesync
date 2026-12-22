package net.runelite.client.plugins.runesync;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;

/**
 * Cross-component contract test: loads the built RuneSync plugin jar inside a RuneLite-like
 * classloader (parent classloader contains runelite.jar), starts the embedded Quarkus server,
 * exercises the HTTP API, static website, auth, validation, sync pipeline and persistence.
 *
 * Usage: RuneSyncContractTest run &lt;runelite.jar&gt; &lt;runesync.jar&gt; &lt;port&gt; &lt;dataDir&gt;
 */
public final class RuneSyncContractTest
{
	private static int checks = 0;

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

	private static int freePort() throws Exception
	{
		try (ServerSocket socket = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")))
		{
			return socket.getLocalPort();
		}
	}

	private static final class Resp
	{
		int status;
		String body;
		byte[] bytes = new byte[0];
		Map<String, List<String>> headers = Map.of();
	}

	private static Resp http(String method, String url, byte[] body, String contentType, String apiKey) throws Exception
	{
		HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
		conn.setRequestMethod(method);
		conn.setConnectTimeout(5000);
		conn.setReadTimeout(15000);
		conn.setInstanceFollowRedirects(false);
		if (contentType != null)
		{
			conn.setRequestProperty("Content-Type", contentType);
		}
		if (apiKey != null)
		{
			conn.setRequestProperty("X-API-Key", apiKey);
		}
		if (body != null)
		{
			conn.setDoOutput(true);
			conn.setFixedLengthStreamingMode(body.length);
			try (OutputStream out = conn.getOutputStream())
			{
				out.write(body);
			}
		}
		Resp resp = new Resp();
		resp.status = conn.getResponseCode();
		InputStream stream = resp.status >= 200 && resp.status < 300 ? conn.getInputStream() : conn.getErrorStream();
		resp.bytes = stream == null ? new byte[0] : stream.readAllBytes();
		resp.body = new String(resp.bytes, StandardCharsets.UTF_8);
		resp.headers = conn.getHeaderFields();
		conn.disconnect();
		return resp;
	}

	private static Resp get(String url) throws Exception
	{
		return http("GET", url, null, null, null);
	}

	private static Resp postJson(String url, String json, String apiKey) throws Exception
	{
		return http("POST", url, json.getBytes(StandardCharsets.UTF_8), "application/json", apiKey);
	}

	private static JsonObject obj(String json)
	{
		return new JsonParser().parse(json).getAsJsonObject();
	}

	private static String sha256(byte[] data) throws Exception
	{
		byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
		StringBuilder sb = new StringBuilder();
		for (byte b : digest)
		{
			sb.append(String.format("%02x", b));
		}
		return sb.toString();
	}

	private static ClassLoader runeLiteClassLoader(Path runeliteJar, Path pluginJar) throws Exception
	{
		// RuneLite's real sideloaded PluginClassLoader: child-first over the plugin jar, falling
		// back to the client classloader (here the test JVM classpath containing runelite.jar).
		return net.runelite.client.plugins.PluginClassLoaderProbe.create(pluginJar.toFile(), ClassLoader.getSystemClassLoader());
	}

	public static void main(String[] args) throws Exception
	{
		try
		{
			if (args.length > 0 && args[0].equals("child"))
			{
				runChild(Paths.get(args[1]), Paths.get(args[2]), Integer.parseInt(args[3]), Paths.get(args[4]));
				System.exit(0);
			}
			if (args.length < 5 || !args[0].equals("run"))
			{
				System.err.println("Usage: RuneSyncContractTest run <runelite.jar> <runesync.jar> <port> <dataDir>");
				System.exit(2);
			}
			runParent(Paths.get(args[1]), Paths.get(args[2]), Integer.parseInt(args[3]), Paths.get(args[4]));
			System.out.println("RuneSyncContractTest: " + checks + " checks passed");
			System.exit(0);
		}
		catch (Throwable t)
		{
			System.err.println("RuneSyncContractTest FAILED: " + t);
			t.printStackTrace(System.err);
			System.exit(1);
		}
	}

	private static void runChild(Path runeliteJar, Path pluginJar, int port, Path dataDir) throws Exception
	{
		ClassLoader loader = runeLiteClassLoader(runeliteJar, pluginJar);
		Class<?> bridge = loader.loadClass("net.runelite.client.plugins.runesync.RuneSyncBridge");
		Method start = bridge.getMethod("start", int.class, Path.class, boolean.class);
		Method stop = bridge.getMethod("stop");
		Object ok = start.invoke(null, port, dataDir, false);
		if (!Boolean.TRUE.equals(ok))
		{
			throw new IllegalStateException("child server failed to start");
		}
		try
		{
			Resp health = get("http://127.0.0.1:" + port + "/api/health");
			if (health.status != 200 || !health.body.contains("\"status\":\"ok\""))
			{
				throw new IllegalStateException("child health failed: " + health.status + " " + health.body);
			}
			Resp profile = get("http://127.0.0.1:" + port + "/api/profiles/ContractTest");
			if (profile.status != 200)
			{
				throw new IllegalStateException("persisted profile missing after restart: " + profile.status + " " + profile.body);
			}
			JsonObject p = obj(profile.body);
			JsonObject summary = p.getAsJsonObject("summary");
			if (summary.get("lootKills").getAsLong() != 5 || summary.get("bankValue").getAsLong() <= 0 || summary.get("totalLevel").getAsLong() <= 0)
			{
				throw new IllegalStateException("persisted profile data mismatch: " + summary);
			}
			Resp setup = get("http://127.0.0.1:" + port + "/api/setup");
			JsonObject s = obj(setup.body);
			JsonObject first = s.getAsJsonArray("recentSyncs").get(0).getAsJsonObject();
			if (!"ContractTest".equals(first.get("username").getAsString()))
			{
				throw new IllegalStateException("sync log not persisted");
			}
			System.out.println("CHILD OK: profile, loot, bank, XP and sync log persisted across server restart");
		}
		finally
		{
			stop.invoke(null);
		}
	}

	private static void runParent(Path runeliteJar, Path pluginJar, int port, Path dataDir) throws Exception
	{
		Files.createDirectories(dataDir);
		ClassLoader loader = runeLiteClassLoader(runeliteJar, pluginJar);
		// Simulate RuneLite's sideloaded plugin scan: every class in the plugin jar must load.
		com.google.common.reflect.ClassPath pluginScan = com.google.common.reflect.ClassPath.from(loader);
		int scanned = 0;
		for (com.google.common.reflect.ClassPath.ClassInfo info : pluginScan.getAllClasses())
		{
			info.load();
			scanned++;
		}
		check(scanned > 3 && scanned < 200, "plugin jar is small and every class loads in a RuneLite-like loader (" + scanned + " classes)");
		Class<?> pluginClass = loader.loadClass("net.runelite.client.plugins.runesync.RuneSyncPlugin");
		java.lang.annotation.Annotation descriptor = pluginClass.getAnnotation((Class) loader.loadClass("net.runelite.client.plugins.PluginDescriptor"));
		check(descriptor != null, "RuneSyncPlugin has @PluginDescriptor");
		eq("RuneSync", descriptor.getClass().getMethod("name").invoke(descriptor), "plugin descriptor name is RuneSync");
		check(java.util.Arrays.asList((String[]) descriptor.getClass().getMethod("tags").invoke(descriptor)).contains("runesync"), "plugin descriptor tags include runesync");
		boolean providesConfig = false;
		for (java.lang.reflect.Method m : pluginClass.getDeclaredMethods())
		{
			if (m.isAnnotationPresent(com.google.inject.Provides.class) && m.getReturnType().getName().equals("net.runelite.client.plugins.runesync.RuneSyncConfig") && m.getParameterCount() == 1)
			{
				providesConfig = true;
			}
		}
		// RuneLite creates a child Guice injector with the plugin instance as a module; a config
		// interface is only bound when the plugin has a @Provides method for it.
		check(providesConfig, "RuneSyncPlugin has a @Provides RuneSyncConfig method for RuneLite's plugin injector");
		Class<?> configInterface = loader.loadClass("net.runelite.client.plugins.runesync.RuneSyncConfig");
		Object configGroup = configInterface.getAnnotation((Class) loader.loadClass("net.runelite.client.config.ConfigGroup"));
		check(configGroup != null && "runesync".equals(configGroup.getClass().getMethod("value").invoke(configGroup)), "RuneSyncConfig is @ConfigGroup(\"runesync\")");

		Class<?> bridge = loader.loadClass("net.runelite.client.plugins.runesync.RuneSyncBridge");
		Method start = bridge.getMethod("start", int.class, Path.class, boolean.class);
		Method stop = bridge.getMethod("stop");
		Method isRunning = bridge.getMethod("isRunning");
		Object ok = start.invoke(null, port, dataDir, false);
		eq(Boolean.TRUE, ok, "embedded app started through the bridge");
		String base = "http://127.0.0.1:" + port;
		try
		{
			// ------------------------------------------------------------ health + seeds
			Resp health = get(base + "/api/health");
			eq(200, health.status, "health status");
			JsonObject h = obj(health.body);
			eq("ok", h.get("status").getAsString(), "health ok");
			eq("2.0.0", h.get("version").getAsString(), "server version");
			eq(2, h.get("profiles").getAsInt(), "two seeded profiles");

			Resp profiles = get(base + "/api/profiles");
			eq(2, obj(profiles.body).get("count").getAsInt(), "profiles listing");
			Resp baker = get(base + "/api/profiles/Bakerisbeter");
			eq(200, baker.status, "Bakerisbeter profile 200");
			JsonObject bakerProfile = obj(baker.body);
			JsonObject bs = bakerProfile.getAsJsonObject("summary");
			eq(24, bakerProfile.getAsJsonArray("skills").size(), "Bakerisbeter 24 skills");
			eq(1791L, bs.get("totalLevel").getAsLong(), "Bakerisbeter total level");
			eq(115L, bs.get("combatLevel").getAsLong(), "Bakerisbeter combat level");
			eq(94L, bs.get("questsCompleted").getAsLong(), "Bakerisbeter completed quests");
			eq(182L, bs.get("questPoints").getAsLong(), "Bakerisbeter quest points");
			eq(11L, bs.get("caPoints").getAsLong(), "Bakerisbeter CA points");
			eq(0L, bs.get("lootSources").getAsLong(), "Bakerisbeter has no invented loot");
			eq(48, bakerProfile.getAsJsonArray("achievementDiaryTiers").size(), "Bakerisbeter diary tiers");

			JsonObject demo = obj(get(base + "/api/profiles/Demo").body);
			JsonObject ds = demo.getAsJsonObject("summary");
			eq(2376L, ds.get("totalLevel").getAsLong(), "Demo total level");
			eq(15L, ds.get("lootSources").getAsLong(), "Demo loot sources");
			eq(2724L, ds.get("lootKills").getAsLong(), "Demo loot kills");
			eq(105L, ds.get("bankUniqueItems").getAsLong(), "Demo bank items");
			check(ds.get("bankValue").getAsLong() > 8_000_000_000L, "Demo bank value");
			eq(750L, ds.get("clogObtained").getAsLong(), "Demo clog obtained");
			int filled = 0;
			for (JsonElement e : demo.getAsJsonArray("equipment"))
			{
				if (!e.getAsJsonObject().get("itemId").isJsonNull())
				{
					filled++;
				}
			}
			eq(11, filled, "Demo worn equipment slots");

			JsonObject loot = obj(get(base + "/api/profiles/Demo/loot").body);
			eq(15, loot.getAsJsonArray("sources").size(), "Demo loot sources list");
			eq(15, loot.getAsJsonObject("totals").get("sources").getAsInt(), "Demo loot totals sources");
			check(obj(get(base + "/api/profiles/Demo/bank").body).getAsJsonArray("history").size() == 16, "Demo bank history");
			JsonObject xp = obj(get(base + "/api/profiles/Demo/xp?range=30d").body);
			check(xp.get("hasHistory").getAsBoolean(), "Demo XP history");
			eq(24, xp.getAsJsonArray("skills").size(), "Demo XP skill rows");
			check(xp.getAsJsonObject("gains").get("totalXp").getAsLong() > 30_000_000L, "Demo 30d XP gains");
			eq(24, obj(get(base + "/api/profiles/Demo/hiscores").body).getAsJsonArray("skills").size(), "hiscores skills");
			eq(1, obj(get(base + "/api/search?q=bak").body).getAsJsonArray("profiles").size(), "profile search");

			// ------------------------------------------------------------ manifest + static
			JsonObject manifest = obj(get(base + "/api/manifest").body);
			eq(211, manifest.getAsJsonArray("questIds").size(), "manifest quests");
			eq(21, manifest.getAsJsonArray("combatAchievementVarps").size(), "manifest CA varps");
			eq(12, manifest.getAsJsonArray("diaries").size(), "manifest diaries");
			check(manifest.getAsJsonObject("itemLookup").size() > 1500, "manifest item lookup");
			eq(1_000_000, manifest.get("valuableDropThreshold").getAsInt(), "manifest valuable drop threshold");

			Resp index = get(base + "/");
			eq(200, index.status, "index 200");
			check(index.body.contains("RuneSync") && index.body.contains("id=\"app\""), "index page is RuneSync shell");
			String csp = header(index, "content-security-policy");
			check(csp != null && csp.contains("default-src 'self'") && csp.contains("script-src 'self'"), "index CSP");
			eq("DENY", header(index, "x-frame-options"), "x-frame-options");
			eq(200, get(base + "/Bakerisbeter").status, "SPA fallback profile route");
			eq(200, get(base + "/Demo/loot").status, "SPA fallback loot route");
			Resp appJs = get(base + "/js/app.js");
			eq(200, appJs.status, "static js");
			check(header(appJs, "content-type").startsWith("text/javascript"), "js content type");
			eq(200, get(base + "/data/game.json").status, "static game data");
			eq(404, get(base + "/assets/nope.png").status, "missing asset 404");
			eq(404, get(base + "/assets/..%2f..%2fseed%2fbakerisbeter.json").status, "path traversal blocked");
			Resp icon = get(base + "/api/items/icon/22486.png");
			eq(200, icon.status, "seeded item icon");
			check(header(icon, "content-type").startsWith("image/png"), "icon content type");

			// ------------------------------------------------------------ setup + jar + host guard
			byte[] jarBytes = Files.readAllBytes(pluginJar);
			String jarSha = sha256(jarBytes);
			Resp setup = get(base + "/api/setup");
			eq(200, setup.status, "setup 200");
			JsonObject setupJson = obj(setup.body);
			eq("RuneSync", setupJson.get("service").getAsString(), "setup service name");
			eq(base + "/api/sync", setupJson.get("syncUrl").getAsString(), "setup sync url");
			String key = setupJson.get("apiKey").getAsString();
			check(key.length() == 43, "sync key length");
			JsonObject plugin = setupJson.getAsJsonObject("plugin");
			check(plugin.get("available").getAsBoolean(), "plugin jar available");
			eq(jarSha, plugin.get("sha256").getAsString(), "setup plugin sha matches jar");
			eq((long) jarBytes.length, plugin.get("size").getAsLong(), "setup plugin size");
			Resp jarResp = http("GET", base + "/api/plugin/runesync.jar", null, null, null);
			eq(200, jarResp.status, "plugin jar download");
			eq(jarBytes.length, jarResp.bytes.length, "plugin jar download size");
			eq(jarSha, sha256(jarResp.bytes), "plugin jar download bytes match the built jar");
			Resp jarShaResp = get(base + "/api/plugin/runesync.jar.sha256");
			eq(jarSha, jarShaResp.body.trim(), "sha256 endpoint");

			// Foreign Host is rejected before anything is served; loopback Host works.
			String rawResult = rawRequest(port, "Host: evil.example:" + port);
			int rawStatus = Integer.parseInt(rawResult.substring(9, 12));
			check(rawStatus == 400 || rawStatus == 403, "foreign Host rejected (status " + rawStatus + ")");
			check(!rawResult.contains(key), "foreign Host response never contains sync key");
			String localResult = rawRequest(port, "Host: localhost:" + port);
			check(localResult.startsWith("HTTP/1.1 200"), "loopback Host accepted");
			check(!localResult.contains("evil.example"), "sanitized");

			// ------------------------------------------------------------ sync API contract
			eq(401, postJson(base + "/api/sync", "{}", "wrong-key").status, "wrong key rejected 401");
			eq(401, postJson(base + "/api/sync", "{}", null).status, "missing key rejected 401");
			eq(415, http("POST", base + "/api/sync", "{}".getBytes(StandardCharsets.UTF_8), "text/plain", key).status, "non-json content type rejected 415");
			Resp badJson = postJson(base + "/api/sync", "{not json", key);
			eq(400, badJson.status, "invalid JSON rejected");
			eq("validation_error", obj(badJson.body).get("code").getAsString(), "invalid JSON code");
			Resp badPayload = postJson(base + "/api/sync", "{\"username\":\"bad name!!\",\"skills\":{\"Attack\":1}}", key);
			eq(400, badPayload.status, "invalid payload rejected");
			eq("username", obj(badPayload.body).get("field").getAsString(), "validation field reported");
			byte[] huge = new byte[2 * 1024 * 1024 + 64];
			java.util.Arrays.fill(huge, (byte) ' ');
			huge[0] = '{';
			huge[1] = '}';
			Resp tooBig = http("POST", base + "/api/sync", huge, "application/json", key);
			eq(413, tooBig.status, "oversized body rejected 413");

			String sync1 = "{\"username\":\"ContractTest\",\"accountType\":0,\"skills\":{\"Attack\":100000,\"Hitpoints\":1154,\"Mining\":5000},\"syncId\":\"contract-sync-0001\",\"eventSource\":\"contract-test\",\"equipment\":[{\"slot\":\"head\",\"itemId\":26382,\"name\":\"Torva full helm\"}],\"bank\":{\"items\":[{\"id\":995,\"quantity\":50000},{\"id\":4151,\"quantity\":1}]},\"lootEvents\":[{\"eventId\":\"contract-loot-0001\",\"source\":\"Vorkath\",\"sourceType\":\"NPC\",\"items\":[{\"id\":11286,\"quantity\":1},{\"id\":536,\"quantity\":5}]}],\"lootHistory\":[{\"source\":\"Zulrah\",\"sourceType\":\"NPC\",\"kills\":3,\"items\":[{\"id\":12932,\"quantity\":1}]}]}";
			Resp r1 = postJson(base + "/api/sync", sync1, key);
			eq(200, r1.status, "first sync 200");
			JsonObject first = obj(r1.body);
			check(first.get("ok").getAsBoolean() && !first.get("duplicate").getAsBoolean(), "first sync ok, not duplicate");
			check(first.getAsJsonArray("newActivities").size() == 0, "first sync is baseline (no activities)");
			eq(1, first.getAsJsonObject("trackers").get("lootEvents").getAsInt(), "first sync accepted live loot");
			eq(1, first.getAsJsonObject("trackers").get("lootHistory").getAsInt(), "first sync accepted loot history");
			check(first.getAsJsonObject("trackers").get("bankSnapshot").getAsBoolean(), "first sync bank snapshot");
			check(first.getAsJsonObject("trackers").get("equipmentUpdated").getAsBoolean(), "first sync equipment");
			check(first.getAsJsonObject("trackers").get("xpSnapshot").getAsBoolean(), "first sync xp snapshot");

			Resp dup = postJson(base + "/api/sync", sync1, key);
			eq(200, dup.status, "duplicate sync 200");
			check(obj(dup.body).get("duplicate").getAsBoolean(), "same syncId is idempotent duplicate");
			eq(1, obj(get(base + "/api/profiles/ContractTest/loot").body).getAsJsonObject("totals").get("liveEvents").getAsInt(), "duplicate sync does not double-count loot events");

			Thread.sleep(120);
			String sync2 = "{\"username\":\"ContractTest\",\"accountType\":0,\"skills\":{\"Attack\":1250000,\"Hitpoints\":1154,\"Mining\":5000},\"syncId\":\"contract-sync-0002\",\"eventSource\":\"contract-test\",\"quests\":{\"6\":2},\"items\":{\"4151\":1},\"lootEvents\":[{\"eventId\":\"contract-loot-0002\",\"source\":\"Vorkath\",\"sourceType\":\"NPC\",\"items\":[{\"id\":11286,\"quantity\":1}]}],\"bank\":{\"items\":[{\"id\":995,\"quantity\":60000},{\"id\":4151,\"quantity\":1}]},\"equipment\":[]}";
			Resp r2 = postJson(base + "/api/sync", sync2, key);
			eq(200, r2.status, "second sync 200");
			JsonObject second = obj(r2.body);
			java.util.Set<String> types = new java.util.HashSet<>();
			for (JsonElement a : second.getAsJsonArray("newActivities"))
			{
				types.add(a.getAsJsonObject().get("type").getAsString());
			}
			check(types.contains("level_up"), "second sync level_up activity");
			check(types.contains("quest_completed"), "second sync quest_completed activity");
			check(types.contains("new_item_obtained"), "second sync new_item_obtained activity");
			check(types.contains("valuable_drop"), "second sync valuable_drop activity derived from live loot");
			check(second.getAsJsonObject("trackers").get("bankSnapshot").getAsBoolean(), "second sync new bank snapshot");
			check(second.getAsJsonObject("trackers").get("equipmentUpdated").getAsBoolean(), "second sync equipment cleared");
			eq(1, second.getAsJsonObject("trackers").get("lootEvents").getAsInt(), "second sync accepted new loot event");
			Resp dup2 = postJson(base + "/api/sync", sync2, key);
			check(obj(dup2.body).get("duplicate").getAsBoolean(), "second sync replay is duplicate");
			eq(4, obj(dup2.body).getAsJsonArray("newActivities").size(), "replay does not add activities");

			// ------------------------------------------------------------ synced profile on the site
			JsonObject profile = obj(get(base + "/api/profiles/ContractTest").body);
			JsonObject ps = profile.getAsJsonObject("summary");
			eq(5L, ps.get("lootKills").getAsLong(), "synced loot kills = history + live");
			eq(2L, ps.get("lootSources").getAsLong(), "synced loot sources");
			check(ps.get("bankValue").getAsLong() > 50_000L, "synced bank valued");
			eq(0L, ps.get("equipmentValue").getAsLong(), "cleared equipment has zero value");
			eq(1L, ps.get("clogObtained").getAsLong(), "synced collection log item");
			check(ps.get("combatLevel").getAsLong() == 27L, "synced combat level matches XP table");

			JsonObject ctLoot = obj(get(base + "/api/profiles/ContractTest/loot").body);
			eq(5L, ctLoot.getAsJsonObject("totals").get("kills").getAsLong(), "loot endpoint kills");
			eq(2, ctLoot.getAsJsonArray("sources").size(), "loot endpoint sources");
			JsonObject ctBank = obj(get(base + "/api/profiles/ContractTest/bank").body);
			eq(2L, ctBank.getAsJsonObject("totals").get("uniqueItems").getAsLong(), "bank endpoint unique items");
			eq(2, ctBank.getAsJsonArray("history").size(), "bank endpoint history points");
			JsonObject ctXp = obj(get(base + "/api/profiles/ContractTest/xp?range=7d").body);
			check(ctXp.get("hasHistory").getAsBoolean(), "xp endpoint history after two snapshots");
			eq(2, ctXp.get("snapshotCount").getAsInt(), "xp endpoint snapshots");
			check(ctXp.getAsJsonObject("gains").get("totalXp").getAsLong() == 1_150_000L, "xp endpoint gains");
			JsonObject acts = obj(get(base + "/api/profiles/ContractTest/activities?limit=2").body);
			eq(2, acts.getAsJsonArray("activities").size(), "activity pagination limit");
			check(acts.get("hasMore").getAsBoolean(), "activity pagination hasMore");
			JsonObject drops = obj(get(base + "/api/profiles/ContractTest/activities?types=valuable_drop").body);
			eq(1, drops.getAsJsonArray("activities").size(), "activity type filter");

			// Static site renders the synced profile (same JSON the SPA fetches).
			Resp siteProfile = get(base + "/ContractTest");
			eq(200, siteProfile.status, "synced profile SPA route 200");
			check(siteProfile.body.contains("RuneSync"), "SPA shell for synced profile");

			// ------------------------------------------------------------ stop does not exit the JVM
			stop.invoke(null);
			eq(Boolean.FALSE, isRunning.invoke(null), "server reports stopped");
			Thread.sleep(300);
			check(true, "JVM still alive after embedded Quarkus shutdown (no System.exit)");
		}
		finally
		{
			try
			{
				stop.invoke(null);
			}
			catch (Throwable ignored)
			{
			}
		}

		// ------------------------------------------------------------ persistence across a fresh process
		int childPort = freePort();
		List<String> cmd = List.of(
			Paths.get(System.getProperty("java.home"), "bin", "java").toString(),
			"-Xmx768m", "-cp", System.getProperty("java.class.path"),
			"net.runelite.client.plugins.runesync.RuneSyncContractTest", "child", runeliteJar.toString(), pluginJar.toString(), String.valueOf(childPort), dataDir.toString());
		ProcessBuilder pb = new ProcessBuilder(cmd);
		pb.redirectErrorStream(true);
		Process child = pb.start();
		String out = new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		boolean finished = child.waitFor(90, java.util.concurrent.TimeUnit.SECONDS);
		if (!finished)
		{
			child.destroyForcibly();
		}
		if (child.exitValue() != 0)
		{
			System.err.println(out);
		}
		eq(0, child.exitValue(), "second process restart check");
		check(out.contains("CHILD OK"), "profile, loot, bank, XP and sync log persisted across process restart");
	}

	private static String header(Resp resp, String name)
	{
		for (Map.Entry<String, List<String>> e : resp.headers.entrySet())
		{
			if (e.getKey() != null && e.getKey().equalsIgnoreCase(name) && e.getValue() != null && !e.getValue().isEmpty())
			{
				return e.getValue().get(0);
			}
		}
		return null;
	}

	private static String rawRequest(int port, String hostHeader) throws Exception
	{
		try (Socket socket = new Socket())
		{
			socket.connect(new InetSocketAddress("127.0.0.1", port), 5000);
			socket.setSoTimeout(5000);
			String request = "GET /api/setup HTTP/1.1\r\n" + hostHeader + "\r\nConnection: close\r\n\r\n";
			socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
			socket.getOutputStream().flush();
			byte[] data = socket.getInputStream().readAllBytes();
			return new String(data, StandardCharsets.UTF_8);
		}
	}
}
