package net.runelite.client.plugins.runeprogress;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Minimal HTTP client for the local RuneProgress API (no RuneLite client APIs touched here). */
final class SyncClient
{
	private static final String USER_AGENT = "RuneLite/RuneProgress/1.0.0";
	private final Gson gson;

	SyncClient(Gson gson)
	{
		this.gson = gson;
	}

	static String normalizeBase(String endpoint)
	{
		String base = endpoint == null ? "" : endpoint.trim();
		while (base.endsWith("/"))
		{
			base = base.substring(0, base.length() - 1);
		}
		if (base.endsWith("/api/sync"))
		{
			base = base.substring(0, base.length() - "/api/sync".length());
		}
		return base;
	}

	static String syncUrl(String endpoint)
	{
		return normalizeBase(endpoint) + "/api/sync";
	}

	static String manifestUrl(String endpoint)
	{
		return normalizeBase(endpoint) + "/api/manifest";
	}

	static ManifestData parseManifest(JsonObject root)
	{
		ManifestData manifest = new ManifestData();
		if (root == null)
		{
			return manifest;
		}
		manifest.version = stringOr(root, "version", "");
		manifest.questIds = intArray(root.get("questIds"));
		manifest.combatAchievementVarps = intArray(root.get("combatAchievementVarps"));
		if (root.has("valuableDropThreshold") && root.get("valuableDropThreshold").isJsonPrimitive())
		{
			manifest.valuableDropThreshold = root.get("valuableDropThreshold").getAsInt();
		}
		JsonElement diariesElement = root.get("diaries");
		if (diariesElement != null && diariesElement.isJsonArray())
		{
			for (JsonElement element : diariesElement.getAsJsonArray())
			{
				if (!element.isJsonObject())
				{
					continue;
				}
				JsonObject object = element.getAsJsonObject();
				ManifestData.DiaryInfo diary = new ManifestData.DiaryInfo();
				diary.areaId = object.has("areaId") ? object.get("areaId").getAsInt() : -1;
				int[] counts = intArray(object.get("taskCounts"));
				diary.taskCounts = new int[]{0, 0, 0, 0};
				for (int i = 0; i < Math.min(4, counts.length); i++)
				{
					diary.taskCounts[i] = Math.max(0, counts[i]);
				}
				if (diary.areaId >= 0)
				{
					manifest.diaries.add(diary);
				}
			}
		}
		JsonElement lookupElement = root.get("itemLookup");
		if (lookupElement != null && lookupElement.isJsonObject())
		{
			for (Map.Entry<String, JsonElement> entry : lookupElement.getAsJsonObject().entrySet())
			{
				if (entry.getValue().isJsonPrimitive())
				{
					try
					{
						manifest.itemLookup.put(entry.getKey().toLowerCase(), entry.getValue().getAsInt());
					}
					catch (NumberFormatException ignored)
					{
						// skip malformed entry
					}
				}
			}
		}
		return manifest;
	}

	ManifestData fetchManifest(String endpoint) throws ApiException
	{
		HttpURLConnection connection = null;
		try
		{
			URL url = new URL(manifestUrl(endpoint));
			connection = (HttpURLConnection) url.openConnection();
			connection.setRequestMethod("GET");
			connection.setConnectTimeout(2500);
			connection.setReadTimeout(5000);
			connection.setRequestProperty("Accept", "application/json");
			connection.setRequestProperty("User-Agent", USER_AGENT);
			int status = connection.getResponseCode();
			if (status < 200 || status >= 300)
			{
				throw new ApiException(status, "manifest_failed", "Could not load the tracker manifest (HTTP " + status + ").", false);
			}
			String body = readAll(connection.getInputStream());
			JsonObject root = gson.fromJson(body, JsonObject.class);
			if (root == null)
			{
				throw new ApiException(0, "manifest_failed", "The tracker manifest was empty.", false);
			}
			return parseManifest(root);
		}
		catch (JsonParseException e)
		{
			throw new ApiException(0, "manifest_failed", "The tracker manifest could not be parsed.", false);
		}
		catch (IOException e)
		{
			throw networkError(e);
		}
		finally
		{
			if (connection != null)
			{
				connection.disconnect();
			}
		}
	}

	SyncResponse postSync(String endpoint, String syncKey, String jsonBody) throws ApiException
	{
		HttpURLConnection connection = null;
		try
		{
			URL url = new URL(syncUrl(endpoint));
			connection = (HttpURLConnection) url.openConnection();
			connection.setRequestMethod("POST");
			connection.setConnectTimeout(3000);
			connection.setReadTimeout(20000);
			connection.setDoOutput(true);
			connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
			connection.setRequestProperty("Accept", "application/json");
			connection.setRequestProperty("User-Agent", USER_AGENT);
			connection.setRequestProperty("X-API-Key", syncKey);
			byte[] payload = jsonBody.getBytes(StandardCharsets.UTF_8);
			connection.setFixedLengthStreamingMode(payload.length);
			try (OutputStream out = connection.getOutputStream())
			{
				out.write(payload);
			}
			int status = connection.getResponseCode();
			InputStream stream = status >= 200 && status < 300 ? connection.getInputStream() : connection.getErrorStream();
			String body = stream == null ? "" : readAll(stream);
			JsonObject root = null;
			try
			{
				if (!body.isEmpty())
				{
					root = gson.fromJson(body, JsonObject.class);
				}
			}
			catch (JsonParseException ignored)
			{
				// handled below
			}
			if (status < 200 || status >= 300)
			{
				String code = root != null ? stringOr(root, "code", "http_" + status) : "http_" + status;
				String message = root != null ? stringOr(root, "error", "") : "";
				if (status == 401)
				{
					message = "Sync key rejected. Copy the key again from the site's Sync Setup panel.";
				}
				else if (message.isEmpty())
				{
					message = "Sync failed (HTTP " + status + ").";
				}
				throw new ApiException(status, code, message, false);
			}
			if (root == null)
			{
				throw new ApiException(0, "bad_response", "The server returned an empty response.", false);
			}
			return SyncResponse.from(root);
		}
		catch (IOException e)
		{
			throw networkError(e);
		}
		finally
		{
			if (connection != null)
			{
				connection.disconnect();
			}
		}
	}

	private static ApiException networkError(IOException e)
	{
		return new ApiException(0, "network_error", "Could not reach RuneProgress at the configured Endpoint URL. Is the local server running?", true);
	}

	private static String readAll(InputStream stream) throws IOException
	{
		try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream())
		{
			byte[] buffer = new byte[8192];
			int read;
			while ((read = in.read(buffer)) != -1)
			{
				out.write(buffer, 0, read);
				if (out.size() > 2_000_000)
				{
					throw new IOException("response too large");
				}
			}
			return out.toString(StandardCharsets.UTF_8.name());
		}
	}

	private static int[] intArray(JsonElement element)
	{
		if (element == null || !element.isJsonArray())
		{
			return new int[0];
		}
		JsonArray array = element.getAsJsonArray();
		int[] values = new int[array.size()];
		for (int i = 0; i < array.size(); i++)
		{
			try
			{
				values[i] = array.get(i).getAsInt();
			}
			catch (RuntimeException e)
			{
				values[i] = 0;
			}
		}
		return values;
	}

	private static String stringOr(JsonObject object, String key, String fallback)
	{
		if (object == null || !object.has(key) || !object.get(key).isJsonPrimitive())
		{
			return fallback;
		}
		return object.get(key).getAsString();
	}

	static final class SyncResponse
	{
		boolean ok;
		boolean duplicate;
		String username = "";
		int newItems;
		int newActivities;
		int newLootEvents;
		int newLootHistory;
		boolean bankSnapshot;
		boolean equipmentUpdated;

		static SyncResponse from(JsonObject root)
		{
			SyncResponse response = new SyncResponse();
			response.ok = root.has("ok") && root.get("ok").getAsBoolean();
			response.duplicate = root.has("duplicate") && root.get("duplicate").getAsBoolean();
			response.username = stringOr(root, "username", "");
			if (root.has("newItems") && root.get("newItems").isJsonPrimitive())
			{
				response.newItems = root.get("newItems").getAsInt();
			}
			if (root.has("newActivities") && root.get("newActivities").isJsonArray())
			{
				response.newActivities = root.get("newActivities").getAsJsonArray().size();
			}
			if (root.has("trackers") && root.get("trackers").isJsonObject())
			{
				JsonObject trackers = root.getAsJsonObject("trackers");
				response.newLootEvents = trackers.has("lootEvents") ? trackers.get("lootEvents").getAsInt() : 0;
				response.newLootHistory = trackers.has("lootHistory") ? trackers.get("lootHistory").getAsInt() : 0;
				response.bankSnapshot = trackers.has("bankSnapshot") && trackers.get("bankSnapshot").getAsBoolean();
				response.equipmentUpdated = trackers.has("equipmentUpdated") && trackers.get("equipmentUpdated").getAsBoolean();
			}
			return response;
		}
	}
}
