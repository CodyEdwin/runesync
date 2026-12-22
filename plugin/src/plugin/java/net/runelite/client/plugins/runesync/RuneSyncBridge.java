package net.runelite.client.plugins.runesync;

import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;

/**
 * Small bridge between RuneLite's plugin classloader and the embedded RuneSync server.
 *
 * RuneLite loads every class in a sideloaded jar through PluginClassLoader + Guava ClassPath and
 * aborts if any class fails to load, so the plugin jar itself contains only these RuneLite-facing
 * classes. The full Quarkus application (web server, website, H2, services) ships as a nested
 * {@code runesync-app.jar} resource, extracted once and loaded in its own URLClassLoader.
 */
public final class RuneSyncBridge
{
	private static final String APP_RESOURCE = "/runesync-app.jar";
	private static final String SERVER_CLASS = "net.runelite.client.plugins.runesync.server.RuneSyncServer";
	private static final Object LOCK = new Object();

	private static URLClassLoader appLoader;
	private static Class<?> serverClass;
	private static volatile int port = 8765;
	private static volatile String lastError;
	private static volatile boolean running;

	private RuneSyncBridge()
	{
	}

	public static Path defaultDataDir()
	{
		return Paths.get(System.getProperty("user.home", "."), ".runelite", "runesync");
	}

	private static String describe(Throwable t)
	{
		if (t == null)
		{
			return "unknown error";
		}
		String message = t.getMessage();
		return message == null || message.isEmpty() ? t.getClass().getSimpleName() : message;
	}

	private static Path extractAppJar(Path dataDir) throws Exception
	{
		Path cacheDir = dataDir.resolve("cache");
		Files.createDirectories(cacheDir);
		Path target = cacheDir.resolve("runesync-app.jar");
		try (InputStream in = RuneSyncBridge.class.getResourceAsStream(APP_RESOURCE))
		{
			if (in == null)
			{
				throw new IllegalStateException("Embedded runesync-app.jar is missing from the plugin");
			}
			Path tmp = Files.createTempFile(cacheDir, "runesync-app-", ".jar");
			try
			{
				Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
				if (!Files.isRegularFile(target) || Files.size(target) != Files.size(tmp))
				{
					Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
				}
			}
			finally
			{
				Files.deleteIfExists(tmp);
			}
		}
		return target;
	}

	private static Path ownPluginJar()
	{
		try
		{
			URL location = RuneSyncBridge.class.getProtectionDomain().getCodeSource().getLocation();
			if (location != null && "file".equals(location.getProtocol()))
			{
				Path path = Paths.get(location.toURI());
				if (Files.isRegularFile(path) && path.getFileName().toString().endsWith(".jar"))
				{
					return path;
				}
			}
		}
		catch (Throwable ignored)
		{
		}
		return null;
	}

	public static boolean start(int requestedPort, Path dataDir, boolean priceRefresh)
	{
		synchronized (LOCK)
		{
			if (running && serverClass != null)
			{
				try
				{
					if ((Boolean) serverClass.getMethod("isRunning").invoke(null))
					{
						return true;
					}
				}
				catch (Throwable ignored)
				{
				}
			}
			// A stopped server is reloaded in a fresh classloader: Quarkus keeps static runtime
			// state per classloader and cannot be restarted in the same one.
			closeLoader();
			lastError = null;
			port = requestedPort;
			Path dir = dataDir != null ? dataDir : defaultDataDir();
			URLClassLoader loader = null;
			try
			{
				Path appJar = extractAppJar(dir);
				loader = new URLClassLoader(new URL[]{appJar.toUri().toURL()}, ClassLoader.getPlatformClassLoader());
				Class<?> server = Class.forName(SERVER_CLASS, true, loader);
				Path pluginJar = ownPluginJar();
				if (pluginJar != null)
				{
					System.setProperty("runesync.plugin.jar", pluginJar.toString());
				}
				Object ok = server.getMethod("start", int.class, Path.class, boolean.class).invoke(null, requestedPort, dir, priceRefresh);
				if (Boolean.TRUE.equals(ok))
				{
					appLoader = loader;
					serverClass = server;
					running = true;
					return true;
				}
				Object err;
				try
				{
					err = server.getMethod("lastError").invoke(null);
				}
				catch (Throwable t)
				{
					err = null;
				}
				lastError = err == null ? "RuneSync server did not start" : String.valueOf(err);
			}
			catch (InvocationTargetException e)
			{
				lastError = describe(e.getCause());
			}
			catch (Throwable e)
			{
				lastError = describe(e);
			}
			closeLoader(loader);
			running = false;
			return false;
		}
	}

	private static void closeLoader()
	{
		closeLoader(appLoader);
		appLoader = null;
		serverClass = null;
	}

	private static void closeLoader(URLClassLoader loader)
	{
		if (loader == null)
		{
			return;
		}
		try
		{
			loader.close();
		}
		catch (Throwable ignored)
		{
		}
	}

	public static void stop()
	{
		synchronized (LOCK)
		{
			if (serverClass != null)
			{
				try
				{
					serverClass.getMethod("stop").invoke(null);
				}
				catch (Throwable ignored)
				{
				}
			}
			running = false;
			closeLoader();
		}
	}

	public static boolean isRunning()
	{
		synchronized (LOCK)
		{
			if (!running || serverClass == null)
			{
				return false;
			}
			try
			{
				return (Boolean) serverClass.getMethod("isRunning").invoke(null);
			}
			catch (Throwable e)
			{
				return false;
			}
		}
	}

	public static String lastError()
	{
		return lastError;
	}

	public static String version()
	{
		return "2.1.0";
	}

	public static int port()
	{
		return port;
	}

	public static String baseUrl()
	{
		return baseUrlFor(port);
	}

	public static String baseUrlFor(int requestedPort)
	{
		return "http://127.0.0.1:" + requestedPort;
	}

	private static Class<?> requireServer()
	{
		Class<?> server = serverClass;
		if (server == null)
		{
			throw new IllegalStateException("The built-in RuneSync server is not running");
		}
		return server;
	}

	public static String syncJson(String payloadJson)
	{
		try
		{
			return (String) requireServer().getMethod("syncJson", String.class).invoke(null, payloadJson);
		}
		catch (InvocationTargetException e)
		{
			Throwable cause = e.getCause() == null ? e : e.getCause();
			throw new RuntimeException(describe(cause), cause);
		}
		catch (Exception e)
		{
			throw new RuntimeException(describe(e), e);
		}
	}

	public static String manifestJson()
	{
		try
		{
			return (String) requireServer().getMethod("manifestJson").invoke(null);
		}
		catch (InvocationTargetException e)
		{
			Throwable cause = e.getCause() == null ? e : e.getCause();
			throw new RuntimeException(describe(cause), cause);
		}
		catch (Exception e)
		{
			throw new RuntimeException(describe(e), e);
		}
	}

	@SuppressWarnings("unchecked")
	public static List<Map<String, Object>> profiles()
	{
		try
		{
			return (List<Map<String, Object>>) requireServer().getMethod("profiles").invoke(null);
		}
		catch (Throwable e)
		{
			return List.of();
		}
	}

	/** Standalone entry point for previewing/developing the website without RuneLite. */
	public static void main(String[] args) throws Exception
	{
		int p = Integer.parseInt(System.getProperty("runesync.port", args.length > 0 ? args[0] : "8765"));
		Path dir = Paths.get(System.getProperty("runesync.data.dir", args.length > 1 ? args[1] : defaultDataDir().toString()));
		String refreshProp = System.getProperty("runesync.price.refresh", "1").trim().toLowerCase();
		boolean refresh = !(refreshProp.equals("0") || refreshProp.equals("false") || refreshProp.equals("off") || refreshProp.equals("no"));
		if (!start(p, dir, refresh))
		{
			System.err.println("RuneSync failed to start: " + lastError);
			System.exit(1);
		}
		Runtime.getRuntime().addShutdownHook(new Thread(RuneSyncBridge::stop));
		System.out.println("RuneSync standalone server listening on " + baseUrl());
		Thread.currentThread().join();
	}
}
