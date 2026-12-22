package net.runelite.client.plugins.runesync.server;

import io.vertx.ext.web.RoutingContext;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** JSON API served by the embedded Quarkus application. */
@Path("/api")
public class ApiResource
{
	private static final Pattern HOST_HEADER_RE = Pattern.compile("^[A-Za-z0-9.\\-:\\[\\]]{1,255}$");
	private static final long MAX_BODY_BYTES = 2 * 1024 * 1024;

	private static Response json(Object entity, int status)
	{
		return Response.status(status).type(MediaType.APPLICATION_JSON_TYPE).entity(entity).build();
	}

	private static Response ok(Object entity)
	{
		return json(entity, 200);
	}

	private static String remoteIp(RoutingContext ctx)
	{
		try
		{
			return ctx.request().remoteAddress().hostAddress();
		}
		catch (RuntimeException e)
		{
			return "127.0.0.1";
		}
	}

	private static boolean isLoopback(String ip)
	{
		if (ip == null)
		{
			return false;
		}
		return ip.equals("127.0.0.1") || ip.equals("::1") || ip.equals("0:0:0:0:0:0:0:1") || ip.equals("localhost") || ip.startsWith("127.") || ip.startsWith("::ffff:127.");
	}

	private static AppContext app()
	{
		return AppContext.require();
	}

	private void maybeRefreshPrices(AppContext app)
	{
		if (app.priceRefresh && app.prices != null)
		{
			app.prices.refreshAsync(false);
		}
	}

	// ------------------------------------------------------------------ basics
	@GET
	@Path("health")
	@Produces(MediaType.APPLICATION_JSON)
	public Response health()
	{
		AppContext app = AppContext.get();
		boolean healthy = app != null && app.db != null && app.db.ping();
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("status", healthy ? "ok" : "degraded");
		payload.put("version", AppContext.VERSION);
		payload.put("time", J.utcNow());
		payload.put("profiles", app != null && app.db != null ? app.db.countProfiles() : 0);
		payload.put("database", healthy ? "ok" : "error");
		return json(payload, healthy ? 200 : 503);
	}

	@GET
	@Path("manifest")
	@Produces(MediaType.APPLICATION_JSON)
	public Response manifest()
	{
		AppContext app = app();
		return Response.ok(app.game.manifest(app.VERSION)).header("Cache-Control", "no-cache").build();
	}

	@GET
	@Path("setup")
	@Produces(MediaType.APPLICATION_JSON)
	public Response setup(@Context RoutingContext ctx)
	{
		AppContext app = app();
		String hostHeader = ctx.request().getHeader("Host");
		if (hostHeader == null)
		{
			hostHeader = "";
		}
		boolean hostAllowed = true;
		if (!hostHeader.isEmpty())
		{
			String hostname = StaticRoutes.hostnameFromHeader(hostHeader);
			hostAllowed = HOST_HEADER_RE.matcher(hostHeader).matches() && !hostname.isEmpty() && StaticRoutes.isLoopbackHostname(hostname);
		}
		String origin = hostAllowed && !hostHeader.isEmpty() ? "http://" + hostHeader : "http://127.0.0.1:" + app.port;
		boolean loopbackClient = isLoopback(remoteIp(ctx)) && hostAllowed;
		String key = app.configStore.syncKey();

		boolean jarAvailable = false;
		String sha256 = null;
		Long jarSize = null;
		if (app.pluginJar != null && java.nio.file.Files.isRegularFile(app.pluginJar))
		{
			try
			{
				byte[] raw = java.nio.file.Files.readAllBytes(app.pluginJar);
				jarAvailable = true;
				jarSize = (long) raw.length;
				sha256 = sha256Hex(raw);
			}
			catch (Exception ignored)
			{
			}
		}
		Map<String, Object> plugin = new LinkedHashMap<>();
		plugin.put("version", app.VERSION);
		plugin.put("available", jarAvailable);
		plugin.put("url", origin + "/api/plugin/runesync.jar");
		plugin.put("sha256", sha256);
		plugin.put("size", jarSize);
		plugin.put("defaultEndpoint", "http://127.0.0.1:" + app.port);

		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("service", "RuneSync");
		payload.put("version", app.VERSION);
		payload.put("endpoint", origin);
		payload.put("syncUrl", origin + "/api/sync");
		payload.put("manifestUrl", origin + "/api/manifest");
		payload.put("apiHeader", "X-API-Key");
		payload.put("apiKey", loopbackClient ? key : null);
		payload.put("apiKeyHint", key != null && key.length() >= 4 ? "…" + key.substring(key.length() - 4) : null);
		payload.put("apiKeySource", "data/config.json");
		payload.put("plugin", plugin);
		payload.put("listen", J.map("host", "127.0.0.1", "port", app.port, "loopbackOnly", true));
		payload.put("recentSyncs", app.service.getSyncLog(15));
		payload.put("serverTime", J.utcNow());
		return ok(payload);
	}

	public static String sha256Hex(byte[] data)
	{
		try
		{
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
			StringBuilder sb = new StringBuilder();
			for (byte b : digest)
			{
				sb.append(String.format("%02x", b));
			}
			return sb.toString();
		}
		catch (Exception e)
		{
			throw new IllegalStateException(e);
		}
	}

	@GET
	@Path("plugin/{name}")
	public Response pluginAsset(@PathParam("name") String name)
	{
		AppContext app = app();
		if (!name.equals("runesync.jar") && !name.equals("runesync.jar.sha256"))
		{
			throw ApiException.notFound("Unknown plugin asset");
		}
		if (app.pluginJar == null || !java.nio.file.Files.isRegularFile(app.pluginJar))
		{
			throw ApiException.notFound("Plugin jar is not available from this runtime. Run in game or download it from the plugin release.");
		}
		try
		{
			byte[] raw = java.nio.file.Files.readAllBytes(app.pluginJar);
			if (name.endsWith(".sha256"))
			{
				byte[] digest = sha256Hex(raw).getBytes(StandardCharsets.US_ASCII);
				return Response.ok(digest).type("text/plain; charset=utf-8").header("Cache-Control", "no-store").header("X-Content-Type-Options", "nosniff").build();
			}
			return Response.ok(raw).type("application/java-archive")
				.header("Content-Disposition", "attachment; filename=\"runesync.jar\"")
				.header("Cache-Control", "no-store").header("X-Content-Type-Options", "nosniff").build();
		}
		catch (java.io.IOException e)
		{
			throw new ApiException(500, "internal_error", "Could not read the plugin jar");
		}
	}

	@GET
	@Path("items/icon/{file}")
	public Response itemIcon(@PathParam("file") String file)
	{
		AppContext app = app();
		java.util.regex.Matcher m = Pattern.compile("(\\d{1,8})\\.png").matcher(file);
		if (!m.matches())
		{
			throw ApiException.notFound("Unknown item icon");
		}
		byte[] data = app.icons.getIcon(Integer.parseInt(m.group(1)));
		if (data == null)
		{
			throw ApiException.notFound("Item icon not available");
		}
		return Response.ok(data).type("image/png").header("Cache-Control", "public, max-age=86400").header("X-Content-Type-Options", "nosniff").build();
	}

	@GET
	@Path("prices")
	@Produces(MediaType.APPLICATION_JSON)
	public Response prices()
	{
		return ok(J.map("prices", app().prices.status()));
	}

	@POST
	@Path("prices/refresh")
	@Consumes(MediaType.WILDCARD)
	@Produces(MediaType.APPLICATION_JSON)
	public Response refreshPrices(byte[] body)
	{
		if (body != null && body.length > 1024)
		{
			throw ApiException.validation("Request body is too large", "body");
		}
		AppContext app = app();
		boolean refreshed = app.prices.refresh(true);
		return ok(J.map("refreshed", refreshed, "prices", app.prices.status()));
	}

	// ---------------------------------------------------------------- profiles
	@GET
	@Path("profiles")
	@Produces(MediaType.APPLICATION_JSON)
	public Response profiles(@QueryParam("q") String q)
	{
		AppContext app = app();
		maybeRefreshPrices(app);
		List<Map<String, Object>> profiles = app.service.listProfiles(q);
		return ok(J.map("profiles", profiles, "count", profiles.size()));
	}

	@GET
	@Path("search")
	@Produces(MediaType.APPLICATION_JSON)
	public Response search(@QueryParam("q") String q, @QueryParam("limit") String limitRaw)
	{
		AppContext app = app();
		int limit = intParam(limitRaw, "limit", 8, 1, 25);
		return ok(J.map("profiles", app.service.search(q == null ? "" : q, limit)));
	}

	@GET
	@Path("profiles/{username}")
	@Produces(MediaType.APPLICATION_JSON)
	public Response profile(@PathParam("username") String username)
	{
		AppContext app = app();
		maybeRefreshPrices(app);
		return ok(app.service.getProfile(username));
	}

	@GET
	@Path("profiles/{username}/activities")
	@Produces(MediaType.APPLICATION_JSON)
	public Response activities(@PathParam("username") String username, @QueryParam("limit") String limitRaw, @QueryParam("cursor") String cursor, @QueryParam("types") String typesRaw)
	{
		AppContext app = app();
		int limit = intParam(limitRaw, "limit", 20, 1, 100);
		List<String> types = null;
		if (typesRaw != null && !typesRaw.isEmpty())
		{
			types = new ArrayList<>();
			for (String t : typesRaw.split(","))
			{
				if (!t.trim().isEmpty())
				{
					types.add(t.trim());
				}
			}
		}
		return ok(app.service.getActivities(username, limit, cursor, types));
	}

	@GET
	@Path("profiles/{username}/hiscores")
	@Produces(MediaType.APPLICATION_JSON)
	public Response hiscores(@PathParam("username") String username)
	{
		return ok(app().service.getHiscores(username));
	}

	@GET
	@Path("profiles/{username}/loot")
	@Produces(MediaType.APPLICATION_JSON)
	public Response loot(@PathParam("username") String username, @QueryParam("source") String source, @QueryParam("events") String eventsRaw)
	{
		AppContext app = app();
		int events = intParam(eventsRaw, "events", 25, 1, 100);
		maybeRefreshPrices(app);
		return ok(app.trackers.getLoot(username, source == null || source.isEmpty() ? null : source, events));
	}

	@GET
	@Path("profiles/{username}/bank")
	@Produces(MediaType.APPLICATION_JSON)
	public Response bank(@PathParam("username") String username)
	{
		AppContext app = app();
		maybeRefreshPrices(app);
		return ok(app.trackers.getBank(username));
	}

	@GET
	@Path("profiles/{username}/xp")
	@Produces(MediaType.APPLICATION_JSON)
	public Response xp(@PathParam("username") String username, @QueryParam("range") String range)
	{
		String key = range == null || range.isEmpty() ? "7d" : range;
		return ok(app().trackers.getXp(username, key));
	}

	// -------------------------------------------------------------------- sync
	@POST
	@Path("sync")
	@Consumes(MediaType.WILDCARD)
	@Produces(MediaType.APPLICATION_JSON)
	public Response sync(@Context RoutingContext ctx, byte[] body)
	{
		AppContext app = app();
		String supplied = ctx.request().getHeader("X-API-Key");
		if (supplied == null || supplied.isEmpty())
		{
			String auth = ctx.request().getHeader("Authorization");
			if (auth != null && auth.toLowerCase().startsWith("bearer "))
			{
				supplied = auth.substring(7).trim();
			}
		}
		String expected = app.configStore.syncKey();
		if (supplied == null || !MessageDigest.isEqual(supplied.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8)))
		{
			throw ApiException.unauthorized();
		}
		byte[] raw = body == null ? new byte[0] : body;
		if (raw.length > MAX_BODY_BYTES)
		{
			throw new ApiException(413, "payload_too_large", "Request body exceeds " + MAX_BODY_BYTES + " bytes");
		}
		String contentType = ctx.request().getHeader("Content-Type");
		if (contentType == null || !contentType.toLowerCase().startsWith("application/json"))
		{
			throw new ApiException(415, "unsupported_media_type", "Content-Type must be application/json");
		}
		JsonNodeLike parsed;
		try
		{
			parsed = new JsonNodeLike(J.parse(new String(raw, StandardCharsets.UTF_8)));
		}
		catch (RuntimeException e)
		{
			throw ApiException.validation("Request body is not valid JSON", null);
		}
		Payload payload = Validation.validate(parsed.node, app.game);
		Map<String, Object> result = app.service.sync(payload);
		return ok(result);
	}

	private static final class JsonNodeLike
	{
		final com.fasterxml.jackson.databind.JsonNode node;

		JsonNodeLike(com.fasterxml.jackson.databind.JsonNode node)
		{
			this.node = node;
		}
	}

	private static int intParam(String raw, String name, int def, int low, int high)
	{
		if (raw == null || raw.isEmpty())
		{
			return def;
		}
		int value;
		try
		{
			value = Integer.parseInt(raw.trim());
		}
		catch (NumberFormatException e)
		{
			throw ApiException.validation(name + " must be an integer", name);
		}
		if (value < low || value > high)
		{
			throw ApiException.validation(name + " must be between " + low + " and " + high, name);
		}
		return value;
	}
}
