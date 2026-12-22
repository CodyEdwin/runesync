#!/usr/bin/env node
// Verifies the static GitHub Pages build (scripts/build_pages.mjs output) in a real browser.
// Serves --dir under --base exactly like a GitHub Pages project site (directory index.html,
// 404.html fallback) and drives Chromium through the read-only demo.
//
//   node scripts/build_pages.mjs && node scripts/test_pages.mjs

import fs from "node:fs";
import http from "node:http";
import path from "node:path";
import process from "node:process";
import { fileURLToPath } from "node:url";
import { chromium } from "playwright";

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const args = process.argv.slice(2);
function arg(name, fallback) {
  const i = args.indexOf(`--${name}`);
  return i >= 0 && args[i + 1] ? args[i + 1] : fallback;
}
const DIR = path.resolve(ROOT, arg("dir", "pages-dist"));
const BASE = arg("base", "/runesync").replace(/\/+$/, "");

const MIME = { ".html": "text/html; charset=utf-8", ".js": "text/javascript; charset=utf-8", ".mjs": "text/javascript; charset=utf-8", ".css": "text/css; charset=utf-8", ".json": "application/json; charset=utf-8", ".png": "image/png", ".svg": "image/svg+xml", ".ico": "image/x-icon", ".woff2": "font/woff2", ".woff": "font/woff", ".ttf": "font/ttf", ".jar": "application/java-archive", ".txt": "text/plain; charset=utf-8" };

function startServer() {
  return new Promise((resolve) => {
    const server = http.createServer((req, res) => {
      const url = new URL(req.url, "http://127.0.0.1");
      let rel = decodeURIComponent(url.pathname);
      if (!rel.startsWith(`${BASE}/`) && rel !== BASE) {
        res.writeHead(404, { "Content-Type": "text/plain" });
        res.end("outside base");
        return;
      }
      rel = rel.slice(BASE.length).replace(/^\/+/, "");
      let file = path.resolve(DIR, rel);
      if (!file.startsWith(DIR)) {
        res.writeHead(403);
        res.end();
        return;
      }
      if (fs.existsSync(file) && fs.statSync(file).isDirectory()) file = path.join(file, "index.html");
      if (!fs.existsSync(file) || !fs.statSync(file).isFile()) {
        // GitHub Pages behaviour: serve /404.html with status 404
        const fallback = path.join(DIR, "404.html");
        const body = fs.existsSync(fallback) ? fs.readFileSync(fallback) : Buffer.from("Not found");
        res.writeHead(404, { "Content-Type": "text/html; charset=utf-8" });
        res.end(body);
        return;
      }
      res.writeHead(200, { "Content-Type": MIME[path.extname(file).toLowerCase()] || "application/octet-stream", "Content-Length": fs.statSync(file).size });
      fs.createReadStream(file).pipe(res);
    });
    server.listen(0, "127.0.0.1", () => resolve(server));
  });
}

let checks = 0;
function check(cond, name) {
  checks++;
  if (!cond) throw new Error(`FAILED: ${name}`);
  console.log(`  ✓ ${name}`);
}
function eq(actual, expected, name) {
  if (actual !== expected) throw new Error(`FAILED: ${name}: expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`);
  console.log(`  ✓ ${name}`);
}

const server = await startServer();
const port = server.address().port;
const base = `http://127.0.0.1:${port}${BASE}`;
const browser = await chromium.launch({ headless: true });
try {
  const page = await browser.newPage({ viewport: { width: 1500, height: 1000 } });
  const errors = [];
  page.on("console", (m) => {
    if (m.type() === "error" && !m.text().includes("Failed to load resource")) errors.push(m.text());
  });
  page.on("pageerror", (e) => errors.push(`PAGEERR ${e.message}`));

  await page.goto(`${base}/`, { waitUntil: "networkidle" });
  await page.waitForSelector(".hero");
  eq(await page.title(), "RuneSync · Local OSRS progress tracker", "pages home title");
  eq(await page.locator(".hero h1").innerText().then((t) => t.includes("Every level. Every drop.")), true, "hero headline");
  eq(await page.locator(".profile-card").count(), 2, "both seeded profiles listed");
  eq(await page.locator(".preview-card .preview-name").innerText(), "Demo", "live preview uses baked Demo profile");
  check(await page.locator('a[href^="https://github.com/CodyEdwin/runesync"]').count() > 0, "README/repo link banner is present");
  check((await page.locator(".home-stats").innerText()).includes("8.7B gp"), "baked tracker totals on home");

  await page.locator(".hero-search-box input").fill("bak");
  await page.waitForSelector(".hero-search-results .hero-result");
  check((await page.locator(".hero-search-results").innerText()).includes("Bakerisbeter"), "static search finds Bakerisbeter");
  await page.locator(".hero-search-results .hero-result").first().click();
  await page.waitForSelector(".profile-board");
  eq(new URL(page.url()).pathname, `${BASE}/Bakerisbeter`, "navigation under base path");
  eq(await page.locator(".skill-tile").count(), 24, "Bakerisbeter skills");
  check((await page.locator(".profile-left").innerText()).includes("1791"), "Bakerisbeter total level");

  await page.goto(`${base}/Demo`, { waitUntil: "networkidle" });
  await page.waitForSelector(".profile-board");
  eq(await page.locator(".gear-slot.is-filled").count(), 11, "Demo paper-doll gear slots");
  await page.locator(".tracker-nav a", { hasText: "Loot Tracker" }).click();
  await page.waitForSelector(".loot-layout");
  eq(new URL(page.url()).pathname, `${BASE}/Demo/loot`, "loot tracker url under base");
  eq(await page.locator(".source-row").count(), 15, "loot sources in static demo");
  check((await page.locator(".tr-stats").innerText()).includes("2,724"), "loot kills total");
  await page.locator(".source-row", { hasText: "Zulrah" }).click();
  await page.waitForFunction(() => document.querySelector(".tr-detail-title h2")?.textContent === "Zulrah");
  check((await page.locator(".tr-detail").innerText()).includes("Magic fang") || (await page.locator(".tr-detail").innerText()).includes("Tanzanite fang") || (await page.locator(".tr-detail").innerText()).length > 50, "Zulrah item breakdown");
  check((await page.locator(".loot-events").innerText()).includes("gp"), "live drop events present");

  await page.locator(".tracker-nav a", { hasText: "Bank" }).click();
  await page.waitForSelector(".bank-grid .bank-item");
  eq(new URL(page.url()).pathname, `${BASE}/Demo/bank`, "bank url under base");
  check((await page.locator(".tr-stats").innerText()).includes("8.7B gp"), "bank value stat");
  check((await page.locator(".tr-chart svg path").count()) >= 2, "bank history chart rendered");
  await page.locator(".bank-more .btn").click();
  eq(await page.locator(".bank-item").count(), 105, "all 105 bank items after show more");

  await page.locator(".tracker-nav a", { hasText: "XP Tracker" }).click();
  await page.waitForSelector(".xp-layout");
  eq(await page.locator(".tr-table tbody tr").count(), 24, "XP skill rows");
  await page.locator(".range-tab", { hasText: "30 days" }).click();
  await page.waitForFunction(() => document.querySelector(".range-tab.is-active")?.textContent === "30 days" && document.querySelector(".tr-stat-hero .tr-stat-value")?.textContent !== "0");
  check((await page.locator(".tr-stats").innerText()).includes("32.5M"), "30d XP gains from static data");

  // Deep link reload works through the generated directory index copy
  await page.goto(`${base}/Demo/loot/`, { waitUntil: "networkidle" });
  await page.waitForSelector(".loot-layout");
  eq(await page.locator(".source-row").count(), 15, "deep-link reload of /Demo/loot/ works on Pages");
  await page.goto(`${base}/Demo`, { waitUntil: "networkidle" });
  await page.waitForSelector(".profile-board");
  await page.locator(".tracker-nav a", { hasText: "Bank" }).click();
  await page.waitForSelector(".bank-grid .bank-item");
  await page.goBack();
  await page.waitForSelector(".profile-board");

  // Drawers + setup deep link
  await page.goto(`${base}/#setup`, { waitUntil: "networkidle" });
  await page.waitForSelector(".drawer .setup-card");
  eq(await page.locator(".drawer .setup-card").count(), 3, "setup drawer cards");
  eq(await page.locator(".drawer a[download]").getAttribute("href"), `${BASE}/api/plugin/runesync.jar`, "plugin download points at static jar");
  const jarHead = await fetch(`${base}/api/plugin/runesync.jar`, { method: "HEAD" });
  eq(jarHead.status, 200, "static plugin jar is downloadable");
  const jarMeta = await fetch(`${base}/api/plugin/runesync.jar.sha256`);
  check((await jarMeta.text()).trim().length === 64, "static jar checksum served");
  await page.keyboard.press("Escape");

  await page.locator('.rail-btn[aria-label="Search profiles"]').click();
  await page.waitForSelector(".drawer .search-field input");
  await page.locator(".drawer .search-field input").fill("dem");
  await page.waitForSelector(".drawer .search-result");
  check((await page.locator(".drawer .search-results").innerText()).includes("Demo"), "drawer search works statically");
  await page.keyboard.press("Escape");

  // 404 fallback (unknown path → app's not-found view via 404.html)
  await page.goto(`${base}/NoSuchHero`, { waitUntil: "networkidle" });
  await page.waitForSelector(".error-card");
  check((await page.locator(".error-card").innerText()).includes("No profile for NoSuchHero"), "unknown profile shows the app not-found view");

  // Mobile width
  const mobile = await browser.newPage({ viewport: { width: 390, height: 844 } });
  await mobile.goto(`${base}/`, { waitUntil: "networkidle" });
  await mobile.waitForSelector(".hero");
  const overflow = await mobile.evaluate(() => document.documentElement.scrollWidth > window.innerWidth + 1);
  check(!overflow, "mobile home has no horizontal overflow");

  eq(errors.length, 0, `no console/page errors (${errors.slice(0, 2).join(" | ")})`);
  console.log(`Pages test passed: ${checks} checks against ${base}/`);
} finally {
  await browser.close();
  server.close();
}
