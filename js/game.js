// Game-data helpers shared by the frontend. Most functions are pure and take the
// loaded game-data object, so they can be unit-tested with node:test.

import { formatCompact, formatDuration, formatNumber, levelFromXp, MAX_SKILL_LEVEL, percent } from "./xp.js";

export const dashboardIconFiles = [
  "skills-icons.json",
  "skill-icons-large.json",
  "account-type-icons-shadowed.json",
  "combat-achievement-tier-icons.json",
  "clue-scroll-icons.json",
  "ca-monster-icons.json",
  "misc-icons.json",
  "hiscore-icons.json",
  "collection-log-rank-icons.json",
];

let gamePromise = null;
let iconsPromise = null;
let atlasPromise = null;

async function fetchJson(url) {
  const response = await fetch(url, { headers: { Accept: "application/json" } });
  if (!response.ok) throw new Error(`Failed to load ${url} (${response.status})`);
  return response.json();
}

export function loadGameData() {
  if (!gamePromise) gamePromise = fetchJson("/runesync/data/game.json");
  return gamePromise;
}

export function loadIcons() {
  if (!iconsPromise) {
    iconsPromise = Promise.all(dashboardIconFiles.map((file) => fetchJson(`/runesync/data/icons/${file}`))).then(
      ([
        skillsIcons,
        skillIconsLarge,
        accountTypeIcons,
        tierIcons,
        clueIcons,
        caMonsterIcons,
        miscIcons,
        hiscoreIcons,
        rankIcons,
      ]) => ({
        skillsIcons,
        skillIconsLarge,
        accountTypeIcons,
        tierIcons,
        clueIcons,
        caMonsterIcons,
        miscIcons,
        hiscoreIcons,
        rankIcons,
      }),
    );
  }
  return iconsPromise;
}

export function loadAtlas() {
  if (!atlasPromise) {
    atlasPromise = fetchJson("/runesync/data/item-atlas.json").catch(() => ({ atlas: "/runesync/assets/item-atlas.png", icons: {}, cellWidth: 36, cellHeight: 32 }));
  }
  return atlasPromise;
}

export function dataUri(base64) {
  return base64 ? `data:image/png;base64,${base64}` : "";
}

export function accountTypeIcon(key, icons) {
  const entry = icons && icons.accountTypeIcons && icons.accountTypeIcons[key];
  return entry ? dataUri(entry.data) : "";
}

export function skillIcon(name, icons, large = false) {
  const key = String(name || "").toLowerCase();
  const map = large ? icons.skillIconsLarge : icons.skillsIcons;
  return dataUri(map && map[key]);
}

export function tierIcon(tierId, icons) {
  return dataUri(icons && icons.tierIcons && icons.tierIcons[String(tierId)]);
}

export function itemName(game, itemId) {
  return game.clogItems[String(itemId)] || `Item #${itemId}`;
}

export function itemWikiUrl(name) {
  return `https://oldschool.runescape.wiki/w/${encodeURIComponent(String(name).replaceAll(" ", "_"))}`;
}

export function officialHiscoresUrl(username, accountType) {
  const key = accountType && accountType.key;
  let board = "hiscore_oldschool";
  if (key === "ironman") board = "hiscore_oldschool_ironman";
  else if (key === "ultimate_ironman") board = "hiscore_oldschool_ultimate";
  else if (key === "hardcore_ironman") board = "hiscore_oldschool_hardcore_ironman";
  return `https://secure.runescape.com/m=${board}/hiscorepersonal?user1=${encodeURIComponent(username)}`;
}

// ----------------------------------------------------------------- combat achievements
export function decodeCombatAchievements(varps, game) {
  const completed = new Set();
  if (!varps) return completed;
  game.caVarps.forEach((varpId, position) => {
    const raw = Number(varps[String(varpId)] ?? 0) >>> 0;
    if (!raw) return;
    for (let bit = 0; bit < 32; bit++) {
      if ((raw >>> bit) & 1) completed.add(position * 32 + bit);
    }
  });
  return completed;
}

export function isCaTaskExempt(task, account) {
  const maxGroup = task.gimExemptMaxGroupSize;
  if (maxGroup === undefined || maxGroup === null) return false;
  const accountId = Number(account && account.accountTypeId) || 0;
  if (![4, 5, 6].includes(accountId)) return false;
  const size = account && account.gimGroupSize;
  if (size === undefined || size === null) return maxGroup >= 5;
  if (size < 2 || size > 5) return false;
  return size <= maxGroup;
}

export function caTasksForAccount(game, account) {
  return game.caTasks.filter((task) => !isCaTaskExempt(task, account));
}

export function computeCaProgress(profile, game) {
  const account = { accountTypeId: profile.accountType ? profile.accountType.id : 0, gimGroupSize: profile.gimGroupSize ?? null };
  const tasks = caTasksForAccount(game, account);
  const taskByIndex = new Map(tasks.map((task) => [task.index, task]));
  const completedAll = decodeCombatAchievements(profile.combatAchievementVarps, game);
  const completed = tasks.filter((task) => completedAll.has(task.index));
  const completedIndices = completed.map((task) => task.index).sort((a, b) => a - b);

  const totalsByTier = {};
  const countsByTier = {};
  for (const tier of game.caTiers) {
    totalsByTier[tier.id] = 0;
    countsByTier[tier.id] = 0;
  }
  for (const task of tasks) totalsByTier[task.tierId] = (totalsByTier[task.tierId] || 0) + 1;
  let totalPoints = 0;
  for (const task of completed) {
    countsByTier[task.tierId] = (countsByTier[task.tierId] || 0) + 1;
    totalPoints += task.tierId;
  }

  const thresholds = [];
  let cumulative = 0;
  for (const tier of game.caTiers) {
    cumulative += (totalsByTier[tier.id] || 0) * tier.id;
    thresholds.push({ id: tier.id, points: cumulative });
  }
  let tierReached = null;
  for (const threshold of thresholds) {
    if (totalPoints >= threshold.points) tierReached = threshold.id;
  }
  const tiers = game.caTiers.map((tier) => ({
    id: tier.id,
    name: tier.name,
    completedCount: countsByTier[tier.id] || 0,
    tasksCount: totalsByTier[tier.id] || 0,
  }));

  const bossSet = new Set(game.caBosses);
  const bossMap = new Map();
  for (const task of tasks) {
    if (!bossSet.has(task.monster)) continue;
    if (!bossMap.has(task.monster)) bossMap.set(task.monster, []);
    bossMap.get(task.monster).push(task);
  }
  const bosses = [...bossMap.entries()]
    .map(([name, bossTasks]) => ({
      name,
      tasks: bossTasks,
      completedCount: bossTasks.filter((task) => completedAll.has(task.index)).length,
      totalCount: bossTasks.length,
    }))
    .sort((a, b) => a.name.localeCompare(b.name));

  return {
    account,
    tasks,
    taskByIndex,
    completedSet: completedAll,
    completed,
    completedIndices,
    tiers,
    thresholds,
    totalPoints,
    tierReached,
    bosses,
    nextThreshold: thresholds.find((threshold) => threshold.points > totalPoints) || null,
    totalTasks: tasks.length,
    completedCount: completed.length,
  };
}

// ------------------------------------------------------------------- collection log
const clogIndexCache = new WeakMap();

export function getClogIndex(game) {
  if (clogIndexCache.has(game)) return clogIndexCache.get(game);
  const tabs = [];
  const allPages = [];
  const byName = new Map();
  game.clogTabs.forEach((tab, tabIndex) => {
    const pages = tab.pages.map((page, indexInTab) => {
      const entry = {
        ...page,
        tabName: tab.name,
        tabIndex,
        indexInTab,
        globalIndex: allPages.length,
        searchText: [page.name, ...(page.aliases || [])].join(" ").toLowerCase(),
      };
      allPages.push(entry);
      byName.set(page.name.toLowerCase(), entry);
      return entry;
    });
    tabs.push({ name: tab.name, pages });
  });
  const index = { tabs, allPages, byName };
  clogIndexCache.set(game, index);
  return index;
}

export function findClogPage(game, name) {
  if (!name) return null;
  return getClogIndex(game).byName.get(String(name).toLowerCase()) || null;
}

export function pageClogCount(page, itemsById) {
  let obtained = 0;
  for (const itemId of page.items) {
    const item = itemsById.get(itemId);
    if (item && item.quantity > 0) obtained++;
  }
  return { obtained, total: page.items.length, isComplete: obtained === page.items.length && page.items.length > 0, isEmpty: obtained === 0 };
}

export function counterValue(counter, profile) {
  const keys = counter.keys && counter.keys.length ? counter.keys : [];
  for (const key of keys) {
    const normalized = String(key).trim().toLowerCase();
    if (counter.type === "kc") {
      const value = profile.killCounts && profile.killCounts[normalized];
      if (value !== undefined && value !== null) return Number(value);
    } else if (counter.type === "pb") {
      const value = profile.personalBests && profile.personalBests[normalized];
      if (value !== undefined && value !== null) return Number(value);
    }
  }
  return null;
}

export function pageCounters(page, profile) {
  return (page.counters || []).map((counter) => {
    const raw = counterValue(counter, profile);
    return {
      label: counter.label,
      shortLabel: counter.shortLabel || counter.label,
      type: counter.type,
      value: raw,
      display: raw === null ? "?" : counter.type === "pb" ? formatDuration(raw) : formatNumber(raw),
    };
  });
}

export function clogCompletion(page, itemsById) {
  return pageClogCount(page, itemsById);
}

export function getClogRank(obtained) {
  if (obtained >= 1400) return "gilded";
  if (obtained >= 1200) return "dragon";
  if (obtained >= 1100) return "rune";
  if (obtained >= 1000) return "adamant";
  if (obtained >= 900) return "mithril";
  if (obtained >= 700) return "black";
  if (obtained >= 500) return "steel";
  if (obtained >= 300) return "iron";
  return "bronze";
}

export function getClogRankIcon(obtained, icons) {
  const rank = getClogRank(obtained);
  return dataUri(icons && icons.rankIcons && icons.rankIcons[rank]);
}

// --------------------------------------------------------------------- activities
function imgIcon(src, alt, extra = {}) {
  return { type: "img", src, alt, ...extra };
}

/**
 * Convert an API activity into everything the UI needs to render it.
 * Returns null for unknown activity types.
 */
export function describeActivity(activity, game, icons) {
  if (!activity || typeof activity !== "object") return null;
  const data = activity.data || {};
  const createdAt = activity.createdAt || null;
  const type = activity.type;

  if (type === "level_up") {
    const name = data.name || "Unknown";
    const level = Number(data.level) || 0;
    return {
      type,
      createdAt,
      icon: imgIcon(skillIcon(name, icons, true), name),
      label: `Lvl. ${level}`,
      title: "Level Up",
      detail: `${name} reached level ${level}`,
    };
  }
  if (type === "xp_milestone") {
    const name = data.name || "Unknown";
    const xp = Number(data.xp) || 0;
    return {
      type,
      createdAt,
      icon: imgIcon(skillIcon(name, icons, true), name),
      label: formatCompact(xp),
      title: "XP Milestone",
      detail: `${name} reached ${formatNumber(xp)} XP`,
      shimmer: xp >= 200_000_000,
    };
  }
  if (type === "achievement_diary_tier_completed") {
    const diary = game.diaries.find((entry) => entry.id === Number(data.areaId));
    const tierName = game.diaryTierNames[Number(data.tier)] || "Unknown";
    const area = diary ? diary.name : "Unknown";
    return {
      type,
      createdAt,
      icon: imgIcon("/runesync/assets/icons/achievement-diaries.png", "Achievement Diary"),
      label: tierName,
      title: "Achievement Diary",
      detail: `${area} ${tierName} diary completed`,
    };
  }
  if (type === "combat_achievement_tier_reached") {
    const tierId = Number(data.tierId);
    const tier = game.caTiers.find((entry) => entry.id === tierId);
    const tierName = tier ? tier.name : "Unknown";
    return {
      type,
      createdAt,
      icon: imgIcon(tierIcon(tierId, icons), tierName),
      label: tierName === "Grandmaster" ? "GM" : tierName,
      title: "Combat Achievement Tier",
      detail: `${tierName} tier reached`,
      shimmer: tierId === 6,
    };
  }
  if (type === "combat_achievement_task_completed") {
    const task = game.caTasks.find((entry) => entry.index === Number(data.taskIndex));
    const tierId = task ? task.tierId : 1;
    const tier = game.caTiers.find((entry) => entry.id === tierId);
    return {
      type,
      createdAt,
      icon: imgIcon(tierIcon(tierId, icons), tier ? tier.name : "Combat Achievement"),
      label: "Task",
      title: "Combat Achievement Task",
      detail: task ? `${task.name} — ${task.description}` : "Task completed",
    };
  }
  if (type === "quest_completed") {
    const quest = game.quests.find((entry) => entry.id === Number(data.questId));
    const name = quest ? quest.name : "Unknown quest";
    const points = quest ? quest.points : 0;
    return {
      type,
      createdAt,
      icon: imgIcon("/runesync/assets/icons/quest.png", "Quest"),
      label: `${points} ${points === 1 ? "pt" : "pts"}`,
      title: "Quest Completed",
      detail: name,
    };
  }
  if (type === "new_item_obtained") {
    const itemId = Number(data.itemId);
    const name = itemName(game, itemId);
    return {
      type,
      createdAt,
      icon: { type: "item", itemId, alt: name },
      label: "New",
      title: "New Collection Item",
      detail: name,
      itemId,
    };
  }
  if (type === "maxed") {
    return {
      type,
      createdAt,
      icon: imgIcon(dataUri(icons.miscIcons && icons.miscIcons.max_cape), "Max cape"),
      label: "Maxed",
      title: "Maxed",
      detail: "Reached the maximum total level",
      shimmer: true,
    };
  }
  if (type === "valuable_drop") {
    const itemId = Number(data.itemId);
    const name = itemName(game, itemId);
    const value = Number(data.value) || 0;
    const quantity = Number(data.quantity) || 1;
    return {
      type,
      createdAt,
      icon: { type: "item", itemId, alt: name },
      label: formatCompact(value),
      title: "Valuable Drop",
      detail: `${name}${quantity > 1 ? ` ×${quantity}` : ""} worth ${formatNumber(value)} gp`,
      itemId,
      value,
    };
  }
  return null;
}

export const ACTIVITY_FILTERS = [
  { value: "", label: "All" },
  { value: "level_up,xp_milestone,maxed", label: "Levels" },
  { value: "quest_completed,achievement_diary_tier_completed", label: "Quests & Diaries" },
  { value: "combat_achievement_task_completed,combat_achievement_tier_reached", label: "Combat" },
  { value: "new_item_obtained", label: "Collections" },
  { value: "valuable_drop", label: "Drops" },
];

export { percent, levelFromXp, MAX_SKILL_LEVEL };
