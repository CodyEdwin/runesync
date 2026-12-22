package net.runelite.client.plugins.runeprogress;

import java.util.ArrayList;
import java.util.List;

/** Parsed /api/manifest payload: quest ids, CA varps, diary task counts, item lookup. */
final class ManifestData
{
	int[] questIds = new int[0];
	int[] combatAchievementVarps = new int[0];
	final List<DiaryInfo> diaries = new ArrayList<>();
	final java.util.Map<String, Integer> itemLookup = new java.util.HashMap<>();
	int valuableDropThreshold = 1_000_000;
	String version = "";

	static final class DiaryInfo
	{
		int areaId;
		int[] taskCounts = new int[]{0, 0, 0, 0};
	}
}
