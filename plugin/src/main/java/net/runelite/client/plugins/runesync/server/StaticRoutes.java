package net.runelite.client.plugins.runesync.server;

import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.http.HttpServerResponse;
import io.vertx.ext.web.Router;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;

/** Serves the bundled web app (SPA + static assets) and rejects foreign Host headers. */
@ApplicationScoped
public class StaticRoutes
{
	public static final String CSP = "default-src 'self'; img-src 'self' data: https://oldschool.runescape.wiki; style-src 'self' 'unsafe-inline'; script-src 'self'; connect-src 'self'; font-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'";

	private static final Set<String> STATIC_PREFIXES = Set.of("/assets/", "/data/", "/css/", "/js/", "/favicon.ico", "/robots.txt");
	private static final Map<String, String> MIME = Map.ofEntries(
		Map.entry(".html", "text/html; charset=utf-8"), Map.entry(".css", "text/css; charset=utf-8"),
		Map.entry(".js", "text/javascript; charset=utf-8"), Map.entry(".mjs", "text/javascript; charset=utf-8"),
		Map.entry(".json", "application/json; charset=utf-8"), Map.entry(".png", "image/png"),
		Map.entry(".jpg", "image/jpeg"), Map.entry(".jpeg", "image/jpeg"), Map.entry(".webp", "image/webp"),
		Map.entry(".svg", "image/svg+xml"), Map.entry(".ico", "image/x-icon"), Map.entry(".woff", "font/woff"),
		Map.entry(".woff2", "font/woff2"), Map.entry(".ttf", "font/ttf"), Map.entry(".txt", "text/plain; charset=utf-8"),
		Map.entry(".webmanifest", "application/manifest+json"), Map.entry(".map", "application/json; charset=utf-8"));

	void register(@Observes Router router)
	{
		// Host header guard for a loopback-only server (blocks DNS-rebinding pages).
		router.route().order(-10000).handler(ctx ->
		{
			String hostname = hostnameFromHeader(ctx.request().getHeader("Host"));
			if (hostname.isEmpty())
			{
				sendJson(ctx, 403, "{\"error\":\"Requests to this local server must use a loopback Host name\",\"code\":\"host_not_allowed\"}");
				return;
			}
			ctx.next();
		});
		router.routeWithRegex("^(?!/api(?:/|$)).*").handler(this::handleStatic);
	}

	public static String hostnameFromHeader(String value)
	{
		String host = value == null ? "" : value.trim().toLowerCase();
		if (host.isEmpty())
		{
			return "";
		}
		if (host.startsWith("["))
		{
			int end = host.indexOf(']');
			return end > 1 ? host.substring(1, end) : "";
		}
		int colon = host.indexOf(':');
		return colon >= 0 ? host.substring(0, colon) : host;
	}

	public static boolean isLoopbackHostname(String hostname)
	{
		String name = hostname == null ? "" : hostname.trim().toLowerCase();
		if (name.equals("localhost") || name.equals("::1"))
		{
			return true;
		}
		String[] parts = name.split("\\.");
		if (parts.length != 4 || !parts[0].equals("127"))
		{
			return false;
		}
		for (int i = 1; i < 4; i++)
		{
			try
			{
				int v = Integer.parseInt(parts[i]);
				if (v < 0 || v > 255)
				{
					return false;
				}
			}
			catch (NumberFormatException e)
			{
				return false;
			}
		}
		return true;
	}

	private void handleStatic(RoutingContext ctx)
	{
		HttpServerRequest req = ctx.request();
		HttpServerResponse resp = baseResponse(ctx);
		String method = req.method().name();
		if (!method.equals("GET") && !method.equals("HEAD"))
		{
			resp.putHeader("Allow", "GET, HEAD");
			sendJson(ctx, 405, "{\"error\":\"Method " + method + " not allowed\",\"code\":\"method_not_allowed\"}");
			return;
		}
		String decoded = decodePath(req.path());
		if (decoded.equals("/api") || decoded.startsWith("/api/"))
		{
			sendText(ctx, 404, "text/plain; charset=utf-8", "Not found", "no-store", false, method.equals("HEAD"));
			return;
		}
		int lastSlash = decoded.lastIndexOf('/');
		String last = lastSlash >= 0 ? decoded.substring(lastSlash + 1) : decoded;
		boolean asset = last.contains(".");
		if (!asset)
		{
			for (String prefix : STATIC_PREFIXES)
			{
				if (decoded.startsWith(prefix))
				{
					asset = true;
					break;
				}
			}
		}
		if (asset)
		{
			byte[] data = readWebResource(decoded);
			if (data == null)
			{
				sendText(ctx, 404, "text/plain; charset=utf-8", "Not found", "no-store", false, method.equals("HEAD"));
				return;
			}
			String suffix = "";
			int dot = last.lastIndexOf('.');
			if (dot >= 0)
			{
				suffix = last.substring(dot).toLowerCase();
			}
			String type = MIME.getOrDefault(suffix, "application/octet-stream");
			String cache = suffix.equals(".html") ? "no-cache" : (suffix.equals(".json") || suffix.equals(".txt")) ? "no-cache" : "public, max-age=3600";
			sendBytes(ctx, 200, type, data, cache, suffix.equals(".html"), method.equals("HEAD"));
			return;
		}
		byte[] index = readWebResource("/index.html");
		if (index == null)
		{
			sendText(ctx, 503, "text/plain; charset=utf-8", "RuneSync frontend is missing from the plugin jar.", "no-store", false, method.equals("HEAD"));
			return;
		}
		sendBytes(ctx, 200, "text/html; charset=utf-8", index, "no-cache", true, method.equals("HEAD"));
	}

	private static String decodePath(String path)
	{
		try
		{
			return URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8);
		}
		catch (IllegalArgumentException e)
		{
			return path;
		}
	}

	private static byte[] readWebResource(String decoded)
	{
		if (decoded.contains("\u0000") || decoded.contains(".."))
		{
			return null;
		}
		String rel = decoded;
		while (rel.startsWith("/"))
		{
			rel = rel.substring(1);
		}
		if (rel.isEmpty() || rel.endsWith("/"))
		{
			rel = rel + "index.html";
		}
		try
		{
			return Resources.bytes("runesync/web/" + rel);
		}
		catch (Exception e)
		{
			return null;
		}
	}

	private static HttpServerResponse baseResponse(RoutingContext ctx)
	{
		HttpServerResponse resp = ctx.response();
		resp.putHeader("X-Content-Type-Options", "nosniff");
		resp.putHeader("Referrer-Policy", "same-origin");
		resp.putHeader("X-Frame-Options", "DENY");
		resp.putHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
		return resp;
	}

	private static void sendBytes(RoutingContext ctx, int status, String type, byte[] data, String cache, boolean csp, boolean head)
	{
		HttpServerResponse resp = baseResponse(ctx);
		resp.setStatusCode(status);
		resp.putHeader("Content-Type", type);
		resp.putHeader("Content-Length", String.valueOf(data.length));
		resp.putHeader("Cache-Control", cache);
		if (csp)
		{
			resp.putHeader("Content-Security-Policy", CSP);
		}
		if (head)
		{
			resp.end();
		}
		else
		{
			resp.end(Buffer.buffer(data));
		}
	}

	private static void sendText(RoutingContext ctx, int status, String type, String text, String cache, boolean csp, boolean head)
	{
		sendBytes(ctx, status, type, text.getBytes(StandardCharsets.UTF_8), cache, csp, head);
	}

	static void sendJson(RoutingContext ctx, int status, String json)
	{
		HttpServerResponse resp = baseResponse(ctx);
		resp.setStatusCode(status);
		resp.putHeader("Content-Type", "application/json; charset=utf-8");
		resp.putHeader("Cache-Control", "no-store");
		resp.end(Buffer.buffer(json.getBytes(StandardCharsets.UTF_8)));
	}
}
