// Pure Old School RuneScape XP / level helpers and formatting utilities.
// No DOM access here so the module can be unit-tested with node:test.

export const MAX_SKILL_XP = 200_000_000;
export const MAX_SKILL_LEVEL = 99;
export const MAX_COMBAT_LEVEL = 126;
export const COMBAT_SKILLS = ["Attack", "Strength", "Defence", "Hitpoints", "Ranged", "Prayer", "Magic"];

// Index 0 = level 1 (0 xp); index 98 = level 99 (13,034,431 xp).
export const LEVELS_XP = [
  0, 83, 174, 276, 388, 512, 650, 801, 969, 1154, 1358, 1584, 1833, 2107,
  2411, 2746, 3115, 3523, 3973, 4470, 5018, 5624, 6291, 7028, 7842,
  8740, 9730, 10824, 12031, 13363, 14833, 16456, 18247, 20224, 22406,
  24815, 27473, 30408, 33648, 37224, 41171, 45529, 50339, 55649,
  61512, 67983, 75127, 83014, 91721, 101333, 111945, 123660, 136594,
  150872, 166636, 184040, 203254, 224466, 247886, 273742, 302288,
  333804, 368599, 407015, 449428, 496254, 547953, 605032, 668051,
  737627, 814445, 899257, 992895, 1096278, 1210421, 1336443,
  1475581, 1629200, 1798808, 1986068, 2192818, 2421087, 2673114,
  2951373, 3258594, 3597792, 3972294, 4385776, 4842295, 5346332,
  5902831, 6517253, 7195629, 7944614, 8771558, 9684577, 10692629,
  11805606, 13034431,
];

export const VIRTUAL_LEVELS_XP = [
  ...LEVELS_XP,
  14391160, 15889109, 17542976, 19368992, 21385073, 23611006, 26068632,
  28782069, 31777943, 35085654, 38737661, 42769801, 47221641, 52136869,
  57563718, 63555443, 70170840, 77474828, 85539082, 94442737, 104273167,
  115126838, 127110260, 140341028, 154948977, 171077457, 188884740,
];

export function levelFromXp(xp) {
  const value = Math.max(0, Math.min(MAX_SKILL_XP, Number(xp) || 0));
  let level = 1;
  for (let i = 0; i < LEVELS_XP.length; i++) {
    if (value >= LEVELS_XP[i]) level = i + 1;
    else break;
  }
  return level;
}

export function virtualLevelFromXp(xp) {
  const value = Math.max(0, Math.min(MAX_SKILL_XP, Number(xp) || 0));
  let level = 1;
  for (let i = 0; i < VIRTUAL_LEVELS_XP.length; i++) {
    if (value >= VIRTUAL_LEVELS_XP[i]) level = i + 1;
    else break;
  }
  return level;
}

export function xpUntilNextLevel(xp) {
  const value = Math.max(0, Number(xp) || 0);
  const level = virtualLevelFromXp(value);
  if (level >= VIRTUAL_LEVELS_XP.length) return 0;
  return Math.max(0, VIRTUAL_LEVELS_XP[level] - value);
}

export function combatLevelFromSkills(skills) {
  const xpOf = (name, fallbackXp = 0) => {
    const found = skills.find((skill) => skill.name === name);
    return found ? Number(found.xp) || 0 : fallbackXp;
  };
  const levels = {
    attack: levelFromXp(xpOf("Attack")),
    strength: levelFromXp(xpOf("Strength")),
    defence: levelFromXp(xpOf("Defence")),
    hitpoints: levelFromXp(xpOf("Hitpoints", 1154)),
    ranged: levelFromXp(xpOf("Ranged")),
    prayer: levelFromXp(xpOf("Prayer")),
    magic: levelFromXp(xpOf("Magic")),
  };
  const base = 0.25 * (levels.defence + levels.hitpoints + Math.floor(levels.prayer / 2));
  const melee = 0.325 * (levels.attack + levels.strength);
  const range = 0.325 * Math.floor((levels.ranged * 3) / 2);
  const mage = 0.325 * Math.floor((levels.magic * 3) / 2);
  return Math.min(MAX_COMBAT_LEVEL, Math.floor(base + Math.max(melee, range, mage)));
}

export function formatNumber(value) {
  return Math.round(Number(value) || 0).toLocaleString("en-US");
}

export function formatCompact(value) {
  const n = Number(value) || 0;
  const abs = Math.abs(n);
  const trim = (num) => String(num).replace(/\.0$/, "");
  if (abs < 1_000) return String(Math.round(n));
  if (abs < 1_000_000) return `${trim((n / 1_000).toFixed(1))}K`;
  if (abs < 1_000_000_000) return `${trim((n / 1_000_000).toFixed(1))}M`;
  if (abs < 1_000_000_000_000) return `${trim((n / 1_000_000_000).toFixed(1))}B`;
  return `${trim((n / 1_000_000_000_000).toFixed(1))}T`;
}

export function formatDuration(seconds) {
  const total = Math.max(0, Number(seconds) || 0);
  if (total < 60) {
    return total < 10 ? `${total.toFixed(2).replace(/0$/, "")}s` : `${trimFixed(total, 2)}s`;
  }
  const hours = Math.floor(total / 3600);
  const minutes = Math.floor((total % 3600) / 60);
  const secs = total % 60;
  if (hours > 0) {
    const whole = Math.floor(secs);
    return `${hours}:${String(minutes).padStart(2, "0")}:${String(whole).padStart(2, "0")}`;
  }
  const secsText = secs < 10 ? `0${trimFixed(secs, 2)}` : trimFixed(secs, 2);
  return `${minutes}:${secsText.padStart(secs < 10 ? 5 : 4, "0")}`;
}

function trimFixed(value, digits) {
  return value.toFixed(digits).replace(/\.?0+$/, "");
}

export function parseDate(value) {
  if (value instanceof Date) return value;
  if (typeof value !== "string" || !value.trim()) return new Date(NaN);
  let text = value.trim().replace(" ", "T");
  const hasZone = /Z$/i.test(text) || /[+-]\d\d:?\d\d$/.test(text);
  if (!hasZone) text += "Z";
  return new Date(text);
}

export function formatDate(value) {
  const date = parseDate(value);
  if (Number.isNaN(date.getTime())) return "Unknown";
  const day = date.getDate();
  const month = date.toLocaleDateString("en-US", { month: "long" });
  return `${day}. ${month} ${date.getFullYear()}`;
}

export function formatDateTime(value) {
  const date = parseDate(value);
  if (Number.isNaN(date.getTime())) return "Unknown";
  const hours = String(date.getHours()).padStart(2, "0");
  const minutes = String(date.getMinutes()).padStart(2, "0");
  return `${formatDate(date)}, ${hours}:${minutes}`;
}

export function timeAgo(value, now = new Date()) {
  const date = parseDate(value);
  if (Number.isNaN(date.getTime())) return "Unknown";
  const diffMs = now.getTime() - date.getTime();
  const diffSecs = Math.floor(diffMs / 1000);
  if (diffSecs < 45) return "just now";
  const diffMins = Math.floor(diffSecs / 60);
  const diffHours = Math.floor(diffMins / 60);
  const diffDays = Math.floor(diffHours / 24);
  if (diffDays < 7) {
    if (diffMins < 60) return `${diffMins} ${diffMins === 1 ? "min" : "mins"} ago`;
    if (diffHours < 24) return `${diffHours} ${diffHours === 1 ? "hr" : "hrs"} ago`;
    return `${diffDays} ${diffDays === 1 ? "day" : "days"} ago`;
  }
  return formatDate(date);
}

export function clamp(value, min, max) {
  return Math.max(min, Math.min(max, value));
}

export function percent(part, whole) {
  if (!whole || whole <= 0) return 0;
  return Math.max(0, Math.min(100, Math.floor((part / whole) * 100)));
}
