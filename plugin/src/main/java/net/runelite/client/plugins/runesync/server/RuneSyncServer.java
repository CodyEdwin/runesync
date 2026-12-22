package net.runelite.client.plugins.runesync.server;

import io.quarkus.runtime.Quarkus;
import io.quarkus.runtime.QuarkusApplication;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

/**
 * Starts and stops the embedded Quarkus server from inside the RuneLite plugin and exposes a
 * small in-process bridge the plugin uses for syncing, the manifest and panel summaries.
 */
public final class RuneSyncServer
{
	private static final Object LOCK = new Object();
	private static volatile boolean running;
	private static volatile String lastError;
	private static volatile Thread thread;
	private static volatile int port = 8765;
	private static volatile Path dataDir;

	private RuneSyncServer()
	{
	}

	public static Path defaultDataDir()
	{
		return Paths.get(System.getProperty("user.home", "."), ".runelite", "runesync");
	}

	public static boolean start(int requestedPort, Path dir, boolean priceRefresh)
	{
		synchronized (LOCK)
		{
			if (running && AppContext.get() != null)
			{
				return true;
			}
			lastError = null;
			port = requestedPort;
			dataDir = dir != null ? dir : defaultDataDir();
			System.setProperty("runesync.port", String.valueOf(port));
			System.setProperty("quarkus.http.port", String.valueOf(port));
			System.setProperty("quarkus.http.host", "127.0.0.1");
			System.setProperty("runesync.data.dir", dataDir.toAbsolutePath().toString());
			System.setProperty("runesync.price.refresh", priceRefresh ? "1" : "0");
			running = true;
			Thread t = new Thread(() ->
			{
				Thread current = Thread.currentThread();
				ClassLoader old = current.getContextClassLoader();
				current.setContextClassLoader(RuneSyncServer.class.getClassLoader());
				try
				{
					// Custom exit handler: Quarkus' default handler calls System.exit(code), which
					// would terminate RuneLite when the embedded server stops.
					java.util.function.BiConsumer<Integer, Throwable> exitHandler = (code, error) ->
					{
						if (error != null)
						{
							lastError = error.getClass().getSimpleName() + ": " + String.valueOf(error.getMessage());
						}
					};
					Quarkus.run((Class<? extends QuarkusApplication>) null, exitHandler, new String[0]);
				}
				catch (Throwable e)
				{
					lastError = e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage());
					System.err.println("RuneSync: embedded server failed: " + lastError);
				}
				finally
				{
					running = false;
					current.setContextClassLoader(old);
				}
			}, "runesync-server");
			t.setDaemon(true);
			thread = t;
			t.start();
		}
		long deadline = System.currentTimeMillis() + 45_000L;
		boolean contextReady = false;
		while (System.currentTimeMillis() < deadline)
		{
			if (AppContext.get() != null)
			{
				contextReady = true;
				break;
			}
			if (!running || lastError != null)
			{
				return false;
			}
			try
			{
				Thread.sleep(50);
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
				return false;
			}
		}
		if (!contextReady)
		{
			lastError = "Server start timed out";
			return false;
		}
		// StartupEvent fires just before the HTTP listener is bound; wait for the port.
		while (System.currentTimeMillis() < deadline)
		{
			if (!running || lastError != null)
			{
				return false;
			}
			try (java.net.Socket socket = new java.net.Socket())
			{
				socket.connect(new java.net.InetSocketAddress("127.0.0.1", requestedPort), 150);
				return true;
			}
			catch (java.io.IOException e)
			{
				try
				{
					Thread.sleep(100);
				}
				catch (InterruptedException interrupted)
				{
					Thread.currentThread().interrupt();
					return false;
				}
			}
		}
		lastError = "Server did not start listening on port " + requestedPort;
		return false;
	}

	public static void stop()
	{
		Thread t;
		synchronized (LOCK)
		{
			if (!running)
			{
				return;
			}
			t = thread;
		}
		try
		{
			if (AppContext.get() != null)
			{
				Quarkus.asyncExit(0);
				if (t != null)
				{
					t.join(8000);
				}
			}
		}
		catch (Throwable ignored)
		{
		}
		finally
		{
			running = false;
		}
	}

	public static boolean isRunning()
	{
		return running && AppContext.get() != null;
	}

	public static String lastError()
	{
		return lastError;
	}

	public static int port()
	{
		return port;
	}

	public static Path dataDir()
	{
		return dataDir != null ? dataDir : defaultDataDir();
	}

	public static String baseUrl()
	{
		return "http://127.0.0.1:" + port;
	}

	/** URL the embedded website will listen on for a configured port. */
	public static String baseUrlFor(int requestedPort)
	{
		return "http://127.0.0.1:" + requestedPort;
	}

	/** In-process sync for the plugin collector (same validation and service as POST /api/sync). */
	public static String syncJson(String payloadJson)
	{
		AppContext app = AppContext.require();
		com.fasterxml.jackson.databind.JsonNode raw;
		try
		{
			raw = J.parse(payloadJson);
		}
		catch (RuntimeException e)
		{
			throw ApiException.validation("Request body is not valid JSON", null);
		}
		Payload payload = Validation.validate(raw, app.game);
		return J.json(app.service.sync(payload));
	}

	public static String manifestJson()
	{
		AppContext app = AppContext.require();
		return J.json(app.game.manifest(app.VERSION));
	}

	public static List<Map<String, Object>> profiles()
	{
		AppContext app = AppContext.get();
		if (app == null || app.service == null)
		{
			return List.of();
		}
		return app.service.listProfiles("");
	}

	public static String version()
	{
		return AppContext.VERSION;
	}
}
