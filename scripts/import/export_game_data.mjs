#!/usr/bin/env node
// Regenerates web/data/game.json from a checkout of https://github.com/ReinhardtR/runeprofile.
//
// Usage:
//   npm install
//   node scripts/import/export_game_data.mjs --source /path/to/runeprofile
//   RUNEPROFILE_SRC=/path/to/runeprofile npm run export:game-data
//
// The generated file is committed, so this script is only needed when refreshing the
// game-data snapshot (new quests, collection log pages, combat achievements, ...).

import { build } from "esbuild";
import * as fs from "node:fs";
import * as os from "node:os";
import * as path from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, "../..");

function parseArgs(argv) {
  const args = {};
  for (let i = 0; i < argv.length; i++) {
    if (argv[i] === "--source") args.source = argv[++i];
    else if (argv[i] === "--out") args.out = argv[++i];
  }
  return args;
}

const args = parseArgs(process.argv.slice(2));
const source = path.resolve(args.source || process.env.RUNEPROFILE_SRC || "");
if (!args.source && !process.env.RUNEPROFILE_SRC) {
  console.error("Pass --source <runeprofile repo> or set RUNEPROFILE_SRC.");
  process.exit(2);
}

const src = path.join(source, "packages/runescape/src");
const required = [
  "collection-log.ts",
  "combat-achievements.ts",
  "quests.ts",
  "achievement-diaries.ts",
  "account-types.ts",
  "skills.ts",
];
for (const file of required) {
  if (!fs.existsSync(path.join(src, file))) {
    console.error(`Missing ${path.join(src, file)} — is --source a ReinhardtR/runeprofile checkout?`);
    process.exit(2);
  }
}

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "runeprogress-export-"));
const entry = path.join(tmp, "entry.ts");
fs.writeFileSync(
  entry,
  [
    `export * as clog from ${JSON.stringify(path.join(src, "collection-log.ts"))};`,
    `export * as ca from ${JSON.stringify(path.join(src, "combat-achievements.ts"))};`,
    `export * as quests from ${JSON.stringify(path.join(src, "quests.ts"))};`,
    `export * as diaries from ${JSON.stringify(path.join(src, "achievement-diaries.ts"))};`,
    `export * as account from ${JSON.stringify(path.join(src, "account-types.ts"))};`,
    `export * as skills from ${JSON.stringify(path.join(src, "skills.ts"))};`,
  ].join("\n"),
);
const bundle = path.join(tmp, "bundle.mjs");
await build({
  entryPoints: [entry],
  bundle: true,
  platform: "node",
  format: "esm",
  outfile: bundle,
  logLevel: "warning",
});

const G = await import(pathToFileURL(bundle).href);
const out = {
  source:
    "Derived from ReinhardtR/runeprofile (https://github.com/ReinhardtR/runeprofile). Old School RuneScape content and icons belong to Jagex Ltd.",
  retrievedAt: new Date().toISOString().slice(0, 10),
  skills: [...G.skills.SKILLS],
  quests: G.quests.QUESTS.map((q) => ({ ...q })),
  questTypes: {
    FREE: G.quests.QuestType.FREE,
    MEMBERS: G.quests.QuestType.MEMBERS,
    MINI: G.quests.QuestType.MINI,
  },
  questStates: {
    NOT_STARTED: G.quests.QuestState.NOT_STARTED,
    IN_PROGRESS: G.quests.QuestState.IN_PROGRESS,
    FINISHED: G.quests.QuestState.FINISHED,
  },
  diaries: G.diaries.ACHIEVEMENT_DIARIES.map((d) => ({ ...d, tiers: [...d.tiers] })),
  diaryTierNames: [...G.diaries.ACHIEVEMENT_DIARY_TIER_NAMES],
  caTiers: G.ca.COMBAT_ACHIEVEMENT_TIERS.map((t) => ({ ...t })),
  caVarps: [...G.ca.COMBAT_ACHIEVEMENT_VARPS],
  caTaskTypes: [...G.ca.COMBAT_ACHIEVEMENT_TASK_TYPES],
  caBosses: [...G.ca.COMBAT_ACHIEVEMENT_BOSSES],
  caBossHiscoreIconMap: { ...G.ca.COMBAT_ACHIEVEMENT_BOSS_HISCORE_ICON_MAP },
  clogToCaBoss: { ...G.ca.COLLECTION_LOG_TO_CA_BOSS_MAP },
  caTasks: G.ca.COMBAT_ACHIEVEMENT_TASKS.map((t) => ({ ...t })),
  clogTabs: G.clog.COLLECTION_LOG_TABS.map((tab) => ({
    name: tab.name,
    pages: tab.pages.map((p) => ({
      name: p.name,
      items: [...p.items],
      counters: p.counters ? p.counters.map((c) => ({ ...c })) : [],
      aliases: p.aliases ? [...p.aliases] : [],
      logCounters: p.logCounters ? [...p.logCounters] : [],
    })),
  })),
  clogItems: Object.fromEntries(
    Object.entries(G.clog.COLLECTION_LOG_ITEMS).map(([k, v]) => [String(k), v]),
  ),
  accountTypes: G.account.AccountTypes.map((a) => ({ ...a })),
};

const target = args.out || path.join(root, "web/data/game.json");
fs.writeFileSync(target, JSON.stringify(out));
const pages = out.clogTabs.reduce((n, t) => n + t.pages.length, 0);
fs.rmSync(tmp, { recursive: true, force: true });
console.log(
  `wrote ${target}: ${out.quests.length} quests, ${out.diaries.length} diaries, ` +
    `${out.caTasks.length} CA tasks, ${out.clogTabs.length} clog tabs / ${pages} pages / ` +
    `${Object.keys(out.clogItems).length} items`,
);
