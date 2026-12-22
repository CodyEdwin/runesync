import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

import {
  LEVELS_XP,
  VIRTUAL_LEVELS_XP,
  combatLevelFromSkills,
  formatCompact,
  formatDate,
  formatDateTime,
  formatDuration,
  formatNumber,
  levelFromXp,
  parseDate,
  percent,
  timeAgo,
  virtualLevelFromXp,
  xpUntilNextLevel,
} from "../../web/js/xp.js";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../..");
const baker = JSON.parse(fs.readFileSync(path.join(root, "seed/bakerisbeter.json"), "utf8"));
const sample = JSON.parse(fs.readFileSync(path.join(root, "tests/fixtures/rich-profile.json"), "utf8"));

test("level thresholds match OSRS", () => {
  assert.equal(LEVELS_XP.length, 99);
  assert.equal(VIRTUAL_LEVELS_XP.length, 126);
  assert.equal(levelFromXp(0), 1);
  assert.equal(levelFromXp(82), 1);
  assert.equal(levelFromXp(83), 2);
  assert.equal(levelFromXp(13_034_430), 98);
  assert.equal(levelFromXp(13_034_431), 99);
  assert.equal(levelFromXp(200_000_000), 99);
  assert.equal(levelFromXp(10 ** 12), 99);
  assert.equal(levelFromXp(-5), 1);
});

test("virtual levels and XP to next level", () => {
  assert.equal(virtualLevelFromXp(13_034_431), 99);
  assert.equal(virtualLevelFromXp(14_391_160), 100);
  assert.equal(virtualLevelFromXp(200_000_000), 126);
  assert.equal(xpUntilNextLevel(13_034_431), 14_391_160 - 13_034_431);
  assert.equal(xpUntilNextLevel(200_000_000), 0);
  assert.equal(virtualLevelFromXp(200_000_000), 126);
});

test("combat level matches OSRS for real profiles", () => {
  assert.equal(combatLevelFromSkills(baker.skills), 115);
  assert.equal(combatLevelFromSkills(sample.skills), 126);
  assert.equal(combatLevelFromSkills([]), 3);
  assert.equal(
    combatLevelFromSkills([
      { name: "Attack", xp: 13_034_431 },
      { name: "Strength", xp: 13_034_431 },
      { name: "Defence", xp: 13_034_431 },
      { name: "Hitpoints", xp: 13_034_431 },
      { name: "Prayer", xp: 13_034_431 },
    ]),
    126,
  );
});

test("number and gp formatting", () => {
  assert.equal(formatNumber(9103031), "9,103,031");
  assert.equal(formatCompact(999), "999");
  assert.equal(formatCompact(1500), "1.5K");
  assert.equal(formatCompact(1000), "1K");
  assert.equal(formatCompact(5_916_101_903), "5.9B");
  assert.equal(formatCompact(629_126_286), "629.1M");
  assert.equal(percent(1, 3), 33);
  assert.equal(percent(5, 0), 0);
  assert.equal(percent(10, 10), 100);
});

test("durations and relative dates", () => {
  assert.equal(formatDuration(9.5), "9.5s");
  assert.equal(formatDuration(59.25), "59.25s");
  assert.equal(formatDuration(91.2), "1:31.2");
  assert.equal(formatDuration(3720.5), "1:02:00");
  const now = new Date("2026-12-22T12:00:00Z");
  assert.equal(timeAgo("2026-12-22T11:59:40Z", now), "just now");
  assert.equal(timeAgo("2026-12-22T11:59:00Z", now), "1 min ago");
  assert.equal(timeAgo("2026-12-22T10:00:00Z", now), "2 hrs ago");
  assert.equal(timeAgo("2026-12-20T12:00:00Z", now), "2 days ago");
  assert.equal(timeAgo("2026-05-16T18:13:50Z", now), "16. May 2026");
  assert.equal(timeAgo("garbage", now), "Unknown");
  assert.equal(formatDate("2026-12-21 22:13:56"), formatDate("2026-12-21T22:13:56Z"));
  assert.equal(Number.isNaN(parseDate("definitely-not-a-date").getTime()), true);
  assert.match(formatDateTime("2026-12-22T09:05:00Z"), /22\. December 2026/);
});
