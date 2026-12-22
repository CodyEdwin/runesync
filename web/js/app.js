// RuneProgress SPA bootstrap and router.

import * as api from "./api.js";
import { createDrawerController, createSideRail, openAboutModal } from "./components/shell.js";
import { loadAtlas, loadGameData, loadIcons } from "./game.js";
import { configureItemIcons } from "./item-icon.js";
import { installLinkHandler, onRouteChange, parseLocation } from "./router.js";
import { clear, h, icon } from "./ui.js";
import { renderFatal, renderNotFound } from "./views/error.js";
import { renderHome } from "./views/home.js";
import { renderProfile } from "./views/profile.js";
import { renderBankPage, renderLootPage, renderXpPage } from "./views/trackers.js";

const state = {
  game: null,
  icons: null,
  route: null,
  token: 0,
  profile: null,
  profiles: [],
  section: "home",
  booted: false,
};

let viewHost = null;
let rail = null;
let drawers = null;

const app = {
  gearPrefs: {},
  openDrawer(name, trigger = null) {
    if (drawers) drawers.toggle(name, trigger);
  },
  closeDrawer() {
    if (drawers) drawers.close();
  },
  reload() {
    return handleRoute(state.route || parseLocation());
  },
  getContext() {
    return {
      username: state.profile ? state.profile.username : null,
      section: state.section,
      profile: state.profile,
      game: state.game,
      icons: state.icons,
      profileCount: state.profiles.length,
    };
  },
};

function setTitle(parts) {
  document.title = parts.filter(Boolean).join(" · ") + " | RuneProgress";
}

function loadingView(label) {
  return h("div", { class: "route-loading", role: "status", "aria-live": "polite" }, h("span", { class: "spinner" }), h("span", { text: label }));
}

async function handleRoute(route) {
  const token = ++state.token;
  if (drawers) drawers.close({ restoreFocus: false });
  const view = viewHost;
  const showLoading = state.booted && view.childElementCount > 0 && !view.querySelector(".error-view");
  if (showLoading) {
    clear(view).append(loadingView(route.username ? "Loading profile data…" : "Loading dashboard…"));
  }
  state.route = route;
  state.section = route.section || route.name;

  try {
    if (route.name === "home") {
      const data = await api.getProfiles("");
      if (token !== state.token) return;
      state.profiles = data.profiles || [];
      const previewSummary = state.profiles.find((p) => p.username === "Demo") || state.profiles[0] || null;
      let previewProfile = null;
      if (previewSummary) {
        try {
          previewProfile = await api.getProfile(previewSummary.username);
        } catch {
          previewProfile = null;
        }
      }
      if (token !== state.token) return;
      state.profile = null;
      clear(view).append(renderHome({ profiles: state.profiles, previewProfile, game: state.game, icons: state.icons, app }));
      setTitle(["RuneProgress", "Local OSRS tracker"]);
      document.title = "RuneProgress · Local OSRS progress tracker";
    } else if (route.name === "profile") {
      let profile;
      try {
        profile = await api.getProfile(route.username);
      } catch (error) {
        if (error instanceof api.ApiError && error.status === 404) {
          const list = await api.getProfiles("").catch(() => ({ profiles: [] }));
          if (token !== state.token) return;
          state.profiles = list.profiles || [];
          state.profile = null;
          state.section = "not-found";
          clear(view).append(renderNotFound({ username: route.username, profiles: state.profiles }));
          setTitle(["Profile not found"]);
          return;
        }
        throw error;
      }
      if (token !== state.token) return;
      state.profile = profile;
      state.section = "profile";
      clear(view).append(renderProfile({ profile, game: state.game, icons: state.icons, params: route.params, app }));
      setTitle([profile.username]);
    } else if (route.name === "loot" || route.name === "bank" || route.name === "xp") {
      let profile;
      try {
        profile = await api.getProfile(route.username);
      } catch (error) {
        if (error instanceof api.ApiError && error.status === 404) {
          const list = await api.getProfiles("").catch(() => ({ profiles: [] }));
          if (token !== state.token) return;
          state.profiles = list.profiles || [];
          state.profile = null;
          state.section = "not-found";
          clear(view).append(renderNotFound({ username: route.username, profiles: state.profiles }));
          setTitle(["Profile not found"]);
          return;
        }
        throw error;
      }
      if (token !== state.token) return;
      state.profile = profile;
      state.section = route.name;
      if (route.name === "loot") {
        const selectedSource = route.params.get("source") || null;
        const data = await api.getLoot(profile.username, { source: selectedSource, events: 30 });
        if (token !== state.token) return;
        clear(view).append(renderLootPage({ profile, data, game: state.game, icons: state.icons, route, app }));
        setTitle([profile.username, "Loot Tracker"]);
      } else if (route.name === "bank") {
        const data = await api.getBank(profile.username);
        if (token !== state.token) return;
        clear(view).append(renderBankPage({ profile, data, game: state.game, icons: state.icons, route, app }));
        setTitle([profile.username, "Bank"]);
      } else {
        const range = ["24h", "7d", "30d", "all"].includes(route.params.get("range")) ? route.params.get("range") : "7d";
        const data = await api.getXp(profile.username, range);
        if (token !== state.token) return;
        clear(view).append(renderXpPage({ profile, data, game: state.game, icons: state.icons, route, app }));
        setTitle([profile.username, "XP Tracker"]);
      }
    } else {
      const list = await api.getProfiles("").catch(() => ({ profiles: [] }));
      if (token !== state.token) return;
      state.profiles = list.profiles || [];
      state.profile = null;
      state.section = "not-found";
      clear(view).append(renderNotFound({ username: null, profiles: state.profiles }));
      setTitle(["Page not found"]);
    }
    window.scrollTo({ top: 0, behavior: "instant" in window ? "instant" : "auto" });
  } catch (error) {
    if (token !== state.token) return;
    console.error("Route error", error);
    state.profile = null;
    clear(view).append(
      h(
        "div",
        { class: "error-view" },
        h(
          "div",
          { class: "error-card" },
          h("img", { src: "/assets/logo.svg", alt: "", width: 64, height: 64 }),
          h("div", { class: "drawer-eyebrow", text: "Something went wrong" }),
          h("h1", { text: "Could not load this page" }),
          h("p", { text: error && error.message ? error.message : "An unexpected error occurred." }),
          h(
            "div",
            { class: "error-actions" },
            h("a", { class: "btn btn-primary", href: "/", "data-link": true }, icon("arrowLeft", 15), "Back to dashboard"),
            h("button", { class: "btn", type: "button", onClick: () => window.location.reload() }, icon("refresh", 15), "Reload"),
          ),
        ),
      ),
    );
  }
}

// The plugin's panel links to /#setup ("Open Sync Setup"). Consume the fragment
// so the Sync Setup drawer opens and the same link keeps working afterwards.
function openSetupFromHash() {
  if (window.location.hash !== "#setup") return;
  window.history.replaceState(null, "", window.location.pathname + window.location.search);
  if (drawers && !drawers.isOpen("setup")) {
    drawers.open("setup", rail && rail.buttons ? rail.buttons.setup || null : null);
  }
}

function handleRailAction(name) {
  if (name === "about") openAboutModal(app);
  else if (drawers) drawers.toggle(name, rail.buttons[name] || null);
}

async function boot() {
  const root = document.getElementById("app");
  try {
    const [game, icons, atlas] = await Promise.all([loadGameData(), loadIcons(), loadAtlas()]);
    state.game = game;
    state.icons = icons;
    configureItemIcons(atlas);

    viewHost = h("div", { id: "main", class: "view-host", tabIndex: -1 });
    rail = createSideRail({ onAction: handleRailAction });
    drawers = createDrawerController({ getContext: app.getContext, rail });
    clear(root);
    root.append(viewHost, rail.element);
    installLinkHandler();
    onRouteChange((route) => {
      handleRoute(route);
    });
    state.booted = true;
    await handleRoute(parseLocation());
    openSetupFromHash();
    window.addEventListener("hashchange", openSetupFromHash);
  } catch (error) {
    console.error("Boot failed", error);
    clear(root).append(renderFatal(error));
  }
}

boot();
