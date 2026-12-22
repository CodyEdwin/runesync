/* RuneSync static GitHub Pages shim: serves baked API data and applies the /runesync base path. */
(function () {
  var BASE = "/runesync";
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
  function sourceKey(name) { return String(name || "").trim().toLowerCase().replace(/\s+/g, " "); }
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
      var m = rel.match(/^\/profiles\/([^/]+)(?:\/(activities|hiscores|loot|bank|xp))?$/);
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
