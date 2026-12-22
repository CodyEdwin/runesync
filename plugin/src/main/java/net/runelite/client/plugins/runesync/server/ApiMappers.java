package net.runelite.client.plugins.runesync.server;

import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import java.util.Map;

/** Maps ApiException to the JSON error shape and adds API response headers. */
@Provider
public class ApiMappers implements ExceptionMapper<ApiException>, ContainerResponseFilter
{
	@Override
	public Response toResponse(ApiException error)
	{
		Response.ResponseBuilder builder = Response.status(error.status)
			.type(MediaType.APPLICATION_JSON_TYPE)
			.entity(error.toMap());
		for (Map.Entry<String, String> e : error.headers.entrySet())
		{
			builder.header(e.getKey(), e.getValue());
		}
		return builder.build();
	}

	@Override
	public void filter(ContainerRequestContext requestContext, ContainerResponseContext responseContext)
	{
		String path = requestContext.getUriInfo() == null ? "" : requestContext.getUriInfo().getPath();
		if (path.startsWith("/") || path.startsWith("api"))
		{
			responseContext.getHeaders().putSingle("Cache-Control", "no-store");
			responseContext.getHeaders().putSingle("X-Content-Type-Options", "nosniff");
		}
	}
}
