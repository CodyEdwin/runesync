// Profile view: RuneProfile-style two-column board + working tabs, collection
// log / combat achievement panel, recent collections and activities.

import {
  computeCaProgress,
  findClogPage,
  getClogIndex,
  getClogRankIcon,
  tierIcon,
} from "../game.js";
import { setQuery } from "../router.js";
import { attachTooltip, h, icon, replace, tooltipBox } from "../ui.js";
import { formatNumber, percent } from "../xp.js";
import { CombatAchievementPanel } from "../components/ca-panel.js";
import { CombatAchievementsGrid } from "../components/combat-achievements.js";
import { CollectionLogPanel } from "../components/collection-log.js";
import { DiariesPanel } from "../components/diaries.js";
import { QuestsPanel } from "../components/quests.js";
import { RecentActivities, RecentCollections } from "../components/recent.js";
import { SkillsPanel } from "../components/skills.js";
import { CharacterCard } from "../components/character-card.js";
import { buildTopline } from "../components/tracker-nav.js";

const TABS = [
  { key: "skills", label: "Skills", icon: "/runesync/assets/icons/skills.png" },
  { key: "quests", label: "Quests", icon: "/runesync/assets/icons/quest.png" },
  { key: "diaries", label: "Achievement Diaries", icon: "/runesync/assets/icons/achievement-diaries.png" },
  { key: "cas", label: "Combat Achievements", icon: "/runesync/assets/icons/combat-achievements.png" },
];

const CA_DEFAULTS = {
  "ca-view": "tasks",
  "ca-monster": "all",
  "ca-type": "all",
  "ca-completed": "all",
};

export function renderProfile({ profile, game, icons, params, app }) {
  const tabKeys = TABS.map((tab) => tab.key);
  const rawTab = params.get("tab");
  const state = {
    tab: tabKeys.includes(rawTab) ? rawTab : "skills",
    page: params.get("page") || getClogIndex(game).allPages[0].name,
    caTier: Math.min(6, Math.max(0, Number.parseInt(params.get("ca-tier") || "0", 10) || 0)),
    ca: {
      "ca-view": params.get("ca-view") === "bosses" ? "bosses" : "tasks",
      "ca-monster": params.get("ca-monster") || "all",
      "ca-type": params.get("ca-type") || "all",
      "ca-completed": params.get("ca-completed") || "all",
    },
    lastNonCa: "skills",
  };
  if (state.tab !== "cas") state.lastNonCa = state.tab;
  if (!findClogPage(game, state.page)) state.page = getClogIndex(game).allPages[0].name;

  const progress = computeCaProgress(profile, game);

  function defaultParams() {
    return {
      tab: state.tab !== "skills" ? state.tab : "",
      page: state.page,
      "ca-tier": state.tab === "cas" && state.caTier ? state.caTier : "",
      ...(state.tab === "cas" ? state.ca : {}),
    };
  }

  function syncUrl() {
    const p = defaultParams();
    const out = {};
    if (p.tab) out.tab = p.tab;
    if (p.page && p.page !== getClogIndex(game).allPages[0].name) out.page = p.page;
    if (p["ca-tier"]) out["ca-tier"] = p["ca-tier"];
    if (state.tab === "cas") {
      for (const [key, value] of Object.entries(CA_DEFAULTS)) {
        if (state.ca[key] && state.ca[key] !== value) out[key] = state.ca[key];
      }
    }
    setQuery(out);
  }

  // ------------------------------------------------------------- tab buttons
  const tabBar = h("div", { class: "tab-icon-bar", role: "tablist", "aria-label": "Profile data tabs" });
  const tabButtons = {};
  for (const tab of TABS) {
    const btn = h(
      "button",
      {
        class: "tab-icon-btn",
        type: "button",
        role: "tab",
        id: `tab-${tab.key}`,
        "aria-controls": "profile-tab-panel",
        "aria-label": tab.label,
        "aria-selected": "false",
        tabIndex: -1,
        onClick: () => switchTab(tab.key),
        onKeydown: (event) => onTabKeydown(event, tab.key),
      },
      h("img", { src: tab.icon, alt: "", width: 28, height: 28, draggable: false }),
    );
    attachTooltip(btn, () => tooltipBox({ title: tab.label, note: `View ${tab.label.toLowerCase()} synced from RuneLite.` }));
    tabButtons[tab.key] = btn;
    tabBar.append(btn);
  }

  function onTabKeydown(event, key) {
    const index = tabKeys.indexOf(key);
    let nextIndex = null;
    if (event.key === "ArrowRight") nextIndex = (index + 1) % tabKeys.length;
    else if (event.key === "ArrowLeft") nextIndex = (index - 1 + tabKeys.length) % tabKeys.length;
    else if (event.key === "Home") nextIndex = 0;
    else if (event.key === "End") nextIndex = tabKeys.length - 1;
    if (nextIndex === null) return;
    event.preventDefault();
    const nextKey = tabKeys[nextIndex];
    switchTab(nextKey);
    tabButtons[nextKey].focus();
  }

  function updateTabStates() {
    for (const tab of TABS) {
      const btn = tabButtons[tab.key];
      const active = state.tab === tab.key;
      btn.classList.toggle("is-active", active);
      btn.setAttribute("aria-selected", active ? "true" : "false");
      btn.tabIndex = active ? 0 : -1;
    }
  }

  const tabPanel = h("div", { class: "tab-panels", id: "profile-tab-panel", role: "tabpanel", "aria-labelledby": `tab-${state.tab}` });

  function renderTabContent() {
    const activeTab = TABS.find((tab) => tab.key === state.tab) || TABS[0];
    tabPanel.setAttribute("aria-labelledby", `tab-${activeTab.key}`);
    let content;
    if (state.tab === "quests") content = QuestsPanel({ profile });
    else if (state.tab === "diaries") content = DiariesPanel({ profile, game });
    else if (state.tab === "cas")
      content = CombatAchievementsGrid({
        progress,
        icons,
        selectedTierId: state.caTier,
        onTierSelect: (tierId) => {
          state.caTier = tierId;
          syncUrl();
          renderTabContent();
          renderRight();
        },
      });
    else content = SkillsPanel({ profile, icons });
    const wrapped = h(
      "div",
      { class: "tab-panel", role: "tabpanel", "aria-label": activeTab.label },
      content,
    );
    replace(tabPanel, wrapped);
  }

  function switchTab(next) {
    if (next === state.tab) return;
    if (state.tab !== "cas") state.lastNonCa = state.tab;
    if (next === "cas") state.caTier = 0;
    state.tab = next;
    syncUrl();
    updateTabStates();
    renderTabContent();
    renderRight();
  }

  // -------------------------------------------------------------- right column
  const rightHost = h("div", { class: "right-host" });

  function openCaFromClog(caBoss) {
    if (state.tab !== "cas") state.lastNonCa = state.tab;
    state.tab = "cas";
    state.caTier = 0;
    state.ca = {
      "ca-view": "tasks",
      "ca-monster": caBoss && game.caBosses.includes(caBoss) ? caBoss : "all",
      "ca-type": "all",
      "ca-completed": "all",
    };
    syncUrl();
    updateTabStates();
    renderTabContent();
    renderRight();
  }

  function openClogFromCa() {
    const monster = state.ca["ca-monster"];
    const index = getClogIndex(game);
    let target = null;
    if (monster && monster !== "all") {
      target = index.allPages.find((page) => (game.clogToCaBoss[page.name] || page.name) === monster) || null;
    }
    if (!target) target = findClogPage(game, state.page) || index.allPages[0];
    state.tab = state.lastNonCa && state.lastNonCa !== "cas" ? state.lastNonCa : "skills";
    state.page = target.name;
    state.caTier = 0;
    state.ca = { ...CA_DEFAULTS };
    syncUrl();
    updateTabStates();
    renderTabContent();
    renderRight();
  }

  function renderRight() {
    if (state.tab === "cas") {
      const allDone = progress.completedCount >= progress.totalTasks && progress.totalTasks > 0;
      const topIcon = h("img", {
        class: "right-top-icon",
        src: tierIcon(progress.tierReached || 1, icons),
        alt: "",
        width: 30,
        height: 30,
      });
      const count = h("span", {
        class: `right-top-count${allDone ? " shimmer-text" : progress.completedCount === 0 ? " is-empty" : ""}`,
        text: `${progress.completedCount} / ${progress.totalTasks}`,
      });
      const link = h("button", { class: "right-top-link", type: "button", text: "View Clog →", onClick: openClogFromCa });
      const panel = CombatAchievementPanel({
        profile,
        game,
        icons,
        progress,
        selectedTierId: state.caTier,
        initial: state.ca,
        onPersist: (patch) => {
          Object.assign(state.ca, patch);
          syncUrl();
        },
        onTierChange: (tierId) => {
          state.caTier = tierId;
          syncUrl();
          renderTabContent();
          renderRight();
        },
        onViewClog: openClogFromCa,
      });
      const card = h("section", { class: "rs-panel right-card ca-card", "aria-label": "Combat achievements" }, topIcon, count, link, panel);
      replace(rightHost, card);
      return;
    }

    const clog = profile.collectionLog;
    const topIcon = h("img", {
      class: "right-top-icon",
      src: getClogRankIcon(clog.obtained, icons),
      alt: "",
      width: 30,
      height: 30,
    });
    const countClass = clog.obtained === 0 ? " is-empty" : clog.obtained >= clog.total ? " is-complete" : "";
    const count = h("span", { class: `right-top-count${countClass}`, text: `${clog.obtained} / ${clog.total}` });
    const caBossForPage = game.clogToCaBoss[state.page] || state.page;
    const link = h("button", { class: "right-top-link", type: "button", text: "View CAs →", onClick: () => openCaFromClog(caBossForPage) });
    const panel = CollectionLogPanel({
      profile,
      game,
      icons,
      initialPage: state.page,
      onPageChange: (pageName) => {
        state.page = pageName;
        syncUrl();
      },
      onViewCas: openCaFromClog,
    });
    const card = h("section", { class: "rs-panel right-card clog-card", "aria-label": "Collection log" }, topIcon, count, link, panel);
    replace(rightHost, card);
  }

  // ------------------------------------------------------------------ assemble
  const gearPrefs = app.gearPrefs || (app.gearPrefs = {});
  const character = CharacterCard({
    profile,
    icons,
    onToggleGear: (username, hasGear, ...rest) => {
      if (rest.length > 0) {
        gearPrefs[username] = Boolean(rest[0]);
        return Boolean(rest[0]);
      }
      return gearPrefs[username] ?? hasGear;
    },
  });

  const tabsCard = h(
    "section",
    { class: "rs-panel tabs-card", "aria-label": "Profile summary tabs" },
    tabBar,
    tabPanel,
  );

  const leftCol = h("div", { class: "profile-left" }, character, tabsCard);
  const rightCol = h(
    "div",
    { class: "profile-right" },
    rightHost,
    RecentCollections({ profile, game, icons }),
    RecentActivities({ profile, game, icons }),
  );
  const board = h("div", { class: "profile-board" }, leftCol, rightCol);

  updateTabStates();
  renderTabContent();
  renderRight();

  return h(
    "div",
    { class: "profile-page" },
    h("div", { class: "profile-inner" }, buildTopline({ username: profile.username, active: "profile", profile }), board),
  );
}
