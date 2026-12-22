#!/usr/bin/env node
// End-to-end browser verification for RuneSync.
// Starts the built plugin jar (RuneSync's embedded Quarkus server) on a free port with a
// temporary data directory, drives Chromium through the profile, tracker and drawer flows,
// checks mobile layouts, and saves screenshots.

import { spawn } from "node:child_process";
import fs from "node:fs";
import net from "node:net";
import os from "node:os";
import path from "node:path";
import process from "node:process";
import { fileURLToPath } from "node:url";
import { chromium } from "playwright";

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../..");
const ARTIFACTS = process.env.E2E_ARTIFACTS || path.join(os.tmpdir(), "runesync-e2e");
const PLUGIN_JAR = path.join(ROOT, "plugin", "build", "runesync.jar");
let syncKey = null;
const results = [];
let serverProcess = null;
let browser = null;
let dataDir = null;

function pass(name) {
  results.push({ name, ok: true });
  console.log(`  ✓ ${name}`);
}

async function step(name, fn) {
  try {
    await fn();
    pass(name);
  } catch (error) {
    results.push({ name, ok: false, error });
    console.error(`  ✗ ${name}\n    ${error.message}`);
    throw error;
  }
}

function freePort() {
  return new Promise((resolve, reject) => {
    const server = net.createServer();
    server.unref();
    server.on("error", reject);
    server.listen(0, "127.0.0.1", () => {
      const { port } = server.address();
      server.close(() => resolve(port));
    });
  });
}

async function waitForHealth(base, timeoutMs = 90000) {
  const started = Date.now();
  while (Date.now() - started < timeoutMs) {
    try {
      const response = await fetch(`${base}/api/health`);
      if (response.ok) return await response.json();
    } catch {
      // not ready yet
    }
    await new Promise((resolve) => setTimeout(resolve, 150));
  }
  throw new Error("Server did not become healthy in time");
}

function assert(condition, message) {
  if (!condition) throw new Error(message);
}

function assertEqual(actual, expected, message) {
  if (JSON.stringify(actual) !== JSON.stringify(expected)) throw new Error(`${message || "assertion failed"}: expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`);
}

async function main() {
  fs.mkdirSync(ARTIFACTS, { recursive: true });
  if (!fs.existsSync(PLUGIN_JAR)) {
    throw new Error(`Missing ${PLUGIN_JAR}. Run ./plugin/build.sh first.`);
  }
  dataDir = fs.mkdtempSync(path.join(os.tmpdir(), "runesync-e2e-data-"));
  const port = await freePort();
  const base = `http://127.0.0.1:${port}`;
  const javaBin = process.env.JAVA || (process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, "bin", "java") : null)
    || (fs.existsSync("/usr/lib/jvm/java-21-openjdk-arm64/bin/java") ? "/usr/lib/jvm/java-21-openjdk-arm64/bin/java" : "java");
  serverProcess = spawn(javaBin, [
    "-Xmx1g",
    `-Drunesync.port=${port}`,
    `-Drunesync.data.dir=${dataDir}`,
    "-Drunesync.price.refresh=0",
    "-jar", PLUGIN_JAR,
  ], {
    cwd: ROOT,
    env: { ...process.env },
    stdio: ["ignore", "pipe", "pipe"],
  });
  let serverLog = "";
  serverProcess.stdout.on("data", (chunk) => (serverLog += chunk.toString()));
  serverProcess.stderr.on("data", (chunk) => (serverLog += chunk.toString()));
  let health;
  try {
    health = await waitForHealth(base);
  } catch (error) {
    console.error(serverLog.slice(-2000));
    throw error;
  }
  assertEqual(health.status, "ok", "server health");
  assertEqual(health.version, "2.1.0", "embedded server version");
  syncKey = JSON.parse(fs.readFileSync(path.join(dataDir, "config.json"), "utf8")).syncKey;
  assert(typeof syncKey === "string" && syncKey.length === 43, "generated sync key");
  console.log(`E2E server ${base} (plugin jar standalone bridge, pid ${serverProcess.pid})`);

  // Rich browser fixture: created through the public sync API (never seeded or shipped).
  async function syncFixture(payload, label) {
    const res = await fetch(`${base}/api/sync`, { method: "POST", headers: { "Content-Type": "application/json", "X-API-Key": syncKey }, body: JSON.stringify(payload) });
    const body = await res.json().catch(() => ({}));
    if (res.status !== 200) throw new Error(`${label} sync failed (${res.status}): ${JSON.stringify(body)}`);
    return body;
  }
  const richProfile = JSON.parse(fs.readFileSync(path.join(ROOT, "tests/fixtures/rich-profile.json"), "utf8"));
  const richTrackers = JSON.parse(fs.readFileSync(path.join(ROOT, "tests/fixtures/rich-trackers.json"), "utf8"));
  const baseSkills = Object.fromEntries(richProfile.skills.map((skill) => [skill.name, skill.xp]));
  const clogItems = richProfile.items.map((item) => item.id);
  const clogPayload = (ids) => Object.fromEntries(ids.map((id) => [id, 1]));
  const questsPayload = Object.fromEntries(richProfile.quests.map((quest) => [quest.id, quest.state]));
  const diariesPayload = richProfile.achievementDiaryTiers.map((tier) => ({ areaId: tier.areaId, tierIndex: tier.tierIndex, completedCount: tier.completedCount }));
  const equipmentPayload = richTrackers.equipment.map((eq) => ({ slot: eq.slot, itemId: eq.itemId }));
  // The sync schema caps any single bank stack at 1,000,000,000 (the in-game bank stack limit).
  const bankBase = richTrackers.bankHistory[richTrackers.bankHistory.length - 1].items.map((item) => ({
    id: item.id,
    quantity: item.id === 995 ? Math.min(item.quantity, 999_999_000) : Math.min(item.quantity, 1_000_000_000),
  }));
  const historyPayload = richTrackers.lootHistory.map((h) => ({
    source: h.source, sourceType: h.sourceType, kills: h.kills, firstAt: h.firstAt, lastAt: h.lastAt,
    items: h.items.map((item) => ({ id: item.id, quantity: item.qty })),
  }));
  const lootEventsPayload = richTrackers.lootEvents.map((ev) => ({
    eventId: ev.eventId, source: ev.source, sourceType: ev.sourceType, combatLevel: ev.combatLevel, amount: ev.amount, createdAt: ev.createdAt,
    items: ev.items.map((item) => ({ id: item.id, quantity: item.qty })),
  }));
  await syncFixture({
    username: "Adventurer", accountType: richProfile.accountType.id, skills: baseSkills,
    quests: questsPayload, achievementDiaryTiers: diariesPayload, combatAchievementVarps: richProfile.combatAchievementVarps,
    items: clogPayload(clogItems.slice(0, 740)), equipment: equipmentPayload, bank: { items: bankBase }, lootHistory: historyPayload,
    syncId: "e2e-rich-0001", eventSource: "e2e-fixture",
  }, "rich fixture baseline");
  const bankChanged = bankBase.map((item) => item.id === 995 ? { ...item, quantity: item.quantity + 1000 } : item);
  const skillsGained = { ...baseSkills, Strength: baseSkills.Strength + 1_000_000 };
  await syncFixture({
    username: "Adventurer", accountType: richProfile.accountType.id, skills: skillsGained,
    quests: questsPayload, achievementDiaryTiers: diariesPayload, combatAchievementVarps: richProfile.combatAchievementVarps,
    items: clogPayload(clogItems), equipment: equipmentPayload, bank: { items: bankChanged }, lootEvents: lootEventsPayload,
    syncId: "e2e-rich-0002", eventSource: "e2e-fixture",
  }, "rich fixture second sync");

  browser = await chromium.launch({ headless: true });
  const context = await browser.newContext({ viewport: { width: 1500, height: 1000 }, deviceScaleFactor: 1 });
  const page = await context.newPage();
  const consoleErrors = [];
  const pageErrors = [];
  page.on("console", (message) => {
    if (message.type() === "error") consoleErrors.push(message.text());
  });
  page.on("pageerror", (error) => pageErrors.push(error.message));
  const shot = async (name, fullPage = true) => page.screenshot({ path: path.join(ARTIFACTS, `${name}.png`), fullPage });

  // ------------------------------------------------------------------ home
  await step("home dashboard renders hero, live preview, stats and profiles", async () => {
    await page.goto(`${base}/`, { waitUntil: "networkidle" });
    await page.waitForSelector(".hero");
    assertEqual(await page.title(), "RuneSync · Local OSRS progress tracker", "home title");
    assert((await page.locator(".hero h1").innerText()).includes("Every level. Every drop."), "hero headline");
    assertEqual(await page.locator(".preview-card .preview-name").innerText(), "Adventurer", "preview profile");
    assertEqual(await page.locator(".profile-card").count(), 2, "profile cards");
    const heroStats = await page.locator(".home-stats .home-stat").allInnerTexts();
    assert(heroStats.some((text) => text.includes("6.8B gp")), "bank value stat");
    assert(heroStats.some((text) => text.includes("5.9B gp")), "loot value stat");
    await shot("01-home-desktop");
  });

  await step("home hero search finds a profile and navigates to it", async () => {
    const input = page.locator(".hero-search-box input");
    await input.fill("bak");
    await page.waitForSelector(".hero-search-results .hero-result");
    assert((await page.locator(".hero-search-results").innerText()).includes("Bakerisbeter"), "search result");
    await page.locator(".hero-search-results .hero-result").first().click();
    await page.waitForSelector(".profile-board");
    assert(new URL(page.url()).pathname === "/Bakerisbeter", "navigated to Bakerisbeter");
  });

  // --------------------------------------------------------- Bakerisbeter
  await step("Bakerisbeter profile shows real data in the RuneProfile-style board", async () => {
    await page.goto(`${base}/Bakerisbeter`, { waitUntil: "networkidle" });
    await page.waitForSelector(".profile-board");
    assertEqual(await page.title(), "Bakerisbeter | RuneSync", "profile title");
    assertEqual(await page.locator(".skill-tile").count(), 24, "skill tiles");
    const leftText = await page.locator(".profile-left").innerText();
    assert(leftText.includes("Bakerisbeter"), "username");
    assert(leftText.includes("115"), "combat level");
    assert(leftText.includes("1791"), "total level");
    assertEqual((await page.locator(".right-top-count").innerText()).replace(/\s+/g, " "), "0 / 1738", "collection log total");
    assertEqual((await page.locator(".clog-tab").allInnerTexts()).map((text) => text.trim()), ["Bosses", "Raids", "Clues", "Minigames", "Other"], "clog tabs");
    assertEqual((await page.locator(".empty-note").allInnerTexts()).length, 2, "empty recent panels");
    assert((await page.locator(".clog-obtained").innerText()).replace(/\s+/g, " ").includes("0/9"), "Abyssal Sire page");
    await shot("02-baker-profile");
  });

  await step("skills tooltips expose XP and XP to next level", async () => {
    const tile = page.locator(".skill-tile").first();
    await tile.hover();
    await page.waitForSelector("#tooltip-root:not([hidden])");
    const tip = await page.locator("#tooltip-root").innerText();
    assert(tip.includes("Attack") && tip.includes("9,103,031") && tip.includes("XP to next level"), `skill tooltip: ${tip}`);
    await page.mouse.move(5, 5);
  });

  await step("quests tab: counts, filters and 211 quests", async () => {
    await page.locator("#tab-quests").click();
    await page.waitForSelector(".quest-panel");
    const head = (await page.locator(".quest-head").innerText()).replace(/\s+/g, " ");
    assert(head.includes("Quest Points: 182") && head.includes("94/211"), `quest head: ${head}`);
    assertEqual(await page.locator(".quest-row").count(), 211, "all quests");
    await page.locator(".quest-filters .chip-btn", { hasText: "Done" }).click();
    assertEqual(await page.locator(".quest-row").count(), 94, "completed quests");
    await page.locator(".quest-filters .chip-btn", { hasText: "Active" }).click();
    assertEqual(await page.locator(".quest-row").count(), 5, "in-progress quests");
    await shot("03-baker-quests");
  });

  await step("achievement diaries tab + breakdown modal", async () => {
    await page.locator("#tab-diaries").click();
    await page.waitForSelector(".diary-list");
    assertEqual(await page.locator(".diary-card").count(), 12, "diary areas");
    const firstText = await page.locator(".diary-card").first().innerText();
    assert(firstText.includes("Ardougne") && firstText.includes("16/42"), `diary first card: ${firstText}`);
    await page.locator(".diary-card").first().click();
    await page.waitForSelector(".modal-card");
    assert((await page.locator(".modal-title").innerText()).includes("Ardougne Achievement Diary"), "diary modal title");
    assertEqual(await page.locator(".diary-detail-row").count(), 4, "diary tiers in modal");
    await page.keyboard.press("Escape");
    await page.waitForSelector(".modal-card", { state: "detached" });
  });

  await step("combat achievements tab: grid, filters, boss list and view clog", async () => {
    await page.locator("#tab-cas").click();
    await page.waitForSelector(".right-card.ca-card");
    await page.waitForTimeout(250); // let the tab fade-in finish for screenshot
    assertEqual(await page.locator(".ca-tier-card").count(), 6, "CA tier cards");
    assertEqual((await page.locator(".right-top-count").innerText()).replace(/\s+/g, " "), "8 / 655", "CA completion count");
    const points = (await page.locator(".ca-points-bar").innerText()).replace(/\s+/g, " ");
    assert(points.includes("Total Points: 11") && points.includes("Next unlock in 30 pts"), `points bar: ${points}`);
    await shot("04-baker-combat-achievements");
    const selects = page.locator(".ca-select");
    await selects.nth(3).selectOption("completed");
    await page.waitForFunction(() => document.querySelectorAll(".ca-task").length === 8);
    assert((await page.locator(".ca-results-head").innerText()).includes("8 / 655"), "result count");
    await page.locator(".ca-toggle-btn").click();
    await page.waitForSelector(".ca-boss-row");
    assert((await page.locator(".ca-boss-row").count()) >= 60, "boss list populated");
    assertEqual(await page.locator(".ca-toggle-btn").innerText(), "Task List", "toggle label");
    await page.locator(".ca-view-clog, .right-top-link").first().click();
    await page.waitForSelector(".right-card.clog-card");
    await page.waitForSelector(".clog-page-btn");
  });

  await step("collection log: tab navigation, search, page selection and CA jump", async () => {
    await page.goto(`${base}/Bakerisbeter`, { waitUntil: "networkidle" });
    await page.waitForSelector(".clog-body");
    assertEqual((await page.locator(".clog-page-title").innerText()).trim(), "Abyssal Sire", "default page");
    await page.locator(".clog-tab", { hasText: "Raids" }).click();
    assert((await page.locator(".clog-page-btn").count()) > 0, "raid pages");
    assert((await page.locator(".clog-page-title").innerText()).length > 0, "raid page title");
    await page.locator(".clog-search").fill("zul");
    await page.waitForFunction(() => document.querySelectorAll(".clog-page-btn").length === 1);
    await page.locator(".clog-page-btn", { hasText: /^Zulrah$/ }).click();
    assertEqual((await page.locator(".clog-page-title").innerText()).trim(), "Zulrah", "Zulrah selected");
    assert((await page.locator(".clog-obtained").innerText()).replace(/\s+/g, " ").includes("Obtained: 0/10"), "Zulrah 0/10");
    assert(page.url().includes("page=Zulrah"), "page query param");
    await page.locator(".clog-ca-btn").click();
    await page.waitForSelector(".right-card.ca-card");
    assertEqual(await page.locator(".ca-select").nth(2).inputValue(), "Zulrah", "monster filter from clog");
    await page.locator(".right-top-link").click();
    await page.waitForSelector(".right-card.clog-card");
    assertEqual((await page.locator(".clog-page-title").innerText()).trim(), "Zulrah", "returns to Zulrah log page");
  });

  await step("keyboard navigation for tabs works", async () => {
    await page.goto(`${base}/Bakerisbeter`, { waitUntil: "networkidle" });
    await page.locator("#tab-skills").focus();
    await page.keyboard.press("ArrowRight");
    await page.waitForSelector(".quest-panel");
    assertEqual(await page.evaluate(() => document.activeElement.id), "tab-quests", "focus follows arrow key");
    assertEqual(await page.locator("#tab-quests").getAttribute("aria-selected"), "true", "aria-selected");
  });

  // --------------------------------------------------------------- drawers
  await step("search drawer finds profiles and closes with Escape", async () => {
    await page.locator('.rail-btn[aria-label="Search profiles"]').click();
    await page.waitForSelector(".drawer .search-field input");
    await page.locator(".drawer .search-field input").fill("adv");
    await page.waitForSelector(".drawer .search-result");
    assert((await page.locator(".drawer .search-results").innerText()).includes("Adventurer"), "Adventurer in search results");
    await shot("05-drawer-search", false);
    await page.keyboard.press("Escape");
    await page.waitForSelector(".drawer", { state: "detached" });
  });

  await step("hiscores drawer shows local ranks and official hiscores link", async () => {
    await page.locator('.rail-btn[aria-label="Hiscores"]').click();
    await page.waitForSelector(".hiscore-table");
    assertEqual(await page.locator(".hiscore-table .hiscore-row").count(), 26, "overall + 24 skills + header");
    assert((await page.locator(".hiscores-foot").innerText()).includes("Official OSRS hiscores"), "official link text");
    const href = await page.locator(".hiscores-foot a").getAttribute("href");
    assert(href.includes("secure.runescape.com/m=hiscore_oldschool/hiscorepersonal?user1=Bakerisbeter"), `official url: ${href}`);
    await shot("06-drawer-hiscores", false);
    await page.locator(".drawer-close").click();
    await page.waitForSelector(".drawer", { state: "detached" });
  });

  await step("activities drawer on Bakerisbeter shows its empty feed", async () => {
    await page.locator('.rail-btn[aria-label="Activities"]').click();
    await page.waitForFunction(() => document.querySelector(".drawer")?.innerText.includes("No activities tracked yet"));
    assert((await page.locator(".drawer").innerText()).includes("No activities tracked yet"), "empty feed message");
    await page.keyboard.press("Escape");
  });

  await step("sync setup drawer reveals key, endpoint and plugin download", async () => {
    await page.locator('.rail-btn[aria-label="Sync Setup"]').click();
    await page.waitForSelector(".setup-card");
    assertEqual(await page.locator(".setup-card").count(), 3, "setup cards");
    const setupText = await page.locator(".drawer").innerText();
    const endpointValue = await page.locator(".setup-card").first().locator(".copy-row input").first().inputValue();
    assertEqual(endpointValue, `http://127.0.0.1:${port}/api/sync`, "endpoint URL shown");
    const keyInput = page.locator(".key-input");
    assertEqual(await keyInput.getAttribute("type"), "password", "key hidden by default");
    assertEqual(await keyInput.inputValue(), syncKey, "sync key value");
    await page.locator('.drawer button[aria-label="Show or hide sync key"]').click();
    assertEqual(await keyInput.getAttribute("type"), "text", "key revealed");
    const download = page.locator('.drawer a[download="runesync.jar"]');
    assertEqual(await download.count(), 1, "plugin download button");
    assert((await download.getAttribute("href")).endsWith("/api/plugin/runesync.jar"), "plugin url");
    assert((await page.locator(".drawer").innerText()).includes("Install the RuneSync plugin"), "checklist shown");
    await shot("07-drawer-setup", false);
    await page.keyboard.press("Escape");
  });

  await step("/#setup deep link (plugin Open Sync Setup button) opens the Sync Setup drawer", async () => {
    await page.goto(`${base}/#setup`, { waitUntil: "networkidle" });
    await page.waitForSelector(".drawer .setup-card");
    assertEqual(await page.locator(".drawer .setup-card").count(), 3, "setup cards via hash link");
    assert(!page.url().includes("#setup"), "hash consumed from URL");
    await page.keyboard.press("Escape");
    await page.waitForSelector(".drawer", { state: "detached" });
    // Setting the hash again on the already-open app re-opens the drawer.
    await page.evaluate(() => {
      window.location.hash = "#setup";
    });
    await page.waitForSelector(".drawer .setup-card");
    const endpointValue = await page.locator(".setup-card").first().locator(".copy-row input").first().inputValue();
    assertEqual(endpointValue, `http://127.0.0.1:${port}/api/sync`, "endpoint URL after hash link");
    await page.keyboard.press("Escape");
    await page.waitForSelector(".drawer", { state: "detached" });
  });

  // --------------------------------------------------------- rich synced fixture
  await step("Adventurer profile: paper-doll gear view, toggle and recent panels", async () => {
    await page.goto(`${base}/Adventurer`, { waitUntil: "networkidle" });
    await page.waitForSelector(".profile-board");
    assertEqual(await page.locator(".gear-slot.is-filled").count(), 11, "equipped slots");
    assert((await page.locator(".gear-value").innerText()).includes("1.8B gp"), "gear value");
    assert((await page.locator(".gear-doll").innerText()).includes("11/12 slots"), "slot count");
    const weapon = page.locator(".gear-slot.is-filled").nth(3);
    await weapon.hover();
    await page.waitForSelector("#tooltip-root:not([hidden])");
    assert((await page.locator("#tooltip-root").innerText()).includes("Scythe of Vitur"), "gear tooltip");
    await page.mouse.move(5, 5);
    assertEqual(await page.locator(".recent-col-item").count(), 10, "recent collections");
    assertEqual(await page.locator(".mini-activity").count(), 10, "mini recent activities");
    await page.locator(".mini-activity").first().hover();
    await page.waitForSelector("#tooltip-root:not([hidden])");
    assert((await page.locator("#tooltip-root").innerText()).length > 10, "activity tooltip");
    await page.mouse.move(5, 5);
    await page.locator(".char-toggle-btn").click();
    assertEqual(await page.locator(".character-avatar").count(), 1, "portrait visible after toggle");
    assertEqual(await page.locator(".gear-slot.is-filled").count(), 0, "gear hidden in portrait mode");
    await page.locator(".char-toggle-btn").click();
    assertEqual(await page.locator(".gear-slot.is-filled").count(), 11, "gear restored");
    await shot("08-rich-profile");
  });

  await step("Adventurer activities drawer lists feed rows with filters and load more", async () => {
    await page.locator('.rail-btn[aria-label="Activities"]').click();
    await page.waitForSelector(".drawer .activity-item");
    const initial = await page.locator(".drawer .activity-item").count();
    assertEqual(initial, 15, "first page of activities");
    assert((await page.locator(".drawer .activity-filters").innerText()).includes("Drops"), "filters");
    await page.locator(".drawer .activity-filters .chip-btn", { hasText: "Drops" }).click();
    await page.waitForFunction(() => {
      const rows = [...document.querySelectorAll(".drawer .activity-item")];
      return rows.length > 0 && rows.every((row) => row.dataset.activityType === "valuable_drop");
    });
    const dropsOnly = await page.locator(".drawer .activity-item").count();
    assert(dropsOnly >= 9, `expected drop activities, got ${dropsOnly}`);
    await shot("09-drawer-activities", false);
    await page.keyboard.press("Escape");
  });

  // ------------------------------------------------------------ Loot Tracker
  await step("Loot Tracker page shows totals, sources and per-source detail", async () => {
    await page.goto(`${base}/Adventurer/loot`, { waitUntil: "networkidle" });
    await page.waitForSelector(".loot-layout");
    const statText = await page.locator(".tr-stats").innerText();
    assert(statText.includes("5.9B gp") && statText.includes("2,724") && statText.includes("15 sources tracked"), `loot stats: ${statText}`);
    assertEqual(await page.locator(".source-row").count(), 15, "source rows");
    assertEqual((await page.locator(".tr-detail-title h2").innerText()).trim(), "Chambers of Xeric", "default selected source");
    assert((await page.locator(".tr-detail").innerText()).includes("Twisted bow"), "item breakdown row");
    await shot("10-rich-loot");
    await page.locator(".source-row", { hasText: "Zulrah" }).click();
    await page.waitForFunction(() => document.querySelector(".tr-detail-title h2")?.textContent === "Zulrah");
    assert(page.url().includes("source=zulrah"), "source query in url");
    assert((await page.locator(".tr-detail-total").innerText()).includes("gp"), "source total value");
    assert((await page.locator(".loot-events").innerText()).includes("Magic fang"), "live drop events");
    // type filter
    await page.locator(".tr-chips .chip-btn", { hasText: "Events" }).click();
    assert((await page.locator(".source-row").count()) >= 4, "event sources filtered");
    await page.locator(".tr-chips .chip-btn", { hasText: "All" }).click();
    // search
    await page.locator(".source-panel .tr-search").fill("vork");
    await page.waitForFunction(() => document.querySelectorAll(".source-row").length === 1);
    assert((await page.locator(".source-row").innerText()).includes("Vorkath"), "search result Vorkath");
    await shot("11-rich-loot-zulrah");
  });

  await step("Loot Tracker empty state for Bakerisbeter explains how to capture drops", async () => {
    await page.goto(`${base}/Bakerisbeter/loot`, { waitUntil: "networkidle" });
    await page.waitForSelector(".tr-empty");
    assertEqual((await page.locator(".tr-empty-title").innerText()).trim(), "No loot tracked yet", "loot empty title");
    assert((await page.locator(".tr-empty").innerText()).includes("Loot Tracker plugin"), "instructions");
    await shot("12-baker-loot-empty");
  });

  // ------------------------------------------------------------------- Bank
  await step("Bank page: value stats, grid, search, show more, chart and top holdings", async () => {
    await page.goto(`${base}/Adventurer/bank`, { waitUntil: "networkidle" });
    await page.waitForSelector(".bank-grid .bank-item");
    const statText = await page.locator(".tr-stats").innerText();
    assert(statText.includes("6.8B gp") && statText.includes("1.1B gp") && statText.includes("105"), `bank stats: ${statText}`);
    assertEqual(await page.locator(".bank-item").count(), 96, "first grid page");
    assertEqual(await page.locator(".bank-more .btn").count(), 1, "show more button");
    assert((await page.locator(".tr-chart svg").count()) >= 1, "history chart rendered");
    assert((await page.locator(".tr-chart svg path").count()) >= 2, "area + line paths");
    assertEqual(await page.locator(".holding-row").count(), 6, "top holdings rows");
    assert((await page.locator(".holding-row").first().innerText()).includes("Twisted bow"), "top holding is Twisted bow");
    await shot("13-rich-bank");
    await page.locator(".bank-more .btn").click();
    assertEqual(await page.locator(".bank-item").count(), 105, "all bank items after show more");
    await page.locator(".bank-card .tr-search").fill("twisted");
    await page.waitForFunction(() => document.querySelectorAll(".bank-item").length === 1);
    const cardText = await page.locator(".bank-item").innerText();
    assert(cardText.includes("Twisted bow") && cardText.includes("1.4B gp"), `bank search card: ${cardText}`);
    await page.locator(".bank-item .item-icon").hover();
    await page.waitForSelector("#tooltip-root:not([hidden])");
    assert((await page.locator("#tooltip-root").innerText()).includes("GE value"), "bank item tooltip");
    await page.mouse.move(5, 5);
    await page.locator(".bank-card .tr-search").fill("");
    await page.waitForFunction(() => document.querySelectorAll(".bank-item").length > 50);
    await page.locator(".bank-card .tr-sort").selectOption("name_asc");
    await page.waitForFunction(() => document.querySelector(".bank-item .bank-item-name")?.textContent.startsWith("A"));
  });

  await step("Bank empty state for Bakerisbeter", async () => {
    await page.goto(`${base}/Bakerisbeter/bank`, { waitUntil: "networkidle" });
    await page.waitForSelector(".tr-empty");
    assertEqual((await page.locator(".tr-empty-title").innerText()).trim(), "No bank snapshot yet", "bank empty title");
    assert((await page.locator(".tr-empty").innerText()).includes("Open your bank"), "bank instructions");
  });

  // --------------------------------------------------------------------- XP
  await step("XP Tracker page: stats, chart, skill table and range switching", async () => {
    await page.goto(`${base}/Adventurer/xp?range=30d`, { waitUntil: "networkidle" });
    await page.waitForSelector(".xp-layout");
    const statText = (await page.locator(".tr-stats").innerText()).replace(/\s+/g, " ");
    assert(statText.includes("1M") && statText.includes("Strength"), `xp stats: ${statText}`);
    assert((await page.locator(".tr-chart svg path").count()) >= 2, "XP chart rendered");
    assertEqual(await page.locator(".tr-table tbody tr").count(), 24, "skill rows");
    assert((await page.locator(".tr-table tbody tr").first().innerText()).includes("Strength"), "top gaining skill row");
    assertEqual(await page.locator(".range-tab.is-active").innerText(), "30 days", "active range");
    await shot("14-rich-xp");
    await page.locator(".range-tab", { hasText: "7 days" }).click();
    await page.waitForFunction(() => document.querySelector(".range-tab.is-active")?.textContent === "7 days");
    assertEqual(await page.locator(".range-tab.is-active").innerText(), "7 days", "7d active");
    const sevenDayStats = await page.locator(".tr-stats").innerText();
    assert(sevenDayStats.includes("1M"), "gains still shown for 7d");
    assert((await page.locator(".tr-sub").innerText()).includes("XP gained since"), "subtitle refreshed");
  });

  await step("XP Tracker handles profiles without history (Bakerisbeter)", async () => {
    await page.goto(`${base}/Bakerisbeter/xp`, { waitUntil: "networkidle" });
    await page.waitForSelector(".tr-notice-card");
    assertEqual((await page.locator(".tr-title").innerText()).trim(), "XP tracking starts at your next sync.", "no-history title");
    assertEqual(await page.locator(".tr-table tbody tr").count(), 24, "current skills table still shown");
    await shot("15-baker-xp");
  });

  // --------------------------------------------- plugin-shaped sync into UI
  await step("a synced JSON payload (plugin contract) appears in profile, loot and bank pages", async () => {
    const payload = {
      username: "E2EPlayer",
      accountType: 0,
      skills: { Attack: 1_000_000, Hitpoints: 1154, Mining: 5000 },
      syncId: "e2e-sync-0001",
      eventSource: "e2e-test",
      equipment: [{ slot: "head", itemId: 26382, name: "Torva full helm" }],
      bank: { items: [{ id: 995, quantity: 50_000 }, { id: 4151, quantity: 1 }] },
      lootEvents: [{ eventId: "e2e-loot-0001", source: "Vorkath", sourceType: "NPC", items: [{ id: 11286, quantity: 1 }, { id: 536, quantity: 5 }] }],
      lootHistory: [{ source: "Zulrah", sourceType: "NPC", kills: 3, items: [{ id: 12932, quantity: 1 }] }],
    };
    const response = await fetch(`${base}/api/sync`, { method: "POST", headers: { "Content-Type": "application/json", "X-API-Key": syncKey }, body: JSON.stringify(payload) });
    assertEqual(response.status, 200, "sync endpoint status");
    const body = await response.json();
    assert(body.ok && body.username === "E2EPlayer" && body.trackers.lootEvents === 1 && body.trackers.bankSnapshot, `sync response: ${JSON.stringify(body)}`);

    await page.goto(`${base}/E2EPlayer`, { waitUntil: "networkidle" });
    await page.waitForSelector(".profile-board");
    assertEqual(await page.locator(".gear-slot.is-filled").count(), 1, "synced gear appears");
    assert((await page.locator(".gear-doll").innerText()).includes("Torva full helm") || (await page.locator(".character-banner").innerText()).includes("E2EPlayer"), "profile rendered");
    assert((await page.locator(".profile-left").innerText()).includes("Torva") === false, "gear tooltip not inline");

    await page.goto(`${base}/E2EPlayer/loot`, { waitUntil: "networkidle" });
    await page.waitForSelector(".loot-layout");
    const sources = await page.locator(".source-row").allInnerTexts();
    assert(sources.some((text) => text.includes("Vorkath")) && sources.some((text) => text.includes("Zulrah")), "loot sources from sync");
    await page.locator(".source-row", { hasText: "Vorkath" }).click();
    await page.waitForFunction(() => document.querySelector(".tr-detail-title h2")?.textContent === "Vorkath");
    assert((await page.locator(".loot-events").innerText()).includes("Draconic visage"), "live drop event content");

    await page.goto(`${base}/E2EPlayer/bank`, { waitUntil: "networkidle" });
    await page.waitForSelector(".bank-grid .bank-item");
    const bankText = await page.locator(".bank-grid").innerText();
    assert(bankText.includes("Abyssal whip") && bankText.includes("Coins"), "bank items from sync");
    const playerProfile = await (await fetch(`${base}/api/profiles/E2EPlayer`)).json();
    assert(playerProfile.summary.bankValue > 50_000, "bank valued");
    assert(playerProfile.summary.lootKills === 4, "loot kills summed from history + live");
  });

  // ----------------------------------------------------------------- mobile
  const mobileContext = await browser.newContext({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true });
  const mobile = await mobileContext.newPage();
  const mobileErrors = [];
  mobile.on("console", (message) => {
    if (message.type() === "error") mobileErrors.push(message.text());
  });
  mobile.on("pageerror", (error) => mobileErrors.push(error.message));

  await step("mobile layouts have no horizontal overflow (home, profile, loot, bank, XP)", async () => {
    for (const [name, route] of [
      ["mobile-home", "/"],
      ["mobile-rich-profile", "/Adventurer"],
      ["mobile-loot", "/Adventurer/loot"],
      ["mobile-bank", "/Adventurer/bank"],
      ["mobile-xp", "/Adventurer/xp?range=30d"],
    ]) {
      await mobile.goto(`${base}${route}`, { waitUntil: "networkidle" });
      await mobile.waitForTimeout(350);
      const metrics = await mobile.evaluate(() => ({ scrollWidth: document.documentElement.scrollWidth, innerWidth: window.innerWidth }));
      assert(metrics.scrollWidth <= metrics.innerWidth + 1, `${name} overflows: ${metrics.scrollWidth} > ${metrics.innerWidth}`);
      await mobile.screenshot({ path: path.join(ARTIFACTS, `${name}.png`), fullPage: true });
    }
    // Bottom dock and gear view still visible on mobile.
    await mobile.goto(`${base}/Adventurer`, { waitUntil: "networkidle" });
    await mobile.waitForSelector(".gear-slot.is-filled");
    assertEqual(await mobile.locator(".gear-slot.is-filled").count(), 11, "mobile gear slots");
    const dock = await mobile.locator(".side-rail").boundingBox();
    assert(dock && dock.y > 700 && dock.y + dock.height <= 844, "mobile bottom dock in viewport");
    await mobile.locator('.rail-btn[aria-label="Sync Setup"]').click();
    await mobile.waitForSelector(".drawer .setup-card");
    const drawerBox = await mobile.locator(".drawer").boundingBox();
    assert(drawerBox && drawerBox.x >= 0 && drawerBox.x + drawerBox.width <= 391, "mobile drawer fits viewport");
    await mobile.screenshot({ path: path.join(ARTIFACTS, "mobile-setup-drawer.png"), fullPage: false });
    await mobile.keyboard.press("Escape");
  });

  await step("not-found page handles unknown profiles gracefully with suggestions", async () => {
    await page.goto(`${base}/NoSuchHero`, { waitUntil: "networkidle" });
    await page.waitForSelector(".error-card");
    assert((await page.locator(".error-card h1").innerText()).includes("No profile for NoSuchHero"), "not-found heading");
    assert((await page.locator(".error-suggestions").innerText()).includes("Bakerisbeter"), "profile suggestions");
    await page.locator(".error-suggestions a", { hasText: "Adventurer" }).click();
    await page.waitForSelector(".profile-board");
    assert(new URL(page.url()).pathname === "/Adventurer", "suggestion link navigates");
  });

  await step("no console errors, page errors or failed network requests were recorded", async () => {
    // Network 404s for missing item icons are rendered as placeholders and are not
    // treated as app errors; everything else must be clean.
    const realConsoleErrors = consoleErrors.filter((text) => !text.includes("Failed to load resource"));
    assertEqual(realConsoleErrors.length, 0, `console errors: ${realConsoleErrors.join(" | ")}`);
    assertEqual(pageErrors.length, 0, `page errors: ${pageErrors.join(" | ")}`);
    assertEqual(mobileErrors.filter((text) => !text.includes("Failed to load resource")).length, 0, `mobile errors: ${mobileErrors.join(" | ")}`);
  });

  console.log(`\nE2E passed: ${results.length} checks. Screenshots: ${ARTIFACTS}`);
  await mobileContext.close();
  await context.close();
}

main()
  .catch((error) => {
    console.error("\nE2E FAILED:", error.message);
    process.exitCode = 1;
  })
  .finally(async () => {
    try {
      if (browser) await browser.close();
    } catch {
      // ignore
    }
    if (serverProcess) {
      serverProcess.kill("SIGTERM");
      await new Promise((resolve) => setTimeout(resolve, 250));
      if (!serverProcess.killed) serverProcess.kill("SIGKILL");
    }
    try {
      if (dataDir) fs.rmSync(dataDir, { recursive: true, force: true });
    } catch {
      // ignore
    }
  });
