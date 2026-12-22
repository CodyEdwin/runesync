package net.runelite.client.plugins;

import java.io.File;

/** Test helper: creates RuneLite's real (package-private) sideloaded PluginClassLoader. */
public final class PluginClassLoaderProbe
{
	private PluginClassLoaderProbe()
	{
	}

	public static ClassLoader create(File jar, ClassLoader parent) throws Exception
	{
		return new PluginClassLoader(jar, parent);
	}
}
