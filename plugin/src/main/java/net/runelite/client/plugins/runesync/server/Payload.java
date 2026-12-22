package net.runelite.client.plugins.runesync.server;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Validated plugin sync payload. */
public final class Payload
{
	public String username;
	public String usernameKey;
	public int accountType;
	public Map<String, Object> clan;
	public String groupName;
	public Integer gimGroupSize;
	public String eventSource = "plugin";
	public String clientVersion;
	public String syncId;
	public Map<String, Integer> skills = new LinkedHashMap<>();
	public Map<String, Integer> quests = new LinkedHashMap<>();
	public List<Map<String, Object>> diaries = new ArrayList<>();
	public Map<String, Long> caVarps = new LinkedHashMap<>();
	public Map<String, Integer> killCounts = new LinkedHashMap<>();
	public Map<String, Double> personalBests = new LinkedHashMap<>();
	public Map<Integer, Integer> items = new LinkedHashMap<>();
	public List<Map<String, Object>> valuableDrops = new ArrayList<>();
	/** null = field omitted (keep existing equipment); otherwise slot -> item map (may be empty). */
	public Map<String, Map<String, Object>> equipment;
	public List<Map<String, Object>> lootEvents = new ArrayList<>();
	public List<Map<String, Object>> lootHistory = new ArrayList<>();
	public Map<String, Object> bank;
	public List<String> warnings = new ArrayList<>();
}
