package net.runelite.client.plugins.runesync.server;

import java.util.LinkedHashMap;
import java.util.Map;

/** Structured API error mapped to a JSON HTTP response. */
public class ApiException extends RuntimeException
{
	public final int status;
	public final String code;
	public final String field;
	public final Map<String, String> headers;

	public ApiException(int status, String code, String message, String field, Map<String, String> headers)
	{
		super(message);
		this.status = status;
		this.code = code;
		this.field = field;
		this.headers = headers == null ? Map.of() : headers;
	}

	public ApiException(int status, String code, String message)
	{
		this(status, code, message, null, null);
	}

	public ApiException(int status, String code, String message, String field)
	{
		this(status, code, message, field, null);
	}

	public static ApiException validation(String message, String field)
	{
		return new ApiException(400, "validation_error", message, field);
	}

	public static ApiException validation(String message)
	{
		return new ApiException(400, "validation_error", message, null);
	}

	public static ApiException notFound(String message)
	{
		return new ApiException(404, "not_found", message == null ? "Not found" : message);
	}

	public static ApiException unauthorized()
	{
		return new ApiException(401, "unauthorized", "Invalid or missing API key", null, Map.of("WWW-Authenticate", "ApiKey"));
	}

	public static ApiException hostNotAllowed()
	{
		return new ApiException(403, "host_not_allowed", "Requests to this local server must use a loopback Host name");
	}

	public Map<String, Object> toMap()
	{
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("error", getMessage());
		payload.put("code", code);
		if (field != null && !field.isEmpty())
		{
			payload.put("field", field);
		}
		return payload;
	}
}
