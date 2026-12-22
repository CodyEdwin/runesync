package net.runelite.client.plugins.runesync.server;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** JSON, map and timestamp helpers shared by the embedded RuneSync server. */
public final class J
{
	public static final ObjectMapper M = new ObjectMapper();
	private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

	private J()
	{
	}

	// ------------------------------------------------------------------ JSON
	public static ObjectNode obj()
	{
		return M.createObjectNode();
	}

	public static ArrayNode arr()
	{
		return M.createArrayNode();
	}

	public static JsonNode parse(String text)
	{
		try
		{
			return M.readTree(text);
		}
		catch (JsonProcessingException e)
		{
			throw new IllegalArgumentException("Invalid JSON: " + e.getOriginalMessage(), e);
		}
	}

	public static ObjectNode parseObj(String text)
	{
		JsonNode node = parse(text);
		if (node == null || !node.isObject())
		{
			throw new IllegalArgumentException("JSON object expected");
		}
		return (ObjectNode) node;
	}

	public static String json(Object value)
	{
		try
		{
			return M.writeValueAsString(value);
		}
		catch (JsonProcessingException e)
		{
			throw new IllegalStateException("Could not encode JSON", e);
		}
	}

	public static String jsonPretty(Object value)
	{
		try
		{
			return M.writerWithDefaultPrettyPrinter().writeValueAsString(value);
		}
		catch (JsonProcessingException e)
		{
			return json(value);
		}
	}

	public static JsonNode toTree(Object value)
	{
		return M.valueToTree(value);
	}

	// ------------------------------------------------------------------ maps
	public static Map<String, Object> map(Object... kv)
	{
		Map<String, Object> out = new LinkedHashMap<>();
		for (int i = 0; i + 1 < kv.length; i += 2)
		{
			out.put(String.valueOf(kv[i]), kv[i + 1]);
		}
		return out;
	}

	public static List<Object> list(Object... values)
	{
		List<Object> out = new ArrayList<>();
		for (Object v : values)
		{
			out.add(v);
		}
		return out;
	}

	/** Converts a Jackson node into plain Java maps/lists/scalars (like Python's json.loads). */
	public static Object plain(JsonNode node)
	{
		if (node == null || node.isNull() || node.isMissingNode())
		{
			return null;
		}
		if (node.isObject())
		{
			Map<String, Object> out = new LinkedHashMap<>();
			node.fields().forEachRemaining(e -> out.put(e.getKey(), plain(e.getValue())));
			return out;
		}
		if (node.isArray())
		{
			List<Object> out = new ArrayList<>();
			for (JsonNode child : node)
			{
				out.add(plain(child));
			}
			return out;
		}
		if (node.isTextual())
		{
			return node.asText();
		}
		if (node.isBoolean())
		{
			return node.asBoolean();
		}
		if (node.isIntegralNumber())
		{
			return node.asLong();
		}
		if (node.isFloatingPointNumber())
		{
			return node.asDouble();
		}
		return node.asText();
	}

	// ------------------------------------------------------------------ accessors
	public static String s(Object value)
	{
		return value == null ? null : String.valueOf(value);
	}

	public static String str(Map<String, Object> m, String key)
	{
		Object v = m == null ? null : m.get(key);
		return v == null ? null : String.valueOf(v);
	}

	public static String str(Map<String, Object> m, String key, String def)
	{
		String v = str(m, key);
		return v == null ? def : v;
	}

	public static long lng(Map<String, Object> m, String key, long def)
	{
		Object v = m == null ? null : m.get(key);
		if (v instanceof Number n)
		{
			return n.longValue();
		}
		if (v instanceof String s)
		{
			try
			{
				return Long.parseLong(s.trim());
			}
			catch (NumberFormatException ignored)
			{
				return def;
			}
		}
		return def;
	}

	public static int integer(Map<String, Object> m, String key, int def)
	{
		return (int) lng(m, key, def);
	}

	public static double dbl(Map<String, Object> m, String key, double def)
	{
		Object v = m == null ? null : m.get(key);
		if (v instanceof Number n)
		{
			return n.doubleValue();
		}
		if (v instanceof String s)
		{
			try
			{
				return Double.parseDouble(s.trim());
			}
			catch (NumberFormatException ignored)
			{
				return def;
			}
		}
		return def;
	}

	public static long lng(JsonNode n, String field, long def)
	{
		if (n == null || !n.has(field) || n.get(field).isNull())
		{
			return def;
		}
		JsonNode v = n.get(field);
		return v.isNumber() ? v.asLong() : def;
	}

	public static int integer(JsonNode n, String field, int def)
	{
		return (int) lng(n, field, def);
	}

	public static double dbl(JsonNode n, String field, double def)
	{
		if (n == null || !n.has(field) || n.get(field).isNull())
		{
			return def;
		}
		JsonNode v = n.get(field);
		return v.isNumber() ? v.asDouble() : def;
	}

	@SuppressWarnings("unchecked")
	public static Map<String, Object> asMap(Object value)
	{
		return value instanceof Map ? (Map<String, Object>) value : null;
	}

	@SuppressWarnings("unchecked")
	public static List<Object> asList(Object value)
	{
		return value instanceof List ? (List<Object>) value : null;
	}

	// ------------------------------------------------------------------ time
	public static String format(Instant instant)
	{
		return ISO.format(instant == null ? Instant.now() : instant);
	}

	public static String utcNow()
	{
		return format(Instant.now());
	}

	/** Parses the seed/API timestamp formats; returns null when unparseable. */
	public static Instant parseInstant(String value)
	{
		if (value == null)
		{
			return null;
		}
		String text = value.trim();
		if (text.isEmpty())
		{
			return null;
		}
		text = text.replace(' ', 'T');
		try
		{
			return OffsetDateTime.parse(text).toInstant();
		}
		catch (RuntimeException ignored)
		{
		}
		try
		{
			return Instant.parse(text);
		}
		catch (RuntimeException ignored)
		{
		}
		if (!text.endsWith("Z") && text.length() > 10 && text.indexOf('+', 10) < 0 && text.indexOf('-', 10) < 0)
		{
			try
			{
				return OffsetDateTime.parse(text + "Z").toInstant();
			}
			catch (RuntimeException ignored)
			{
			}
		}
		try
		{
			return LocalDateTime.parse(text).toInstant(ZoneOffset.UTC);
		}
		catch (RuntimeException ignored)
		{
		}
		try
		{
			return LocalDate.parse(text).atStartOfDay().toInstant(ZoneOffset.UTC);
		}
		catch (RuntimeException ignored)
		{
		}
		return null;
	}

	public static String normalizeTimestamp(Object value, String fallback)
	{
		String raw = value == null ? null : String.valueOf(value);
		Instant parsed = parseInstant(raw);
		if (parsed != null)
		{
			return format(parsed);
		}
		return fallback != null ? fallback : utcNow();
	}

	public static String normalizeTimestamp(Object value)
	{
		return normalizeTimestamp(value, null);
	}
}
