// Persistent right-hand rail + slide-over drawers (Search, Hiscores,
// Activities, Sync Setup). The rail stays outside the routed view so drawers
// survive navigation and can be reopened.

import {
  getActivities,
  getHiscores,
  getProfiles,
  getSetup,
} from "../api.js";
import {
  ACTIVITY_FILTERS,
  accountTypeIcon,
  officialHiscoresUrl,
  skillIcon,
} from "../game.js";
import { itemIcon } from "../item-icon.js";
import { cleanParams } from "../router.js";
import {
  attachTooltip,
  clear,
  copyWithToast,
  debounce,
  h,
  icon,
  openModal,
  replace,
  tooltipBox,
} from "../ui.js";
import { formatCompact, formatDateTime, formatNumber, timeAgo } from "../xp.js";
import { ActivityRow } from "./recent.js";

// ----------------------------------------------------------------- side rail
export function createSideRail({ onAction }) {
  const avatar = h(
    "a",
    { class: "rail-avatar", href: "/runesync/", "data-link": true, "aria-label": "RuneSync home", title: "Home" },
    h("img", { src: "/runesync/assets/avatar.svg", alt: "", width: 46, height: 46 }),
  );
  const buttons = {};
  const makeBtn = (name, label, iconName, extraClass = "") => {
    const btn = h(
      "button",
      { class: `rail-btn ${extraClass}`.trim(), type: "button", "aria-label": label, "aria-pressed": "false", onClick: () => onAction(name) },
      iconName.endsWith(".png") ? h("img", { src: iconName, alt: "", width: 22, height: 22 }) : icon(iconName, 20),
    );
    attachTooltip(btn, () => tooltipBox({ title: label, note: noteFor(name) }));
    buttons[name] = btn;
    return btn;
  };
  const noteFor = (name) => {
    if (name === "search") return "Search your local profiles.";
    if (name === "hiscores") return "Local skill rankings and an official hiscores link.";
    if (name === "activities") return "Level-ups, quests, achievements, drops and collections.";
    if (name === "setup") return "Sync key, plugin download and recent syncs.";
    return "";
  };

  const spacer = h("div", { class: "rail-spacer" });
  const element = h(
    "nav",
    { class: "side-rail", "aria-label": "Quick actions" },
    avatar,
    makeBtn("search", "Search profiles", "search"),
    makeBtn("hiscores", "Hiscores", "/runesync/assets/icons/hiscores.png"),
    makeBtn("activities", "Activities", "pulse"),
    spacer,
    h("div", { class: "rail-divider", "aria-hidden": "true" }),
    makeBtn("setup", "Sync Setup", "settings"),
  );

  function setActive(name) {
    for (const [key, btn] of Object.entries(buttons)) {
      const isActive = key === name;
      btn.classList.toggle("is-active", isActive);
      btn.setAttribute("aria-pressed", isActive ? "true" : "false");
    }
  }

  return { element, setActive, buttons };
}

// -------------------------------------------------------------- drawer helpers
function drawerShell({ eyebrow, title, subtitle, onClose }) {
  const closeBtn = h("button", { class: "icon-btn drawer-close", type: "button", "aria-label": "Close panel", onClick: onClose }, icon("close", 16));
  const body = h("div", { class: "drawer-body" });
  const head = h(
    "header",
    { class: "drawer-head" },
    h("div", null, eyebrow ? h("div", { class: "drawer-eyebrow", text: eyebrow }) : null, h("h2", { class: "drawer-title", id: "drawer-title", text: title }), subtitle ? h("p", { class: "drawer-subtitle", text: subtitle }) : null),
    closeBtn,
  );
  const element = h("aside", { class: "drawer", role: "dialog", "aria-modal": "false", "aria-labelledby": "drawer-title" }, head, body);
  return { element, body, closeBtn };
}

function loadingBlock(text = "Loading…") {
  return h("div", { class: "drawer-empty" }, h("span", { class: "spinner", style: { display: "inline-block", verticalAlign: "middle", marginRight: "8px" } }), text);
}

function errorBlock(message, retry) {
  return h(
    "div",
    { class: "drawer-empty" },
    h("p", { text: message }),
    retry ? h("div", { style: { marginTop: "10px" } }, h("button", { class: "btn btn-sm", type: "button", text: "Try again", onClick: retry })) : null,
  );
}

function searchResultItem(profile, close) {
  const metaBits = [profile.accountType.name, `Total ${formatNumber(profile.totalLevel)}`, `Combat ${profile.combatLevel}`];
  if (profile.updatedAt) metaBits.push(`Updated ${timeAgo(profile.updatedAt)}`);
  const iconUrl = accountTypeIcon(profile.accountType.key, close.icons);
  return h(
    "a",
    {
      class: "search-result",
      href: `/${encodeURIComponent(profile.username)}`,
      "data-link": true,
      onClick: () => close(),
    },
    h("span", { class: "avatar-chip" }, h("img", { src: "/runesync/assets/avatar.svg", alt: "" })),
    h(
      "span",
      { class: "result-main" },
      h("span", { class: "result-name" }, iconUrl ? h("img", { class: "account-icon account-icon--sm", src: iconUrl, alt: "" }) : null, profile.username),
      h("span", { class: "result-meta", text: metaBits.join(" · ") }),
    ),
    h(
      "span",
      { class: "result-stats" },
      h("span", { class: "result-stat" }, "Lvl", h("strong", { text: String(profile.totalLevel) })),
      h("span", { class: "result-stat" }, "Bank", h("strong", { text: profile.bankValue ? formatCompact(profile.bankValue) : "—" })),
    ),
  );
}

// ---------------------------------------------------------------- drawer class
export function createDrawerController({ getContext, rail }) {
  let current = null; // {name, backdrop, drawer, returnFocus}
  let sequence = 0;

  function close({ restoreFocus = true } = {}) {
    if (!current) return;
    const { backdrop, drawer, returnFocus } = current;
    current = null;
    sequence += 1;
    backdrop.remove();
    drawer.remove();
    rail.setActive(null);
    if (restoreFocus && returnFocus && typeof returnFocus.focus === "function") {
      try {
        returnFocus.focus({ preventScroll: true });
      } catch {
        // ignore
      }
    }
  }

  function open(name, trigger = null) {
    if (current && current.name === name) {
      close();
      return;
    }
    const wasOpen = Boolean(current);
    const returnFocus = trigger || (current && current.returnFocus) || document.activeElement;
    if (current) close({ restoreFocus: false });
    const context = getContext();
    const closeFn = () => close();
    let drawerParts;
    if (name === "search") drawerParts = buildSearchDrawer(context, closeFn);
    else if (name === "hiscores") drawerParts = buildHiscoresDrawer(context, closeFn);
    else if (name === "activities") drawerParts = buildActivitiesDrawer(context, closeFn);
    else if (name === "setup") drawerParts = buildSetupDrawer(context, closeFn, wasOpen);
    else return;

    const backdrop = h("div", { class: "drawer-backdrop", onClick: () => close() });
    current = { name, backdrop, drawer: drawerParts.element, returnFocus };
    const overlay = document.getElementById("overlay-root") || document.body;
    overlay.append(backdrop, drawerParts.element);
    rail.setActive(name);
    // Focus the most useful control after the entry animation starts.
    setTimeout(() => {
      if (!current || current.drawer !== drawerParts.element) return;
      const focusTarget = drawerParts.focus || drawerParts.element.querySelector(".drawer-close");
      if (focusTarget) focusTarget.focus({ preventScroll: true });
    }, 30);
  }

  function toggle(name, trigger) {
    if (current && current.name === name) close();
    else open(name, trigger);
  }

  function onKeydown(event) {
    if (event.key === "Escape" && current) {
      const modalLayer = document.querySelector(".modal-layer");
      if (!modalLayer) {
        event.preventDefault();
        close();
      }
    }
  }
  document.addEventListener("keydown", onKeydown);

  return { open, close, toggle, isOpen: (name) => Boolean(current && current.name === name), getActive: () => (current ? current.name : null) };
}

// -------------------------------------------------------------- search drawer
function buildSearchDrawer(context, close) {
  const { icons } = context;
  const input = h("input", {
    class: "input",
    type: "search",
    placeholder: "Search local profiles…",
    "aria-label": "Search local profiles",
    autocomplete: "off",
    spellcheck: false,
  });
  const results = h("div", { class: "search-results" });
  const body = h(
    "div",
    null,
    h("div", { class: "search-field" }, icon("search", 16), input),
    results,
  );
  const { element } = drawerShell({
    eyebrow: "Profiles",
    title: "Search",
    subtitle: "Find any profile stored on this machine.",
    onClose: close,
  });
  element.querySelector(".drawer-body").append(body);

  let requestSeq = 0;
  async function load(query) {
    const mine = ++requestSeq;
    replace(results, loadingBlock("Searching local profiles…"));
    try {
      const data = await getProfiles(query.trim());
      if (mine !== requestSeq) return;
      const list = data.profiles || [];
      if (!list.length) {
        replace(results, h("div", { class: "drawer-empty", text: query.trim() ? `No local profiles match “${query.trim()}”.` : "No profiles have been synced yet. Open Sync Setup to connect the plugin." }));
        return;
      }
      const closeProxy = { icons };
      replace(
        results,
        h("div", { class: "section-label", text: query.trim() ? `${list.length} match${list.length === 1 ? "" : "es"}` : `All local profiles (${list.length})` }),
        list.map((profile) => searchResultItem(profile, Object.assign(() => close(), closeProxy))),
      );
    } catch (error) {
      if (mine !== requestSeq) return;
      replace(results, errorBlock(error.message || "Could not load profiles.", () => load(query)));
    }
  }
  const debounced = debounce((value) => load(value), 140);
  input.addEventListener("input", () => debounced(input.value));
  load("");
  return { element, focus: input };
}

// ------------------------------------------------------------- hiscores drawer
function buildHiscoresDrawer(context, close) {
  const { username, icons, profile } = context;
  const { element, body } = drawerShell({
    eyebrow: "Hiscores",
    title: username ? `${username}` : "Local hiscores",
    subtitle: username ? "Local rankings across profiles on this machine." : "Choose a profile to see its skill table.",
    onClose: close,
  });

  if (!username) {
    body.append(loadingBlock("Loading local leaderboard…"));
    getProfiles("")
      .then((data) => {
        const list = data.profiles || [];
        if (!list.length) {
          replace(body, h("div", { class: "drawer-empty", text: "No profiles yet. Sync one with the RuneLite plugin first." }));
          return;
        }
        replace(
          body,
          h("div", { class: "section-label", text: "Profiles by total level" }),
          h(
            "div",
            { class: "search-results" },
            list.map((entry, index) =>
              h(
                "a",
                { class: "search-result", href: `/${encodeURIComponent(entry.username)}/xp`, "data-link": true, onClick: () => close() },
                h("span", { class: "avatar-chip" }, h("img", { src: "/runesync/assets/avatar.svg", alt: "" })),
                h(
                  "span",
                  { class: "result-main" },
                  h("span", { class: "result-name", text: `#${index + 1} ${entry.username}` }),
                  h("span", { class: "result-meta", text: `Combat ${entry.combatLevel} · ${entry.accountType.name}` }),
                ),
                h("span", { class: "result-stats" }, h("span", { class: "result-stat" }, "Total", h("strong", { text: String(entry.totalLevel) }))),
              ),
            ),
          ),
        );
      })
      .catch((error) => replace(body, errorBlock(error.message || "Could not load leaderboard.")));
    return { element, focus: element.querySelector(".drawer-close") };
  }

  body.append(loadingBlock("Loading hiscores…"));
  getHiscores(username)
    .then((data) => {
      const head = h(
        "div",
        { class: "hiscore-head" },
        h("span", { class: "avatar-chip" }, h("img", { src: "/runesync/assets/avatar.svg", alt: "" })),
        h(
          "div",
          { class: "result-main" },
          h("div", { class: "hiscore-head-name", text: data.username }),
          h("div", { class: "hiscore-head-meta", text: `${data.accountType.name} · Rank #${data.overall.rank} of ${data.overall.of} locally · Total ${formatNumber(data.overall.totalLevel)}` }),
        ),
      );
      const row = (cls, iconNode, name, level, xp, rank) =>
        h("div", { class: `hiscore-row ${cls}`.trim() }, iconNode, h("span", { class: "hiscore-name", text: name }), h("span", { class: `hiscore-level${level === 99 ? " is-maxed" : ""}`.trim(), text: String(level) }), h("span", { class: "hiscore-xp", text: xp }), h("span", { class: "hiscore-rank" }, "rank ", h("strong", { text: `#${rank.rank}` }), ` /${rank.of}`));
      const table = h(
        "div",
        { class: "hiscore-table", role: "table", "aria-label": `${data.username} local hiscores` },
        h("div", { class: "hiscore-row is-head", role: "row" }, h("span"), h("span", { text: "Skill" }), h("span", { style: { textAlign: "right" }, text: "Lvl" }), h("span", { style: { textAlign: "right" }, text: "XP" }), h("span", { style: { textAlign: "right" }, text: "Rank" })),
        row("is-overall", h("img", { src: "/runesync/assets/icons/skills.png", alt: "" }), "Overall", data.overall.totalLevel, formatNumber(data.overall.totalXp), data.overall),
        data.skills.map((skill) =>
          row("", h("img", { src: skillIcon(skill.name, icons), alt: "" }), skill.name, skill.level, formatNumber(skill.xp), skill),
        ),
      );
      const officialUrl = officialHiscoresUrl(data.username, data.accountType);
      const foot = h(
        "div",
        { class: "hiscores-foot" },
        h("span", { text: "Ranks are computed locally." }),
        h("a", { class: "tt-wiki", href: officialUrl, target: "_blank", rel: "noopener noreferrer" }, "Official OSRS hiscores ↗"),
      );
      replace(body, head, table, foot);
    })
    .catch((error) => replace(body, errorBlock(error.message || "Could not load hiscores.", () => {})));
  return { element, focus: element.querySelector(".drawer-close") };
}

// ------------------------------------------------------------ activities drawer
function buildActivitiesDrawer(context, close) {
  const { username, game, icons } = context;
  const { element, body } = drawerShell({
    eyebrow: "Activity feed",
    title: username ? `${username} — Activities` : "Activities",
    subtitle: "Recent milestones, drops and collection log additions.",
    onClose: close,
  });
  if (!username) {
    replace(body, h("div", { class: "drawer-empty", text: "Open a profile to browse its activity feed. Every level-up, quest, diary tier, combat achievement, loot drop and collection item appears here." }));
    return { element, focus: element.querySelector(".drawer-close") };
  }

  const listEl = h("div", { class: "activity-list" });
  const moreWrap = h("div", { class: "drawer-load-more" });
  const filterBar = h("div", { class: "activity-filters", role: "group", "aria-label": "Filter activities" });
  const statusEl = h("div");
  body.append(filterBar, statusEl, listEl, moreWrap);

  let activeFilter = "";
  let cursor = null;
  let loading = false;
  let requestId = 0;

  function renderFilters() {
    replace(
      filterBar,
      ACTIVITY_FILTERS.map((filter) =>
        h("button", {
          class: `chip-btn${filter.value === activeFilter ? " is-active" : ""}`,
          type: "button",
          "aria-pressed": filter.value === activeFilter ? "true" : "false",
          text: filter.label,
          onClick: () => {
            activeFilter = filter.value;
            renderFilters();
            reload();
          },
        }),
      ),
    );
  }

  async function loadPage({ append = false } = {}) {
    if (loading) return;
    loading = true;
    const mine = ++requestId;
    if (!append) {
      cursor = null;
      replace(listEl);
      replace(moreWrap);
      replace(statusEl, loadingBlock("Loading activities…"));
    } else {
      replace(moreWrap, h("button", { class: "btn btn-sm", type: "button", disabled: true }, h("span", { class: "spinner" }), "Loading…"));
    }
    try {
      const types = activeFilter ? activeFilter.split(",") : [];
      const data = await getActivities(username, { limit: 15, cursor: append ? cursor : null, types });
      if (mine !== requestId) return;
      replace(statusEl);
      const rows = (data.activities || []).map((activity) => ActivityRow({ activity, game, icons })).filter(Boolean);
      if (!append) {
        if (!rows.length) {
          replace(listEl, h("div", { class: "drawer-empty", text: activeFilter ? "No activities match this filter yet." : "No activities tracked yet. Sync from RuneLite to start building the feed." }));
        } else listEl.append(...rows);
      } else {
        listEl.append(...rows);
      }
      cursor = data.nextCursor;
      replace(moreWrap);
      if (data.hasMore) {
        moreWrap.append(h("button", { class: "btn btn-sm", type: "button", text: "Load more activities", onClick: () => loadPage({ append: true }) }));
      }
    } catch (error) {
      if (mine !== requestId) return;
      if (!append) replace(statusEl, errorBlock(error.message || "Could not load activities.", reload));
      else replace(moreWrap, errorBlock(error.message || "Could not load more activities.", () => loadPage({ append: true })));
    } finally {
      if (mine === requestId) loading = false;
    }
  }

  function reload() {
    loading = false;
    requestId += 1;
    loadPage({ append: false });
  }

  renderFilters();
  loadPage();
  return { element, focus: element.querySelector(".drawer-close") };
}

// ---------------------------------------------------------------- setup drawer
function buildSetupDrawer(context, close, skipFocus = false) {
  const { element, body } = drawerShell({
    eyebrow: "RuneLite",
    title: "Sync Setup",
    subtitle: "Connect RuneLite to this local tracker and keep everything up to date.",
    onClose: close,
  });
  body.append(loadingBlock("Reading local setup…"));
  let keyVisible = false;
  let setupData = null;

  async function load() {
    try {
      setupData = await getSetup();
      renderSetup();
    } catch (error) {
      replace(body, errorBlock(error.message || "Could not read the local setup.", load));
    }
  }

  function copyField(value, label) {
    return h(
      "div",
      { class: "copy-row" },
      h("input", { class: "input", type: "text", readonly: true, value, "aria-label": label, onFocus: (event) => event.target.select() }),
      h("button", { class: "icon-btn", type: "button", "aria-label": `Copy ${label}`, title: `Copy ${label}`, onClick: () => copyWithToast(value, `${label} copied`) }, icon("copy", 15)),
    );
  }

  function renderSetup() {
    const s = setupData;
    clear(body);
    const online = true;
    const statusRow = h(
      "div",
      { class: "setup-status-row" },
      h("span", { class: "pill" }, h("i", { class: "dot" }), "Server online"),
      h("span", { class: `pill${s.plugin.available ? "" : " pill-warn"}` }, h("i", { class: "dot" }), s.plugin.available ? `Plugin v${s.plugin.version} ready` : "Plugin not built yet"),
      h("span", { class: "pill" }, h("i", { class: "dot" }), `v${s.version}`),
    );

    // Endpoint + key card
    const endpointField = copyField(`${s.syncUrl}`, "Endpoint URL");
    const keyRow = h("div", { class: "copy-row" });
    if (s.apiKey) {
      const keyInput = h("input", {
        class: "input key-input",
        type: "password",
        readonly: true,
        value: s.apiKey,
        "aria-label": "Sync key",
        autocomplete: "off",
        spellcheck: false,
        onFocus: (event) => event.target.select(),
      });
      const revealBtn = h(
        "button",
        {
          class: "icon-btn",
          type: "button",
          "aria-label": "Show or hide sync key",
          title: "Show / hide key",
          onClick: () => {
            keyVisible = !keyVisible;
            keyInput.type = keyVisible ? "text" : "password";
            revealIcon.replaceChildren(icon(keyVisible ? "eyeOff" : "eye", 15));
          },
        },
        icon("eye", 15),
      );
      const revealIcon = revealBtn;
      keyRow.append(keyInput, revealBtn, h("button", { class: "icon-btn", type: "button", "aria-label": "Copy sync key", title: "Copy key", onClick: () => copyWithToast(s.apiKey, "Sync key copied") }, icon("copy", 15)));
    } else {
      keyRow.append(h("div", { class: "setup-empty-note", text: `Sync key hidden for non-local clients (ends in ${s.apiKeyHint || "????"}). Read data/config.json on the machine running the server.` }));
    }

    const connectCard = h(
      "div",
      { class: "setup-card" },
      h("div", { class: "setup-card-head" }, h("div", { class: "setup-card-title", text: "1 · Plugin connection" }), h("span", { class: "pill", text: s.listen.loopbackOnly ? "Localhost only" : `LAN · ${s.listen.host}` })),
      h("div", { class: "field-label" }, "Endpoint URL", h("span", { class: "field-hint", style: { marginTop: "0" }, text: "RuneLite → Endpoint URL" })),
      endpointField,
      h("div", { class: "field-hint", text: "The RuneSync plugin serves this website from inside RuneLite — no separate server is needed. The endpoint above is for external tools posting to /api/sync." }),
      h("div", { class: "field-label", style: { marginTop: "12px" } }, "Sync key", h("span", { class: "field-hint", style: { marginTop: "0" }, text: "RuneLite → Sync key" })),
      keyRow,
      h("div", { class: "field-hint", text: "The RuneSync plugin syncs in-process and needs no key. This key authenticates external clients posting to /api/sync — keep it private; it is only shown to loopback clients." }),
    );

    // Plugin download card
    const pluginCard = h("div", { class: "setup-card" });
    pluginCard.append(h("div", { class: "setup-card-head" }, h("div", { class: "setup-card-title", text: "2 · RuneLite plugin" }), h("span", { class: "pill", text: `v${s.plugin.version}` })));
    if (s.plugin.available) {
      pluginCard.append(
        h(
          "div",
          { class: "copy-row" },
          h("a", { class: "btn btn-primary", href: "/runesync/api/plugin/runesync.jar", download: "runesync.jar" }, icon("download", 15), "Download runesync.jar"),
          h("button", { class: "btn", type: "button", onClick: () => copyWithToast(s.plugin.sha256 || "", "SHA-256 copied") }, icon("copy", 15), "Copy SHA-256"),
        ),
        h("p", { class: "field-hint", text: `SHA-256: ` }),
      );
      pluginCard.lastElementChild.append(h("span", { class: "setup-sha", text: s.plugin.sha256 || "unknown" }));
      pluginCard.append(h("p", { class: "field-hint", text: "The running plugin jar is served here. On RuneLite Mobile press Ctrl+Shift+U in game (or Update in the launcher) to download it into /sdcard/RuneLite/plugins, or copy it to ~/.runelite/plugins and restart RuneLite." }));
    } else {
      pluginCard.append(
        h("div", { class: "setup-empty-note", text: "The running plugin jar could not be located. Download it from the GitHub release or rebuild it with ./plugin/build.sh, then reopen this panel." }),
        h("pre", { class: "setup-code", text: "./plugin/build.sh\ncp plugin/build/runesync.jar ~/.runelite/plugins/" }),
      );
    }

    // Steps card
    const steps = h(
      "ol",
      { class: "setup-steps" },
      h("li", null, h("strong", { text: "Install the RuneSync plugin" }), " and enable it. RuneLite then serves this website itself at ", h("code", { text: "http://127.0.0.1:8765" }), " and syncs your profile automatically in the background."),
      h("li", null, h("strong", { text: "Open your bank once" }), " so the plugin can capture every item and value it. Bank value history starts from that snapshot."),
      h("li", null, h("strong", { text: "Loot is tracked automatically" }), " from RuneLite's Loot Tracker events. Existing Loot Tracker history is imported on first sync."),
      h("li", null, h("strong", { text: "Open your Collection Log" }), " once to capture items. Quests, diaries, combat achievements, skills and worn equipment sync on every update."),
    );

    // Recent syncs
    const logCard = h("div", { class: "setup-card" });
    logCard.append(h("div", { class: "setup-card-head" }, h("div", { class: "setup-card-title", text: "Recent syncs" }), h("span", { class: "field-hint", style: { marginTop: "0" }, text: `Server time ${formatDateTime(s.serverTime)}` })));
    const syncs = s.recentSyncs || [];
    if (!syncs.length) {
      logCard.append(h("div", { class: "drawer-empty", style: { padding: "16px 12px" }, text: "No plugin syncs yet. Once RuneLite connects, every sync appears here." }));
    } else {
      logCard.append(
        h(
          "div",
          { class: "sync-log" },
          syncs.map((entry) =>
            h(
              "div",
              { class: "sync-log-row" },
              h("span", { class: "who", text: `${entry.username} · ${entry.event_source || "sync"}` }),
              h("span", { class: `badge${entry.ok ? "" : " is-warn"}`, text: entry.ok ? "OK" : "Failed" }),
              h("span", { class: "meta", text: `${timeAgo(entry.synced_at)} · ${entry.activities_count} new activit${entry.activities_count === 1 ? "y" : "ies"} · ${entry.items_added} new item${entry.items_added === 1 ? "" : "s"}` }),
              h("span", { class: "meta", style: { textAlign: "right" }, text: entry.duration_ms ? `${entry.duration_ms} ms` : "" }),
            ),
          ),
        ),
      );
    }

    body.append(
      statusRow,
      h("div", { class: "drawer-section" }, connectCard),
      h("div", { class: "drawer-section" }, pluginCard),
      h("div", { class: "drawer-section" }, h("div", { class: "section-label", text: "3 · Checklist" }), steps),
      h("div", { class: "drawer-section" }, logCard),
      h("div", { class: "drawer-footnote", text: "All data stays in ~/.runelite/runesync on this machine. Prices refresh from the OSRS Wiki API when online and fall back to the bundled snapshot offline." }),
    );
    if (!skipFocus) {
      const first = element.querySelector(".drawer-close");
      if (first) first.focus({ preventScroll: true });
    }
  }

  load();
  return { element, focus: element.querySelector(".drawer-close") };
}

// ---------------------------------------------------------------- about modal
export function openAboutModal(app) {
  const profiles = app.getContext().profileCount;
  openModal({
    eyebrow: "Local-first OSRS tracker",
    title: "About RuneSync",
    content: h(
      "div",
      { class: "about-body" },
      h("p", { text: "RuneSync keeps a complete copy of your Old School RuneScape progress on this machine: skills, quests, achievement diaries, combat achievements, collection log, loot from every monster, bank contents and value, worn equipment and XP history." }),
      h("p", { text: "RuneSync runs inside RuneLite: the plugin embeds a Quarkus web server, this website and an embedded H2 database. Nothing is uploaded to a third-party server. GE prices refresh from the OSRS Wiki API when online and fall back to the bundled snapshot offline." }),
      h("p", { class: "c-muted", text: "Inspired by RuneProfile (runeprofile.com). Not affiliated with RuneProfile, RuneLite or Jagex Ltd. Old School RuneScape is a trademark of Jagex Ltd." }),
    ),
    actions: [{ label: "Close", variant: "primary", onClick: () => {} }],
  });
}
