import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

import {
  clogCompletion,
  computeCaProgress,
  counterValue,
  decodeCombatAchievements,
  describeActivity,
  findClogPage,
  getClogIndex,
  getClogRank,
  getClogRankIcon,
  isCaTaskExempt,
  itemName,
  itemWikiUrl,
  officialHiscoresUrl,
  pageClogCount,
  pageCounters,
  tierIcon,
} from "../../web/js/game.js";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../..");
const readJson = (rel) => JSON.parse(fs.readFileSync(path.join(root, rel), "utf8"));
const game = readJson("web/data/game.json");
const baker = readJson("seed/bakerisbeter.json");
const sample = readJson("tests/fixtures/rich-profile.json");
const icons = {
  skillsIcons: readJson("web/data/icons/skills-icons.json"),
  skillIconsLarge: readJson("web/data/icons/skill-icons-large.json"),
  accountTypeIcons: readJson("web/data/icons/account-type-icons-shadowed.json"),
  tierIcons: readJson("web/data/icons/combat-achievement-tier-icons.json"),
  miscIcons: readJson("web/data/icons/misc-icons.json"),
  rankIcons: readJson("web/data/icons/collection-log-rank-icons.json"),
};

test("dataset counts", () => {
  assert.equal(game.skills.length, 24);
  assert.equal(game.quests.length, 211);
  assert.equal(game.diaries.length, 12);
  assert.equal(game.caTasks.length, 655);
  assert.equal(game.caVarps.length, 21);
  assert.equal(game.clogTabs.length, 5);
  assert.equal(Object.keys(game.clogItems).length, 1738);
  const index = getClogIndex(game);
  assert.equal(index.allPages.length, 126);
  assert.deepEqual(index.tabs.map((tab) => tab.name), ["Bosses", "Raids", "Clues", "Minigames", "Other"]);
  assert.equal(findClogPage(game, "abyssal sire").name, "Abyssal Sire");
  assert.equal(findClogPage(game, "nope"), null);
});

test("combat achievement decoding and progress for Bakerisbeter", () => {
  const profile = { ...baker, gimGroupSize: null };
  assert.equal(decodeCombatAchievements(baker.combatAchievementVarps, game).size, 8);
  const progress = computeCaProgress(profile, game);
  assert.equal(progress.completedCount, 8);
  assert.equal(progress.totalPoints, 11);
  assert.equal(progress.tierReached, null);
  assert.deepEqual(progress.tiers.map((tier) => [tier.name, tier.completedCount, tier.tasksCount]), [
    ["Easy", 6, 41],
    ["Medium", 1, 64],
    ["Hard", 1, 89],
    ["Elite", 0, 166],
    ["Master", 0, 173],
    ["Grandmaster", 0, 122],
  ]);
  assert.deepEqual(progress.thresholds.map((threshold) => threshold.points), [41, 169, 436, 1100, 1965, 2697]);
  assert.equal(progress.nextThreshold.points, 41);
  assert.equal(progress.bosses.length, 71);
});

test("combat achievement progress for a complete profile", () => {
  const progress = computeCaProgress(sample, game);
  assert.equal(progress.completedCount, 604);
  assert.equal(progress.totalTasks, 655);
  assert.equal(progress.totalPoints, 2439);
  assert.equal(progress.tierReached, 5);
  assert.equal(progress.nextThreshold.id, 6);
  assert.equal(progress.bosses.reduce((sum, boss) => sum + boss.completedCount, 0), progress.bosses.reduce((sum, boss) => sum + boss.totalCount, 0) - 0 - progress.bosses.reduce((sum, boss) => sum + (boss.totalCount - boss.completedCount), 0));
});

test("GIM exemption and unsigned varp handling", () => {
  assert.equal(isCaTaskExempt({ gimExemptMaxGroupSize: 4 }, { accountTypeId: 1, gimGroupSize: 5 }), false);
  assert.equal(isCaTaskExempt({ gimExemptMaxGroupSize: 4 }, { accountTypeId: 4, gimGroupSize: 4 }), true);
  assert.equal(isCaTaskExempt({ gimExemptMaxGroupSize: 4 }, { accountTypeId: 4, gimGroupSize: 5 }), false);
  assert.equal(isCaTaskExempt({ gimExemptMaxGroupSize: 5 }, { accountTypeId: 4, gimGroupSize: null }), true);
  const decoded = decodeCombatAchievements({ 3116: -1 }, game);
  for (let i = 0; i < 32; i++) assert.ok(decoded.has(i));
  assert.ok(!decoded.has(32));
});

test("collection log counts, ranking, icons and counters", () => {
  const index = getClogIndex(game);
  const sire = findClogPage(game, "Abyssal Sire");
  const sampleItems = new Map(sample.items.map((item) => [item.id, item]));
  const counts = pageClogCount(sire, sampleItems);
  assert.deepEqual(counts, { obtained: 1, total: 9, isComplete: false, isEmpty: false });
  const bakerItems = new Map(baker.items.map((item) => [item.id, item]));
  assert.deepEqual(pageClogCount(sire, bakerItems), { obtained: 0, total: 9, isComplete: false, isEmpty: true });
  assert.equal(clogCompletion(sire, bakerItems).obtained, 0);

  const sampleProfile = { killCounts: { "abyssal sire": 143, "zulrah": 509 }, personalBests: { "zulrah": 58.4 } };
  assert.deepEqual(
    pageCounters(sire, sampleProfile).map((counter) => [counter.label, counter.display]),
    [["Abyssal Sire kills", "143"]],
  );
  assert.equal(pageCounters(sire, baker).at(0).display, "?");
  assert.equal(counterValue({ type: "pb", keys: ["zulrah"] }, sampleProfile), 58.4);
  const zulrah = findClogPage(game, "Zulrah");
  const zulrahCounters = pageCounters(zulrah, sampleProfile);
  assert.equal(zulrahCounters[0].display, "509");
  assert.equal(zulrahCounters.find((counter) => counter.type === "pb").display, "58.4s");

  assert.equal(getClogRank(0), "bronze");
  assert.equal(getClogRank(300), "iron");
  assert.equal(getClogRank(750), "black");
  assert.equal(getClogRank(1738), "gilded");
  assert.match(getClogRankIcon(750, icons), /^data:image\/png;base64,/);
  assert.match(tierIcon(5, icons), /^data:image\/png;base64,/);
  assert.equal(itemName(game, 4151), "Abyssal whip");
  assert.equal(itemName(game, 999999), "Item #999999");
  assert.equal(itemWikiUrl("Abyssal whip"), "https://oldschool.runescape.wiki/w/Abyssal_whip");
  assert.equal(officialHiscoresUrl("Bakerisbeter", { key: "normal" }).includes("hiscore_oldschool/hiscorepersonal"), true);
  assert.equal(officialHiscoresUrl("Adventurer", { key: "ironman" }).includes("hiscore_oldschool_ironman"), true);
  assert.equal(index.allPages.length, 126);
});

test("activity descriptions cover every activity type", () => {
  const cases = [
    [{ type: "level_up", data: { name: "Agility", level: 99 } }, "Lvl. 99", "Level Up", "Agility reached level 99"],
    [{ type: "xp_milestone", data: { name: "Cooking", xp: 200_000_000 } }, "200M", "XP Milestone", "Cooking reached 200,000,000 XP"],
    [{ type: "achievement_diary_tier_completed", data: { areaId: 1, tier: 3 } }, "Elite", "Achievement Diary", "Ardougne Elite diary completed"],
    [{ type: "combat_achievement_tier_reached", data: { tierId: 6 } }, "GM", "Combat Achievement Tier", "Grandmaster tier reached"],
    [{ type: "combat_achievement_task_completed", data: { taskIndex: 0 } }, "Task", "Combat Achievement Task", "Noxious Foe — Kill an Aberrant Spectre."],
    [{ type: "quest_completed", data: { questId: 0 } }, "1 pt", "Quest Completed", "Animal Magnetism"],
    [{ type: "new_item_obtained", data: { itemId: 4151 } }, "New", "New Collection Item", "Abyssal whip"],
    [{ type: "maxed", data: {} }, "Maxed", "Maxed", "Reached the maximum total level"],
    [{ type: "valuable_drop", data: { itemId: 22477, value: 36_649_764, quantity: 1 } }, "36.6M", "Valuable Drop", "Avernic defender hilt worth 36,649,764 gp"],
  ];
  for (const [activity, label, title, detail] of cases) {
    const desc = describeActivity({ ...activity, createdAt: "2026-05-14T14:42:11Z" }, game, icons);
    assert.ok(desc, activity.type);
    assert.equal(desc.label, label, activity.type);
    assert.equal(desc.title, title, activity.type);
    assert.equal(desc.detail, detail, activity.type);
    assert.ok(desc.icon && desc.icon.type, activity.type);
  }
  const unknown = describeActivity({ type: "mystery", data: {} }, game, icons);
  assert.equal(unknown, null);
  const maxed = describeActivity({ type: "maxed", data: {} }, game, icons);
  assert.equal(maxed.shimmer, true);
  const xpMilestone = describeActivity({ type: "xp_milestone", data: { name: "Cooking", xp: 200_000_000 } }, game, icons);
  assert.equal(xpMilestone.shimmer, true);
});
