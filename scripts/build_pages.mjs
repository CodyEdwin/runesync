#!/usr/bin/env node
// Builds the static GitHub Pages site for RuneSync into --out (default: pages-dist).
// It bakes the real seeded Bakerisbeter profile from a temporary RuneSync server instance into
// static JSON, copies the real website with a /runesync/ base path, and adds a small
// fetch/history shim so the profile board, Loot Tracker, Bank and XP Tracker work read-only on
// GitHub Pages. No synthetic profile is included.
//
//   node scripts/build_pages.mjs [--out pages-dist] [--base /runesync] [--jar plugin/build/runesync.jar]
//
// Publish the output to the gh-pages branch (GitHub Pages -> Build from branch gh-pages / root).

import { spawn } from "node:child_process";
import fs from "node:fs";
import net from "node:net";
import os from "node:os";
import path from "node:path";
import process from "node:process";
import { fileURLToPath } from "node:url";

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const args = process.argv.slice(2);
function arg(name, fallback) {
  const i = args.indexOf(`--${name}`);
  return i >= 0 && args[i + 1] ? args[i + 1] : fallback;
}
const OUT = path.resolve(ROOT, arg("out", "pages-dist"));
const BASE = arg("base", "/runesync").replace(/\/+$/, "");
const JAR = path.resolve(ROOT, arg("jar", "plugin/build/runesync.jar"));
const PROJECTS = ["bakerisbeter"];
const PROJECT_NAMES = { bakerisbeter: "Bakerisbeter" };

function freePort() {
  return new Promise((resolve, reject) => {
    const s = net.createServer();
    s.on("error", reject);
    s.listen(0, "127.0.0.1", () => {
      const { port } = s.address();
      s.close(() => resolve(port));
    });
  });
}

async function waitForHealth(base, timeoutMs = 90000) {
  const start = Date.now();
  while (Date.now() - start < timeoutMs) {
    try {
      const r = await fetch(`${base}/api/health`);
      if (r.ok) return;
    } catch {
      // not ready
    }
    await new Promise((r) => setTimeout(r, 250));
  }
  throw new Error("RuneSync server did not become healthy while baking static data");
}

function copyTree(src, dst, transform) {
  fs.mkdirSync(dst, { recursive: true });
  for (const entry of fs.readdirSync(src, { withFileTypes: true })) {
    const from = path.join(src, entry.name);
    const to = path.join(dst, entry.name);
    if (entry.isDirectory()) copyTree(from, to, transform);
    else if (transform) transform(from, to);
    else fs.copyFileSync(from, to);
  }
}

const TEXT_EXT = new Set([".html", ".js", ".mjs", ".css", ".json", ".svg", ".txt", ".webmanifest"]);

function rewriteText(text) {
  let out = text;
  for (const prefix of ["assets", "api", "data", "css", "js", "static-data"]) {
    out = out.split(`"/${prefix}/`).join(`"${BASE}/${prefix}/`);
    out = out.split(`'/${prefix}/`).join(`'${BASE}/${prefix}/`);
    out = out.split("`/" + prefix + "/").join("`" + BASE + "/" + prefix + "/");
    out = out.split(`(/${prefix}/`).join(`(${BASE}/${prefix}/`);
  }
  out = out.split('href="/"').join(`href="${BASE}/"`);
  out = out.split('href: "/"').join(`href: "${BASE}/"`);
  out = out.split('"/favicon.ico"').join(`"${BASE}/favicon.ico"`);
  return out;
}

const SHIM = `/* RuneSync static GitHub Pages shim: serves baked API data and applies the ${BASE} base path. */
(function () {
  var BASE = ${JSON.stringify(BASE)};
  window.__RUNESYNC_BASE__ = BASE;
  var DATA = BASE + "/static-data/";
  var origFetch = window.fetch.bind(window);
  var cache = new Map();
  function load(name) {
    if (!cache.has(name)) {
      cache.set(name, origFetch(DATA + name + ".json").then(function (r) {
        if (!r.ok) throw new Error("missing static data " + name);
        return r.json();
      }));
    }
    return cache.get(name);
  }
  function reply(obj, status) {
    return Promise.resolve(new Response(JSON.stringify(obj), { status: status || 200, headers: { "Content-Type": "application/json" } }));
  }
  function sourceKey(name) { return String(name || "").trim().toLowerCase().replace(/\\s+/g, " "); }
  function filterProfiles(all, q, limit) {
    var needle = String(q || "").trim().toLowerCase();
    var list = all.filter(function (p) {
      if (!needle) return true;
      return (String(p.username || "") + " " + String(p.groupName || "")).toLowerCase().indexOf(needle) >= 0;
    });
    if (limit) list = list.slice(0, Math.max(1, Math.min(25, Number(limit) || 8)));
    return list;
  }
  window.fetch = async function (input, init) {
    var url = typeof input === "string" ? input : (input && input.url) || "";
    var abs = new URL(url, location.href);
    if (!abs.pathname.startsWith(BASE + "/api/")) return origFetch(input, init);
    var rel = abs.pathname.slice((BASE + "/api").length);
    var q = abs.searchParams;
    try {
      if (rel === "/health") return reply(await load("health"));
      if (rel === "/prices") return reply({ prices: await load("prices") });
      if (rel === "/prices/refresh") return reply({ refreshed: false, prices: await load("prices") });
      if (rel === "/setup") return reply(await load("setup"));
      if (rel === "/profiles") {
        var list = filterProfiles(await load("profiles"), q.get("q"));
        return reply({ profiles: list, count: list.length });
      }
      if (rel === "/search") {
        return reply({ profiles: filterProfiles(await load("profiles"), q.get("q"), q.get("limit")) });
      }
      var m = rel.match(/^\\/profiles\\/([^/]+)(?:\\/(activities|hiscores|loot|bank|xp))?$/);
      if (!m) return reply({ error: "Not available in the static snapshot", code: "static_snapshot" }, 404);
      var who = decodeURIComponent(m[1]).toLowerCase();
      var sub = m[2] || "profile";
      if (sub === "profile") {
        try { return reply(await load("profile-" + who)); }
        catch (e) { return reply({ error: "No profile found for " + decodeURIComponent(m[1]), code: "not_found" }, 404); }
      }
      if (sub === "hiscores") return reply(await load("hiscores-" + who));
      if (sub === "bank") return reply(await load("bank-" + who));
      if (sub === "xp") {
        var range = q.get("range") || "7d";
        if (["24h", "7d", "30d", "all"].indexOf(range) < 0) range = "7d";
        return reply(await load("xp-" + who + "-" + range));
      }
      if (sub === "activities") {
        var all = await load("activities-" + who);
        var types = (q.get("types") || "").split(",").map(function (t) { return t.trim(); }).filter(Boolean);
        var rows = all.filter(function (a) { return !types.length || types.indexOf(a.type) >= 0; });
        var cursor = q.get("cursor");
        if (cursor) rows = rows.filter(function (a) { return Number(a.id) < Number(cursor); });
        var limit = Math.max(1, Math.min(100, Number(q.get("limit")) || 20));
        var more = rows.length > limit;
        var page = rows.slice(0, limit);
        return reply({ activities: page, hasMore: more, nextCursor: more && page.length ? String(page[page.length - 1].id) : null });
      }
      if (sub === "loot") {
        var data = await load("loot-" + who);
        var wanted = sourceKey(q.get("source") || "");
        var limit = Math.max(1, Math.min(100, Number(q.get("events")) || 25));
        var sources = data.sources || [];
        var src = sources.find(function (s) { return s.key === wanted; }) || sources[0] || null;
        var selected = null;
        if (src) {
          var events = (data.recentEvents || []).filter(function (ev) { return ev.sourceKey === src.key; });
          selected = Object.assign({}, src, { events: events.slice(0, limit), eventCount: events.length, hasMoreEvents: events.length > limit });
        }
        data.selected = selected;
        return reply(data);
      }
      return reply({ error: "Not available in the static snapshot", code: "static_snapshot" }, 404);
    } catch (e) {
      return reply({ error: "Static snapshot data is unavailable (" + (e && e.message) + ")", code: "static_snapshot" }, 503);
    }
  };
  function fixUrl(url) {
    if (typeof url === "string" && url.startsWith("/") && url !== BASE && !url.startsWith(BASE + "/")) return BASE + url;
    return url;
  }
  var push = history.pushState.bind(history);
  var replace = history.replaceState.bind(history);
  history.pushState = function (state, title, url) { return push(state, title, fixUrl(url)); };
  history.replaceState = function (state, title, url) { return replace(state, title, fixUrl(url)); };
  function banner() {
    if (!document.body) return;
    var a = document.createElement("a");
    a.href = "https://github.com/CodyEdwin/runesync";
    a.target = "_blank";
    a.rel = "noopener";
    a.textContent = "Static GitHub Pages snapshot · read-only · Get RuneSync for RuneLite →";
    a.style.cssText = "position:fixed;left:50%;bottom:10px;transform:translateX(-50%);z-index:9999;background:rgba(20,16,12,.92);color:#ffb04a;border:1px solid #6b4a1d;border-radius:999px;padding:7px 14px;font:600 11px/1.3 system-ui,sans-serif;text-decoration:none;box-shadow:0 6px 18px rgba(0,0,0,.45);white-space:nowrap;max-width:94vw;overflow:hidden;text-overflow:ellipsis;";
    document.body.appendChild(a);
  }
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", banner);
  else banner();
})();
`;

async function collectActivities(base, who) {
  const all = [];
  let cursor = null;
  for (let i = 0; i < 20; i++) {
    const url = `${base}/api/profiles/${who}/activities?limit=100${cursor ? `&cursor=${cursor}` : ""}`;
    const page = await (await fetch(url)).json();
    all.push(...page.activities);
    if (!page.hasMore) break;
    cursor = page.nextCursor;
  }
  return all;
}

function collectIconIds(profile, loot, bank, activities) {
  const ids = new Set();
  const add = (v) => {
    const n = Number(v);
    if (Number.isInteger(n) && n > 0 && n <= 1_000_000) ids.add(n);
  };
  for (const e of profile.equipment || []) if (e.itemId) add(e.itemId);
  for (const it of profile.items || []) add(it.id);
  for (const it of profile.recentItems || []) if (it.data && it.data.itemId) add(it.data.itemId);
  for (const s of loot.sources || []) for (const it of s.items || []) add(it.id);
  for (const ev of loot.recentEvents || []) for (const it of ev.items || []) add(it.id);
  for (const it of bank.items || []) add(it.id);
  for (const it of bank.topHoldings || []) add(it.id);
  for (const a of activities || []) if (a.data && a.data.itemId) add(a.data.itemId);
  return [...ids].sort((a, b) => a - b);
}

async function main() {
  if (!fs.existsSync(JAR)) throw new Error(`Missing ${JAR}. Run ./plugin/build.sh first.`);
  const port = await freePort();
  const base = `http://127.0.0.1:${port}`;
  const dataDir = fs.mkdtempSync(path.join(os.tmpdir(), "runesync-pages-bake-"));
  const javaBin = process.env.JAVA || (process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, "bin", "java") : null)
    || (fs.existsSync("/usr/lib/jvm/java-21-openjdk-arm64/bin/java") ? "/usr/lib/jvm/java-21-openjdk-arm64/bin/java" : "java");
  const server = spawn(javaBin, ["-Xmx1g", `-Drunesync.port=${port}`, `-Drunesync.data.dir=${dataDir}`, "-Drunesync.price.refresh=0", "-jar", JAR], { stdio: ["ignore", "ignore", "pipe"] });
  let serverErr = "";
  server.stderr.on("data", (c) => (serverErr += c.toString()));
  try {
    await waitForHealth(base);
    const dataDirOut = path.join(OUT, "static-data");
    fs.rmSync(OUT, { recursive: true, force: true });
    fs.mkdirSync(dataDirOut, { recursive: true });

    const write = (name, value) => fs.writeFileSync(path.join(dataDirOut, `${name}.json`), typeof value === "string" ? value : JSON.stringify(value));
    const getJson = async (p) => (await fetch(base + p)).json();

    // Health / setup / prices / profile summaries
    const health = await getJson("/api/health");
    write("health", { ...health, version: "2.1.0-static", database: "static-snapshot" });
    const setup = await getJson("/api/setup");
    const jarBytes = fs.statSync(JAR).size;
    write("setup", {
      service: "RuneSync", version: "2.1.0", endpoint: base, syncUrl: base + "/api/sync", manifestUrl: base + "/api/manifest",
      apiHeader: "X-API-Key", apiKey: null, apiKeyHint: null, apiKeySource: "static GitHub Pages snapshot (no sync key)",
      plugin: { version: "2.1.0", available: true, url: `${BASE}/api/plugin/runesync.jar`, sha256: setup.plugin.sha256, size: jarBytes, defaultEndpoint: "http://127.0.0.1:8765" },
      listen: { host: "127.0.0.1", port: 8765, loopbackOnly: true }, recentSyncs: [], serverTime: setup.serverTime,
    });
    write("prices", (await getJson("/api/prices")).prices);
    const summaries = (await getJson("/api/profiles")).profiles;
    write("profiles", summaries);

    const iconIds = new Set();
    for (const key of PROJECTS) {
      const who = PROJECT_NAMES[key];
      const low = key;
      const profile = await getJson(`/api/profiles/${who}`);
      const hiscores = await getJson(`/api/profiles/${who}/hiscores`);
      const loot = await getJson(`/api/profiles/${who}/loot?events=100`);
      const bank = await getJson(`/api/profiles/${who}/bank`);
      const activities = await collectActivities(base, who);
      write(`profile-${low}`, profile);
      write(`hiscores-${low}`, hiscores);
      write(`loot-${low}`, loot);
      write(`bank-${low}`, bank);
      write(`activities-${low}`, activities);
      for (const range of ["24h", "7d", "30d", "all"]) {
        write(`xp-${low}-${range}`, await getJson(`/api/profiles/${who}/xp?range=${range}`));
      }
      for (const id of collectIconIds(profile, loot, bank, activities)) iconIds.add(id);
    }
    // Item icons used outside the collection-log atlas
    const iconDir = path.join(OUT, "api", "items", "icon");
    fs.mkdirSync(iconDir, { recursive: true });
    let icons = 0;
    for (const id of iconIds) {
      const r = await fetch(`${base}/api/items/icon/${id}.png`);
      if (r.ok) {
        fs.writeFileSync(path.join(iconDir, `${id}.png`), Buffer.from(await r.arrayBuffer()));
        icons++;
      }
    }
    // Plugin jar download inside the static snapshot
    fs.mkdirSync(path.join(OUT, "api", "plugin"), { recursive: true });
    fs.copyFileSync(JAR, path.join(OUT, "api", "plugin", "runesync.jar"));
    fs.writeFileSync(path.join(OUT, "api", "plugin", "runesync.jar.sha256"), setup.plugin.sha256 + "\n");

    // Copy the real website, rewriting root-relative paths to the Pages base path.
    const webSrc = path.join(ROOT, "web");
    const copied = [];
    copyTree(webSrc, OUT, (from, to) => {
      const ext = path.extname(from).toLowerCase();
      if (TEXT_EXT.has(ext)) {
        fs.writeFileSync(to, rewriteText(fs.readFileSync(from, "utf8")));
        if (ext === ".html") copied.push(to);
      } else {
        fs.copyFileSync(from, to);
      }
    });
    // Shim + base config injected into the app shell
    fs.writeFileSync(path.join(OUT, "static-shim.js"), SHIM);
    const indexFile = path.join(OUT, "index.html");
    let html = fs.readFileSync(indexFile, "utf8");
    html = html.split("<head>").join(`<head>\n  <script>window.__RUNESYNC_BASE__=${JSON.stringify(BASE)};</script>`);
    html = html.replace(/<script type="module" src="([^"]*\/js\/app\.js)"><\/script>/, `<script src="${BASE}/static-shim.js"></script>\n  <script type="module" src="$1"></script>`);
    if (!html.includes("static-shim.js")) throw new Error("could not inject the static shim into web/index.html");
    fs.writeFileSync(indexFile, html);
    fs.writeFileSync(path.join(OUT, "404.html"), html);
    // Deep-link entry points (GitHub Pages serves directory index.html files).
    for (const key of PROJECTS) {
      const who = PROJECT_NAMES[key];
      for (const sub of ["", "loot", "bank", "xp"]) {
        const dir = path.join(OUT, who, sub);
        fs.mkdirSync(dir, { recursive: true });
        fs.writeFileSync(path.join(dir, "index.html"), html);
      }
    }
    fs.writeFileSync(path.join(OUT, ".nojekyll"), "");
    console.log(`Built GitHub Pages site in ${OUT}`);
    console.log(`  base path: ${BASE}`);
    console.log(`  baked profiles: ${PROJECTS.map((k) => PROJECT_NAMES[k]).join(", ")} · icons: ${icons}/${iconIds.size} · jar: ${(jarBytes / 1048576).toFixed(1)} MB`);
  } catch (error) {
    if (serverErr) console.error(serverErr.slice(-1500));
    throw error;
  } finally {
    server.kill("SIGTERM");
    await new Promise((r) => setTimeout(r, 400));
    try {
      fs.rmSync(dataDir, { recursive: true, force: true });
    } catch {
      // ignore
    }
  }
}

main().catch((error) => {
  console.error(error.message || error);
  process.exit(1);
});
