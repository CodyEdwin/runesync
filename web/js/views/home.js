// Local home dashboard: hero, live profile preview, wealth stats, profile
// cards and quick links into the tracker pages.

import { getProfiles } from "../api.js";
import { accountTypeIcon, skillIcon } from "../game.js";
import { itemIcon } from "../item-icon.js";
import { hrefForProfile, navigate } from "../router.js";
import { attachTooltip, debounce, h, icon, replace, tooltipBox } from "../ui.js";
import { formatCompact, formatNumber, percent, timeAgo } from "../xp.js";

function sourceBadge(profile) {
  if (profile.username === "Demo") return { text: "Showcase data", cls: "" };
  if (profile.lastSyncAt) return { text: `Synced ${timeAgo(profile.lastSyncAt)}`, cls: " is-live" };
  if (profile.source === "seed") return { text: "Imported snapshot", cls: "" };
  return { text: "Local profile", cls: "" };
}

function renderSearchResult(entry, icons) {
  const typeIcon = accountTypeIcon(entry.accountType.key, icons);
  return h(
    "a",
    { class: "hero-result", href: hrefForProfile(entry.username), "data-link": true },
    h("span", { class: "avatar-chip", style: { width: "32px", height: "32px", borderRadius: "8px" } }, h("img", { src: "/assets/avatar.svg", alt: "" })),
    h(
      "span",
      { class: "result-main" },
      h("span", { class: "hero-result-name" }, typeIcon ? h("img", { class: "account-icon account-icon--sm", src: typeIcon, alt: "", style: { display: "inline-block", verticalAlign: "-2px", marginRight: "5px" } }) : null, entry.username),
      h("span", { class: "hero-result-meta", style: { display: "block" }, text: `${entry.accountType.name} · Combat ${entry.combatLevel} · ${entry.bankValue ? `${formatCompact(entry.bankValue)} gp bank` : "no bank synced"}` }),
    ),
    h(
      "span",
      { class: "result-stats" },
      h("span", { class: "result-stat" }, "Total", h("strong", { text: String(entry.totalLevel) })),
    ),
  );
}

function buildHeroPreview({ profile, game, icons }) {
  const topSkills = [...profile.skills].sort((a, b) => b.xp - a.xp).slice(0, 6);
  const s = profile.summary;
  const typeIcon = accountTypeIcon(profile.accountType.key, icons);
  const stats = [
    { label: "Total level", value: formatNumber(s.totalLevel), cls: "" },
    { label: "Combat", value: String(s.combatLevel), cls: "is-orange" },
    { label: "Quest points", value: String(s.questPoints), cls: "" },
  ];
  const skillNodes = topSkills.map((skill) =>
    h(
      "div",
      { class: "preview-skill", title: `${skill.name}: ${formatNumber(skill.xp)} XP` },
      h("img", { src: skillIcon(skill.name, icons), alt: "", width: 17, height: 17 }),
      h("b", { class: skill.level >= 99 ? "is-maxed" : "", text: String(skill.level) }),
    ),
  );
  const bars = [
    { label: "Quests", pct: percent(s.questsCompleted, s.questsTotal), text: `${s.questsCompleted}/${s.questsTotal}`, cls: "" },
    { label: "Collection Log", pct: percent(s.clogObtained, s.clogTotal), text: `${formatNumber(s.clogObtained)}/${formatNumber(s.clogTotal)}`, cls: "" },
    { label: "Combat Achievements", pct: percent(s.caTasksCompleted, s.caTasksTotal), text: `${s.caTasksCompleted}/${s.caTasksTotal}`, cls: "green" },
  ];
  const recentDrop = (profile.recentActivities || []).find((event) => event.type === "new_item_obtained") || null;
  const dropItemId = recentDrop ? Number(recentDrop.data.itemId) : null;
  const latestItem = dropItemId ? itemIcon(dropItemId, 24, { alt: game.clogItems[String(dropItemId)] || "Recent item" }) : null;

  return h(
    "div",
    { class: "hero-preview", "aria-label": "Profile preview" },
    h(
      "div",
      { class: "rs-panel preview-card" },
      h(
        "div",
        { class: "preview-head" },
        h("span", { class: "preview-avatar" }, h("img", { src: "/assets/avatar.svg", alt: "" })),
        h(
          "div",
          { class: "preview-head-main" },
          h("div", { class: "preview-name" }, typeIcon ? h("img", { src: typeIcon, alt: "" }) : null, profile.username),
          h("div", { class: "preview-sub", text: `${profile.accountType.name} · ${profile.lastSyncAt ? "Synced by RuneLite" : "Local snapshot"}` }),
        ),
        h("span", { class: "preview-live" }, h("i"), "LOCAL"),
      ),
      h("div", { class: "preview-stats" }, stats.map((stat) => h("div", { class: `preview-stat ${stat.cls}`.trim() }, h("span", { text: stat.label }), h("strong", { text: stat.value })))),
      h("div", { class: "preview-skills" }, skillNodes),
      h(
        "div",
        { class: "preview-bars" },
        bars.map((bar) =>
          h(
            "div",
            { class: "preview-bar-row" },
            h("span", { class: "p-label", text: bar.label }),
            h("span", { class: "p-track" }, h("span", { class: `p-fill ${bar.cls}`.trim(), style: { display: "block", width: `${bar.pct}%` } })),
            h("span", { class: "p-value", text: bar.text }),
          ),
        ),
      ),
    ),
    h(
      "div",
      { class: "preview-float preview-float--top" },
      h("span", { class: "preview-float-icon" }, latestItem || icon("sparkles", 18)),
      h("div", null, h("div", { class: "preview-float-title", text: "Collection log updated" }), h("div", { class: "preview-float-sub", text: "Items, quests and gear in one place" })),
    ),
    h(
      "div",
      { class: "preview-float preview-float--bottom" },
      h("span", { class: "preview-float-icon" }, icon("coins", 18)),
      h(
        "div",
        null,
        h("div", { class: "preview-float-title", text: s.bankValue ? `Bank worth ${formatCompact(s.bankValue)} gp` : "Bank & loot tracking" }),
        h("div", { class: "preview-float-sub", text: s.lootValue ? `${formatCompact(s.lootValue)} gp loot across ${s.lootSources} sources` : "Every drop and every bank item, valued automatically" }),
      ),
    ),
  );
}

function profileCard(summary, icons) {
  const badge = sourceBadge(summary);
  const typeIcon = accountTypeIcon(summary.accountType.key, icons);
  const qPct = percent(summary.questsCompleted, summary.questsTotal);
  const clogPct = percent(summary.clogObtained, summary.clogTotal);
  const caPct = percent(summary.caTasksCompleted, summary.caTasksTotal);
  return h(
    "a",
    { class: "profile-card", href: hrefForProfile(summary.username), "data-link": true, "aria-label": `Open ${summary.username}'s profile` },
    h(
      "div",
      { class: "profile-card-head" },
      h("span", { class: "avatar-chip" }, h("img", { src: "/assets/avatar.svg", alt: "" })),
      h(
        "div",
        { class: "result-main" },
        h("div", { class: "profile-card-name" }, typeIcon ? h("img", { src: typeIcon, alt: summary.accountType.name }) : null, summary.username),
        h("div", { class: "profile-card-meta", text: `${summary.accountType.name} · Updated ${timeAgo(summary.updatedAt)}` }),
      ),
      h("span", { class: `profile-card-badge${badge.cls}`, text: badge.text }),
    ),
    h(
      "div",
      { class: "profile-card-stats" },
      h("div", { class: "pc-stat" }, h("span", { text: "Total level" }), h("strong", { class: "is-yellow", text: formatNumber(summary.totalLevel) })),
      h("div", { class: "pc-stat" }, h("span", { text: "Combat" }), h("strong", { text: String(summary.combatLevel) })),
      h("div", { class: "pc-stat" }, h("span", { text: "Bank value" }), h("strong", { text: summary.bankValue ? `${formatCompact(summary.bankValue)} gp` : "—" })),
    ),
    h(
      "div",
      { class: "profile-card-bars" },
      h("div", { class: "pc-bar-row" }, h("span", { text: "Quests" }), h("span", { class: "pc-track" }, h("span", { class: "pc-fill", style: { display: "block", width: `${qPct}%` } })), h("span", { class: "pc-num", text: `${summary.questsCompleted}/${summary.questsTotal}` })),
      h("div", { class: "pc-bar-row" }, h("span", { text: "Collection Log" }), h("span", { class: "pc-track" }, h("span", { class: "pc-fill green", style: { display: "block", width: `${clogPct}%` } })), h("span", { class: "pc-num", text: `${summary.clogObtained}/${summary.clogTotal}` })),
      h("div", { class: "pc-bar-row" }, h("span", { text: "Combat Achievements" }), h("span", { class: "pc-track" }, h("span", { class: "pc-fill blue", style: { display: "block", width: `${caPct}%` } })), h("span", { class: "pc-num", text: `${summary.caPoints} pts` })),
    ),
    h(
      "div",
      { class: "profile-card-foot" },
      h("span", { text: summary.lootValue ? `${formatCompact(summary.lootValue)} gp loot · ${summary.lootKills} kills · ${summary.lootSources} sources` : "Loot tracker ready for your first drop" }),
      h("span", { class: "go" }, "Open profile", icon("arrowRight", 13)),
    ),
  );
}

export function renderHome({ profiles, previewProfile, game, icons, app }) {
  const totalXp = profiles.reduce((sum, p) => sum + p.totalXp, 0);
  const totalBank = profiles.reduce((sum, p) => sum + p.bankValue, 0);
  const totalLoot = profiles.reduce((sum, p) => sum + p.lootValue, 0);
  const topLevel = profiles.reduce((max, p) => Math.max(max, p.totalLevel), 0);
  const featured = profiles.find((p) => p.username === "Demo") || profiles[0] || null;
  const baker = profiles.find((p) => p.username.toLowerCase() === "bakerisbeter") || profiles[0] || null;
  const demo = profiles.find((p) => p.username === "Demo") || null;

  const primaryCta = baker
    ? { label: `Open ${baker.username}`, href: hrefForProfile(baker.username) }
    : profiles[0]
      ? { label: `Open ${profiles[0].username}`, href: hrefForProfile(profiles[0].username) }
      : { label: "Set up syncing", href: "#setup" };

  // --------------------------------------------------------------- hero search
  const searchInput = h("input", {
    type: "search",
    placeholder: "Search your local profiles…",
    "aria-label": "Search your local profiles",
    autocomplete: "off",
    spellcheck: false,
  });
  const searchResults = h("div", { class: "hero-search-results", role: "listbox", "aria-label": "Profile suggestions", hidden: true });
  let latestResults = [];
  let searchSeq = 0;
  async function runSearch(query) {
    const mine = ++searchSeq;
    if (!query.trim()) {
      latestResults = [];
      searchResults.hidden = true;
      replace(searchResults);
      return;
    }
    try {
      const data = await getProfiles(query.trim());
      if (mine !== searchSeq) return;
      latestResults = (data.profiles || []).slice(0, 5);
      if (!latestResults.length) {
        replace(searchResults, h("div", { class: "list-empty", style: { padding: "12px" }, text: ` No local profile matches “${query.trim()}”.` }));
      } else {
        replace(searchResults, latestResults.map((entry) => renderSearchResult(entry, icons)));
      }
      searchResults.hidden = false;
    } catch {
      if (mine === searchSeq) searchResults.hidden = true;
    }
  }
  const debouncedSearch = debounce((value) => runSearch(value), 140);
  searchInput.addEventListener("input", () => debouncedSearch(searchInput.value));
  searchInput.addEventListener("focus", () => {
    if (searchInput.value.trim()) debouncedSearch(searchInput.value);
  });
  searchInput.addEventListener("keydown", (event) => {
    if (event.key === "Escape") {
      searchResults.hidden = true;
      searchInput.blur();
    } else if (event.key === "Enter") {
      event.preventDefault();
      const value = searchInput.value.trim();
      if (!value) return;
      const exact = profiles.find((entry) => entry.username.toLowerCase() === value.toLowerCase());
      if (exact) {
        navigate(hrefForProfile(exact.username));
        return;
      }
      runSearch(value).then(() => {
        if (latestResults.length === 1) navigate(hrefForProfile(latestResults[0].username));
      });
    }
  });
  const searchBox = h(
    "form",
    {
      class: "hero-search-box",
      role: "search",
      onSubmit: (event) => {
        event.preventDefault();
        const exact = profiles.find((entry) => entry.username.toLowerCase() === searchInput.value.trim().toLowerCase());
        if (exact) navigate(hrefForProfile(exact.username));
        else if (latestResults.length === 1) navigate(hrefForProfile(latestResults[0].username));
        else searchInput.focus();
      },
    },
    icon("search", 18),
    searchInput,
    h("button", { class: "btn btn-primary btn-sm", type: "submit" }, "Search"),
  );
  const heroSearch = h("div", { class: "hero-search" }, searchBox, searchResults);

  const quick = h(
    "div",
    { class: "hero-quick" },
    h("span", { text: "Jump to:" }),
    profiles.slice(0, 4).map((entry) =>
      h(
        "button",
        { type: "button", onClick: () => navigate(hrefForProfile(entry.username)) },
        h("img", { src: "/assets/avatar.svg", alt: "" }),
        entry.username,
      ),
    ),
  );

  const primaryButton =
    primaryCta.href === "#setup"
      ? h("button", { class: "btn btn-primary", type: "button", onClick: (event) => app.openDrawer("setup", event.currentTarget) }, icon("settings", 16), primaryCta.label)
      : h("a", { class: "btn btn-primary", href: primaryCta.href, "data-link": true }, icon("shield", 16), primaryCta.label);
  const setupButton = h("button", { class: "btn", type: "button", onClick: (event) => app.openDrawer("setup", event.currentTarget) }, icon("settings", 16), "Sync Setup");

  const hero = h(
    "section",
    { class: "hero", "aria-labelledby": "hero-title" },
    h(
      "div",
      { class: "hero-copy" },
      h("span", { class: "hero-eyebrow" }, h("i", { class: "spark" }), "Local-first Old School RuneScape tracker"),
      h("h1", { id: "hero-title" }, "Every level. Every drop.", h("br"), h("span", { class: "grad" }, "Yours, locally.")),
      h(
        "p",
        { class: "hero-lead" },
        "A complete, private OSRS progress tracker that runs on your machine. ",
        h("strong", { text: "RuneLite syncs your skills, quests, collection log, bank, gear and every loot drop" }),
        " straight into this dashboard — no accounts, no cloud, no waiting.",
      ),
      heroSearch,
      quick,
      h("div", { class: "hero-actions" }, primaryButton, setupButton),
      h(
        "div",
        { class: "hero-trust" },
        h("span", null, icon("shield", 14), "Stays on this device"),
        h("span", null, icon("refresh", 14), "Syncs automatically"),
        h("span", null, icon("database", 14), "SQLite + offline prices"),
      ),
    ),
    previewProfile
      ? buildHeroPreview({ profile: previewProfile, game, icons })
      : h("div", { class: "hero-preview" }, h("div", { class: "rs-panel preview-card" }, h("div", { class: "list-empty", text: "No profiles yet" }))),
  );

  const stats = h(
    "section",
    { class: "home-stats", "aria-label": "Tracker totals" },
    h("div", { class: "home-stat" }, h("span", { class: "home-stat-icon" }, icon("users", 18)), h("div", null, h("strong", { text: String(profiles.length) }), h("span", { text: "Local profiles" }))),
    h("div", { class: "home-stat" }, h("span", { class: "home-stat-icon" }, icon("trophy", 18)), h("div", null, h("strong", { text: formatNumber(topLevel) }), h("span", { text: "Highest total level" }))),
    h("div", { class: "home-stat" }, h("span", { class: "home-stat-icon" }, icon("coins", 18)), h("div", null, h("strong", { text: totalBank ? `${formatCompact(totalBank)} gp` : "—" }), h("span", { text: "Bank value tracked" }))),
    h("div", { class: "home-stat" }, h("span", { class: "home-stat-icon" }, icon("sparkles", 18)), h("div", null, h("strong", { text: totalLoot ? `${formatCompact(totalLoot)} gp` : "—" }), h("span", { text: "Loot value tracked" }))),
  );

  const profileSection = h(
    "section",
    { class: "home-section", "aria-labelledby": "profiles-heading" },
    h(
      "div",
      { class: "home-section-head" },
      h("div", null, h("h2", { class: "home-section-title", id: "profiles-heading", text: "Profiles on this machine" }), h("p", { class: "home-section-sub", text: "Open a profile for the classic OSRS board, or jump straight into loot, bank and XP." })),
      h("button", { class: "btn btn-sm", type: "button", onClick: (event) => app.openDrawer("search", event.currentTarget) }, icon("search", 14), "Search profiles"),
    ),
    profiles.length
      ? h("div", { class: "profile-cards" }, profiles.map((summary) => profileCard(summary, icons)))
      : h("div", { class: "empty-profiles" }, "No profiles yet. Start the RuneLite plugin, or read the Sync Setup panel to connect it."),
  );

  const how = h(
    "section",
    { class: "home-section", id: "setup", "aria-labelledby": "how-heading" },
    h(
      "div",
      { class: "home-section-head" },
      h("div", null, h("h2", { class: "home-section-title", id: "how-heading", text: "The whole nine yards, wired into RuneLite" }), h("p", { class: "home-section-sub", text: "One local server and one plugin replace a pile of spreadsheets and screenshots." })),
    ),
    h(
      "div",
      { class: "how-grid" },
      h(
        "article",
        { class: "how-card" },
        h("span", { class: "how-num", text: "1" }),
        h("h3", { text: "Keep the server running" }),
        h("p", null, "Start it with ", h("code", { text: "./scripts/start.sh" }), ". The site listens on ", h("code", { text: "127.0.0.1:8765" }), " and stores everything in ", h("code", { text: "data/runeprogress.db" }), "."),
        h("div", { class: "how-action" }, h("button", { class: "btn btn-sm", type: "button", onClick: (event) => app.openDrawer("setup", event.currentTarget) }, icon("settings", 14), "Open Sync Setup")),
      ),
      h(
        "article",
        { class: "how-card" },
        h("span", { class: "how-num", text: "2" }),
        h("h3", { text: "Wear the plugin while you play" }),
        h("p", null, "Skills, quests, diaries, combat achievements, collection log and worn gear sync on login, after milestones and every 15 minutes. Existing RuneLite loot history is imported automatically."),
        h("div", { class: "how-action" }, h("button", { class: "btn btn-sm", type: "button", onClick: (event) => app.openDrawer("setup", event.currentTarget) }, icon("download", 14), "Get the plugin")),
      ),
      h(
        "article",
        { class: "how-card" },
        h("span", { class: "how-num", text: "3" }),
        h("h3", { text: "Watch everything add up" }),
        h("p", null, "Every loot drop is valued and grouped by monster. Opening your bank captures its contents and tracks value history. XP snapshots chart your gains over time."),
        h(
          "div",
          { class: "how-action", style: { display: "flex", flexWrap: "wrap", gap: "6px" } },
          demo
            ? [
                h("a", { class: "btn btn-sm", href: hrefForProfile(demo.username, "loot"), "data-link": true }, icon("coins", 14), "Demo loot"),
                h("a", { class: "btn btn-sm", href: hrefForProfile(demo.username, "bank"), "data-link": true }, icon("database", 14), "Demo bank"),
                h("a", { class: "btn btn-sm", href: hrefForProfile(demo.username, "xp"), "data-link": true }, icon("pulse", 14), "Demo XP"),
              ]
            : h("button", { class: "btn btn-sm", type: "button", onClick: (event) => app.openDrawer("setup", event.currentTarget) }, "Connect RuneLite"),
        ),
      ),
    ),
  );

  const footer = h(
    "footer",
    { class: "home-footer" },
    h("span", { class: "disclaimer" }, "RuneProgress is an independent local project inspired by RuneProfile. Not affiliated with RuneProfile, RuneLite or Jagex Ltd. Old School RuneScape is a trademark of Jagex Ltd."),
    h("span", null, h("a", { href: "https://runeprofile.com/Bakerisbeter", target: "_blank", rel: "noopener noreferrer" }, "Reference profile ↗")),
  );

  return h(
    "div",
    { class: "home-page" },
    h(
      "header",
      { class: "home-nav" },
      h("a", { class: "home-brand", href: "/", "data-link": true }, h("img", { src: "/assets/logo.svg", alt: "", width: 36, height: 36 }), h("span", { class: "home-brand-name", text: "RuneProgress" }), h("span", { class: "home-brand-tag", text: "Local" })),
      h(
        "div",
        { class: "home-nav-actions" },
        h("button", { class: "btn btn-sm btn-ghost", type: "button", onClick: (event) => app.openDrawer("search", event.currentTarget), "aria-label": "Search profiles" }, icon("search", 15), h("span", { class: "nav-label", text: "Search" })),
        h("button", { class: "btn btn-sm", type: "button", onClick: (event) => app.openDrawer("setup", event.currentTarget) }, icon("settings", 15), h("span", { class: "nav-label", text: "Sync Setup" })),
      ),
    ),
    h("main", { class: "home-main" }, hero, stats, profileSection, how),
    footer,
  );
}
