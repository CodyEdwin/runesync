// Loot Tracker, Bank and XP Tracker views.

import { getLoot, refreshPrices } from "../api.js";
import { lineChart } from "../components/chart.js";
import { itemIcon } from "../item-icon.js";
import { buildTopline } from "../components/tracker-nav.js";
import { hrefForProfile, setQuery } from "../router.js";
import {
  attachTooltip,
  copyWithToast,
  h,
  icon,
  replace,
  toast,
  tooltipBox,
} from "../ui.js";
import {
  formatCompact,
  formatDate,
  formatDateTime,
  formatNumber,
  percent,
  timeAgo,
} from "../xp.js";

// ------------------------------------------------------------------- helpers
function gp(value) {
  return `${formatNumber(value)} gp`;
}

function gpCompact(value) {
  return `${formatCompact(Math.round(value || 0))} gp`;
}

function shortDate(value) {
  if (!value) return "—";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return "—";
  return date.toLocaleDateString("en-GB", { day: "numeric", month: "short", year: "numeric" });
}

function trackerShell(profile, active, ...content) {
  return h(
    "div",
    { class: "tracker-page" },
    h("div", { class: "tracker-inner" }, buildTopline({ username: profile.username, active, profile }), ...content),
  );
}

function pageHead({ eyebrow, title, subtitle, actions = null }) {
  return h(
    "header",
    { class: "tr-head" },
    h(
      "div",
      { class: "tr-head-copy" },
      h("div", { class: "tr-eyebrow", text: eyebrow }),
      h("h1", { class: "tr-title", text: title }),
      subtitle ? h("p", { class: "tr-sub", text: subtitle }) : null,
    ),
    actions ? h("div", { class: "tr-head-actions" }, actions) : null,
  );
}

function statCard({ iconName, label, value, sub, tone = "", iconText = null }) {
  return h(
    "div",
    { class: `tr-stat ${tone}`.trim() },
    h("span", { class: "tr-stat-icon" }, iconText ? h("span", { class: "tr-stat-text-icon", text: iconText }) : icon(iconName, 18)),
    h("div", { class: "tr-stat-main" }, h("span", { class: "tr-stat-label", text: label }), h("strong", { class: "tr-stat-value", text: value }), sub ? h("span", { class: "tr-stat-sub", text: sub }) : null),
  );
}

function priceNote(prices) {
  if (!prices) return null;
  const when = prices.updatedAt ? timeAgo(prices.updatedAt) : "unknown";
  return h(
    "p",
    { class: "tr-price-note", title: prices.source || "" },
    h("i", { class: `price-dot${prices.stale ? " is-stale" : ""}` }),
    `GE values from OSRS Wiki · updated ${when}${prices.stale ? " (cached snapshot)" : ""}`,
  );
}

function emptyState({ iconName = "coins", title, text, actions = [] }) {
  return h(
    "div",
    { class: "tr-empty rs-panel" },
    h("div", { class: "tr-empty-icon" }, icon(iconName, 34)),
    h("div", { class: "tr-eyebrow", text: "Nothing here yet" }),
    h("h2", { class: "tr-empty-title", text: title }),
    h("p", { class: "tr-empty-text", text }),
    actions.length ? h("div", { class: "tr-empty-actions" }, actions) : null,
  );
}

function sourceMonogram(name) {
  const words = String(name || "?").replace(/[^A-Za-z0-9 ]/g, "").split(/\s+/).filter(Boolean);
  if (!words.length) return "??";
  if (words.length === 1) return words[0].slice(0, 2).toUpperCase();
  return (words[0][0] + words[1][0]).toUpperCase();
}

function typeLabel(type) {
  if (type === "NPC") return "Monster";
  if (type === "EVENT") return "Event";
  if (type === "PICKPOCKET") return "Pickpocket";
  if (type === "PLAYER") return "Player";
  return "Other";
}

function typeClass(type) {
  return String(type || "unknown").toLowerCase();
}

function refreshButton(app, label = "Refresh") {
  return h(
    "button",
    {
      class: "btn btn-sm",
      type: "button",
      onClick: () => {
        app.reload();
      },
    },
    icon("refresh", 14),
    label,
  );
}

// ================================================================== LOOT PAGE
export function renderLootPage({ profile, data, game, icons, route, app }) {
  let current = data;
  let selectedKey = data.selected ? data.selected.key : null;
  let query = "";
  let typeFilter = "all";
  let sortBy = "value";
  let loadToken = 0;

  const head = pageHead({
    eyebrow: "Loot Tracker",
    title: "Every drop, accounted for.",
    subtitle: `Loot recorded live from RuneLite and imported from RuneLite's own Loot Tracker history for ${profile.username}.`,
    actions: refreshButton(app, "Refresh loot"),
  });

  if (!data.hasData) {
    return trackerShell(
      profile,
      "loot",
      head,
      emptyState({
        iconName: "coins",
        title: "No loot tracked yet",
        text: "Enable RuneLite's Loot Tracker plugin while playing. RuneProgress listens to every loot event, values each item with GE prices and imports the loot history RuneLite already stores — then this page fills up automatically.",
        actions: [
          h("a", { class: "btn btn-primary", href: hrefForProfile(profile.username), "data-link": true }, icon("shield", 15), "Back to profile"),
          h("button", { class: "btn", type: "button", onClick: (event) => app.openDrawer("setup", event.currentTarget) }, icon("settings", 15), "Open Sync Setup"),
          refreshButton(app),
        ],
      }),
    );
  }

  // Summary stats
  const totals = current.totals;
  const stats = h(
    "section",
    { class: "tr-stats", "aria-label": "Loot summary" },
    statCard({ iconName: "coins", label: "Total loot value", value: gpCompact(totals.value), sub: `${formatNumber(totals.value)} gp`, tone: "tr-stat-hero" }),
    statCard({ iconName: "sword", label: "Kills / events", value: formatNumber(totals.kills), sub: `${totals.sources} sources tracked` }),
    statCard({ iconName: "target", label: "Average per kill", value: gpCompact(totals.avgValue), sub: `${formatNumber(totals.avgValue)} gp` }),
    statCard({ iconName: "sparkles", label: "Live drops recorded", value: formatNumber(totals.liveEvents), sub: `${totals.uniqueItems} unique items` }),
  );

  // Source panel
  const searchInput = h("input", {
    class: "input tr-search",
    type: "search",
    placeholder: "Search monsters, bosses, events…",
    "aria-label": "Search loot sources",
    autocomplete: "off",
    spellcheck: false,
    onInput: () => {
      query = searchInput.value;
      renderSourceList();
    },
  });
  const typeChips = h(
    "div",
    { class: "tr-chips", role: "group", "aria-label": "Filter loot sources by type" },
    [
      ["all", "All"],
      ["NPC", "Monsters"],
      ["EVENT", "Events"],
      ["PICKPOCKET", "Pickpocket"],
      ["PLAYER", "Players"],
    ].map(([value, label]) =>
      h("button", {
        class: `chip-btn${typeFilter === value ? " is-active" : ""}`,
        type: "button",
        "aria-pressed": typeFilter === value ? "true" : "false",
        text: label,
        onClick: (event) => {
          typeFilter = value;
          for (const btn of typeChips.children) btn.classList.toggle("is-active", btn === event.currentTarget);
          for (const btn of typeChips.children) btn.setAttribute("aria-pressed", btn === event.currentTarget ? "true" : "false");
          renderSourceList();
        },
      }),
    ),
  );
  const sortSelect = h(
    "select",
    {
      class: "input select tr-sort",
      "aria-label": "Sort loot sources",
      onChange: () => {
        sortBy = sortSelect.value;
        renderSourceList();
      },
    },
    h("option", { value: "value", text: "Highest value" }),
    h("option", { value: "kills", text: "Most kills" }),
    h("option", { value: "name", text: "Name A–Z" }),
  );
  const sourceCount = h("span", { class: "tr-muted", text: "" });
  const sourceList = h("div", { class: "source-list", role: "listbox", "aria-label": "Loot sources" });
  const sourcePanel = h(
    "aside",
    { class: "tr-card source-panel", "aria-label": "Loot sources" },
    h("div", { class: "tr-card-head" }, h("h2", { class: "tr-card-title", text: "Sources" }), sourceCount),
    h("div", { class: "tr-search-row" }, h("span", { class: "tr-search-icon" }, icon("search", 15)), searchInput),
    h("div", { class: "tr-filter-row" }, typeChips, sortSelect),
    sourceList,
  );

  const detail = h("section", { class: "tr-card tr-detail", "aria-label": "Loot source detail", "aria-live": "polite" });

  function sortedSources() {
    const needle = query.trim().toLowerCase();
    return current.sources
      .filter((src) => (typeFilter === "all" || src.type === typeFilter) && (!needle || src.name.toLowerCase().includes(needle)))
      .sort((a, b) => {
        if (sortBy === "kills") return b.kills - a.kills || b.totalValue - a.totalValue;
        if (sortBy === "name") return a.name.localeCompare(b.name);
        return b.totalValue - a.totalValue || b.kills - a.kills;
      });
  }

  function renderSourceList() {
    const list = sortedSources();
    sourceCount.textContent = `${list.length} of ${current.sources.length}`;
    if (!list.length) {
      replace(sourceList, h("div", { class: "list-empty", text: "No loot sources match those filters." }));
      return;
    }
    const maxValue = Math.max(1, ...current.sources.map((src) => src.totalValue));
    replace(
      sourceList,
      list.map((src) => {
        const isActive = src.key === selectedKey;
        const metaBits = [`${formatNumber(src.kills)} kill${src.kills === 1 ? "" : "s"}`, typeLabel(src.type)];
        if (src.liveEvents) metaBits.push(`${src.liveEvents} live`);
        return h(
          "button",
          {
            class: `source-row${isActive ? " is-active" : ""}`,
            type: "button",
            role: "option",
            "aria-selected": isActive ? "true" : "false",
            "data-source": src.key,
            onClick: () => selectSource(src.key),
          },
          h("span", { class: `source-monogram type-${typeClass(src.type)}`, "aria-hidden": "true", text: sourceMonogram(src.name) }),
          h(
            "span",
            { class: "source-main" },
            h("span", { class: "source-name", text: src.name }),
            h("span", { class: "source-meta", text: metaBits.join(" · ") }),
            h("span", { class: "source-bar", "aria-hidden": "true" }, h("i", { class: "source-bar-fill", style: { width: `${Math.max(3, Math.round((src.totalValue / maxValue) * 100))}%` } })),
          ),
          h("span", { class: "source-right" }, h("strong", { text: gpCompact(src.totalValue) }), h("span", { text: `avg ${gpCompact(src.avgValue)}` })),
        );
      }),
    );
  }

  function eventNode(event) {
    return h(
      "article",
      { class: "loot-event" },
      h(
        "div",
        { class: "loot-event-top" },
        h("div", { class: "loot-event-when" }, h("strong", { text: timeAgo(event.createdAt) }), h("span", { text: formatDateTime(event.createdAt) })),
        h("div", { class: "loot-event-value" }, gpCompact(event.value), event.amount > 1 ? h("span", { class: "tr-mini-pill", text: `×${event.amount} kills` }) : null),
      ),
      h(
        "div",
        { class: "loot-event-items" },
        event.items.map((item) =>
          h(
            "span",
            { class: "loot-chip", title: `${item.name} — ${gp(item.unitValue)} each` },
            itemIcon(item.id, 24, { alt: item.name }),
            h("span", { class: "loot-chip-qty", text: `×${formatCompact(item.quantity)}` }),
            h("span", { class: "loot-chip-name", text: item.name }),
          ),
        ),
      ),
    );
  }

  function renderDetail() {
    const sel = current.selected;
    if (!sel) {
      replace(detail, h("div", { class: "tr-detail-empty", text: "Select a source to inspect its drops." }));
      return;
    }
    const itemRows = sel.items.map((item) => {
      const share = sel.totalValue > 0 ? Math.round((item.value / sel.totalValue) * 1000) / 10 : 0;
      return h(
        "tr",
        null,
        h("td", null, h("span", { class: "tr-item-cell" }, itemIcon(item.id, 28, { alt: item.name }), h("span", { class: "tr-item-name", text: item.name }))),
        h("td", { class: "tr-num", text: formatNumber(item.quantity) }),
        h("td", { class: "tr-num tr-hide-sm", text: item.priceKnown ? gp(item.unitValue) : "—" }),
        h("td", { class: "tr-num tr-strong", text: item.priceKnown ? gp(item.value) : "No GE value" }),
        h("td", { class: "tr-share-cell tr-hide-sm" }, h("span", { class: "tr-share-bar" }, h("i", { style: { width: `${Math.max(2, share)}%` } })), h("span", { class: "tr-share-num", text: `${share}%` })),
      );
    });
    const headerBits = [
      h("span", { class: `tr-badge type-${typeClass(sel.type)}`, text: typeLabel(sel.type) }),
      sel.historyIncluded ? h("span", { class: "tr-badge is-history", text: "RuneLite history included" }) : null,
      h("span", { class: "tr-badge", text: `${formatNumber(sel.liveEvents)} live drop${sel.liveEvents === 1 ? "" : "s"} recorded` }),
    ];
    const metaStats = [
      ["Kills", formatNumber(sel.kills)],
      ["Total value", gpCompact(sel.totalValue)],
      ["Average / kill", gpCompact(sel.avgValue)],
      ["Unique items", formatNumber(sel.uniqueItems)],
      ["First seen", shortDate(sel.firstAt)],
      ["Last loot", sel.lastAt ? shortDate(sel.lastAt) : "—"],
    ];

    replace(
      detail,
      h(
        "div",
        { class: "tr-detail-head" },
        h("span", { class: `source-emblem type-${typeClass(sel.type)}`, "aria-hidden": "true", text: sourceMonogram(sel.name) }),
        h("div", { class: "tr-detail-title" }, h("h2", { text: sel.name }), h("div", { class: "tr-pill-row" }, headerBits)),
        h("div", { class: "tr-detail-total" }, h("span", { text: "Total loot value" }), h("strong", { text: gp(sel.totalValue) })),
      ),
      h("div", { class: "tr-mini-stats" }, metaStats.map(([label, value]) => h("div", { class: "tr-mini-stat" }, h("span", { text: label }), h("strong", { text: value })))),
      h("div", { class: "tr-section-head" }, h("h3", { class: "tr-subhead", text: "Item breakdown" }), h("span", { class: "tr-muted", text: `${sel.items.length} items · ${formatNumber(sel.itemQuantity)} total` })),
      h(
        "div",
        { class: "tr-table-wrap" },
        h(
          "table",
          { class: "tr-table" },
          h("thead", null, h("tr", null, h("th", { text: "Item" }), h("th", { class: "tr-num", text: "Qty" }), h("th", { class: "tr-num tr-hide-sm", text: "Unit value" }), h("th", { class: "tr-num", text: "Total value" }), h("th", { class: "tr-hide-sm", text: "Share" }))),
          h("tbody", null, itemRows),
        ),
      ),
      h(
        "div",
        { class: "tr-section-head" },
        h("h3", { class: "tr-subhead", text: "Recent drops" }),
        h("span", { class: "tr-muted", text: sel.eventCount ? `${sel.events.length} of ${sel.eventCount} live drops` : "No individual drops recorded yet" }),
      ),
      sel.events.length
        ? h("div", { class: "loot-events" }, sel.events.map(eventNode), sel.hasMoreEvents ? h("p", { class: "tr-muted tr-footnote", text: "Showing the latest 30 live drops. Older drops from RuneLite history are included in the totals above." }) : null)
        : h(
            "div",
            { class: "tr-inline-empty" },
            icon("info", 15),
            h("span", {
              text: sel.historyIncluded
                ? "This source comes from RuneLite's aggregated Loot Tracker history. Keep playing or open RuneLite's Loot Tracker to record individual drops here live."
                : "No individual drop events recorded for this source yet.",
            }),
          ),
    );
    detail.scrollTop = 0;
  }

  async function selectSource(key) {
    if (key === selectedKey) return;
    selectedKey = key;
    renderSourceList();
    const token = ++loadToken;
    replace(detail, h("div", { class: "tr-detail-empty" }, h("span", { class: "spinner", style: { display: "inline-block", verticalAlign: "middle", marginRight: "8px" } }), "Loading drops…"));
    try {
      const updated = await getLoot(profile.username, { source: key, events: 30 });
      if (token !== loadToken) return;
      current = updated;
      selectedKey = updated.selected ? updated.selected.key : key;
      const isDefault = updated.sources.length > 0 && updated.selected && updated.selected.key === updated.sources[0].key;
      setQuery(isDefault ? {} : { source: selectedKey });
      renderSourceList();
      renderDetail();
    } catch (error) {
      if (token !== loadToken) return;
      replace(detail, h("div", { class: "tr-inline-empty is-error" }, icon("info", 15), h("span", { text: error.message || "Could not load this source." })));
    }
  }

  renderSourceList();
  renderDetail();

  return trackerShell(
    profile,
    "loot",
    head,
    stats,
    h("div", { class: "loot-layout" }, sourcePanel, detail),
    priceNote(current.prices),
  );
}

// ================================================================== BANK PAGE
export function renderBankPage({ profile, data, game, icons, route, app }) {
  const head = pageHead({
    eyebrow: "Bank",
    title: "Everything you own, valued.",
    subtitle: `Bank contents captured from RuneLite for ${profile.username}${data.exists && data.updatedAt ? ` · last snapshot ${timeAgo(data.updatedAt)}` : ""}.`,
    actions: h(
      "button",
      {
        class: "btn btn-sm",
        type: "button",
        onClick: async (event) => {
          const btn = event.currentTarget;
          btn.disabled = true;
          btn.replaceChildren(h("span", { class: "spinner" }), "Refreshing prices…");
          try {
            const result = await refreshPrices();
            toast(result.refreshed ? "GE prices refreshed" : "Prices are already up to date", result.refreshed ? "success" : "info");
          } catch (error) {
            toast(error.message || "Could not refresh prices", "error");
          }
          app.reload();
        },
      },
      icon("refresh", 14),
      "Refresh prices",
    ),
  });

  if (!data.exists) {
    return trackerShell(
      profile,
      "bank",
      head,
      emptyState({
        iconName: "database",
        title: "No bank snapshot yet",
        text: "Open your bank in-game once while RuneLite is running with the RuneProgress plugin enabled. It captures every item and stack, values the bank with GE prices, and starts tracking value history whenever your bank changes.",
        actions: [
          h("a", { class: "btn btn-primary", href: hrefForProfile(profile.username), "data-link": true }, icon("shield", 15), "Back to profile"),
          h("button", { class: "btn", type: "button", onClick: (event) => app.openDrawer("setup", event.currentTarget) }, icon("settings", 15), "Open Sync Setup"),
          refreshButton(app),
        ],
      }),
    );
  }

  const totals = data.totals;
  const stats = h(
    "section",
    { class: "tr-stats", "aria-label": "Bank summary" },
    statCard({ iconName: "coins", label: "Bank value", value: gpCompact(totals.value), sub: `${formatNumber(totals.value)} gp`, tone: "tr-stat-hero" }),
    statCard({ iconName: "sparkles", label: "High alch value", value: gpCompact(totals.alch), sub: `${formatNumber(totals.alch)} gp` }),
    statCard({ iconName: "grid", label: "Unique items", value: formatNumber(totals.uniqueItems), sub: `${totals.slots} bank slots in use` }),
    statCard({ iconName: "database", label: "Total quantity", value: formatCompact(totals.items), sub: `${formatNumber(totals.items)} items incl. stacks` }),
  );

  // Bank grid state + DOM
  let query = "";
  let sortBy = "value_desc";
  let visible = 96;
  const bankItems = data.items || [];
  const searchInput = h("input", {
    class: "input tr-search",
    type: "search",
    placeholder: "Search your bank…",
    "aria-label": "Search bank items",
    autocomplete: "off",
    spellcheck: false,
  });
  const sortSelect = h(
    "select",
    { class: "input select tr-sort", "aria-label": "Sort bank items" },
    h("option", { value: "value_desc", text: "Value: high to low" }),
    h("option", { value: "alch_desc", text: "High alch: high to low" }),
    h("option", { value: "quantity_desc", text: "Quantity: high to low" }),
    h("option", { value: "unit_desc", text: "Unit price: high to low" }),
    h("option", { value: "name_asc", text: "Name A–Z" }),
  );
  const countLabel = h("span", { class: "tr-muted" });
  const grid = h("div", { class: "bank-grid" });
  const moreWrap = h("div", { class: "bank-more" });

  function filteredSorted() {
    const needle = query.trim().toLowerCase();
    const list = bankItems.filter((item) => !needle || item.name.toLowerCase().includes(needle) || String(item.id).includes(needle));
    const sorters = {
      value_desc: (a, b) => b.value - a.value || a.name.localeCompare(b.name),
      alch_desc: (a, b) => b.alchTotal - a.alchTotal || b.value - a.value,
      quantity_desc: (a, b) => b.quantity - a.quantity || b.value - a.value,
      unit_desc: (a, b) => b.unitValue - a.unitValue || b.value - a.value,
      name_asc: (a, b) => a.name.localeCompare(b.name),
    };
    return list.sort(sorters[sortBy] || sorters.value_desc);
  }

  function bankCard(item) {
    const card = h(
      "article",
      { class: "bank-item", tabIndex: 0, "data-item-id": item.id, "aria-label": `${item.name}, quantity ${item.quantity}, value ${gp(item.value)}` },
      h("span", { class: "bank-item-icon" }, itemIcon(item.id, 38, { alt: item.name })),
      h(
        "span",
        { class: "bank-item-main" },
        h("span", { class: "bank-item-name", text: item.name }),
        h("span", { class: "bank-item-meta" }, h("span", { class: "bank-item-qty", text: `×${formatCompact(item.quantity)}` }), h("span", { class: item.priceKnown ? "" : "c-muted", text: item.priceKnown ? gpCompact(item.value) : "No GE value" })),
        h("span", { class: "bank-item-sub", text: item.unitValue ? `${gpCompact(item.unitValue)} each` : "—" }),
      ),
    );
    attachTooltip(card, () =>
      tooltipBox({
        title: item.name,
        rows: [
          ["Quantity", formatNumber(item.quantity)],
          ["Unit value", item.priceKnown ? gp(item.unitValue) : "Not traded on GE"],
          ["Total value", item.priceKnown ? gp(item.value) : "—"],
          ["High alch each", item.alchValue ? gp(item.alchValue) : "—"],
          ["High alch total", item.alchTotal ? gp(item.alchTotal) : "—"],
        ],
        note: item.priceKnown ? "GE value from OSRS Wiki prices." : "This item has no GE price; alch value may still apply.",
      }),
    );
    return card;
  }

  function renderGrid() {
    const list = filteredSorted();
    countLabel.textContent = `Showing ${Math.min(visible, list.length)} of ${list.length} item${list.length === 1 ? "" : "s"}`;
    if (!list.length) {
      replace(grid, h("div", { class: "tr-inline-empty" }, icon("search", 15), h("span", { text: `No bank items match “${query.trim()}”.` })));
      replace(moreWrap);
      return;
    }
    replace(grid, list.slice(0, visible).map(bankCard));
    replace(moreWrap);
    if (list.length > visible) {
      moreWrap.append(
        h(
          "button",
          {
            class: "btn btn-sm",
            type: "button",
            onClick: () => {
              visible += 120;
              renderGrid();
            },
          },
          `Show ${Math.min(120, list.length - visible)} more items`,
        ),
      );
    }
  }
  searchInput.addEventListener("input", () => {
    query = searchInput.value;
    visible = 96;
    renderGrid();
  });
  sortSelect.addEventListener("change", () => {
    sortBy = sortSelect.value;
    visible = 96;
    renderGrid();
  });

  const bankCardEl = h(
    "section",
    { class: "tr-card bank-card", "aria-label": "Bank contents" },
    h("div", { class: "tr-card-head" }, h("h2", { class: "tr-card-title", text: "Bank contents" }), countLabel),
    h("div", { class: "tr-toolbar" }, h("div", { class: "tr-search-row tr-grow" }, h("span", { class: "tr-search-icon" }, icon("search", 15)), searchInput), sortSelect),
    grid,
    moreWrap,
  );

  // History chart
  const historyPoints = (data.history || []).map((point) => ({ at: point.capturedAt, value: point.totalValue }));
  if (!historyPoints.length || historyPoints[historyPoints.length - 1].value !== totals.value) {
    historyPoints.push({ at: data.updatedAt || new Date().toISOString(), value: totals.value });
  }
  const historyValues = historyPoints.map((point) => point.value);
  const historyHigh = Math.max(...historyValues);
  const historyLow = Math.min(...historyValues);
  const historyCard = h(
    "section",
    { class: "tr-card tr-side-card", "aria-label": "Bank value history" },
    h("div", { class: "tr-card-head" }, h("h2", { class: "tr-card-title", text: "Bank value history" }), h("span", { class: "tr-muted", text: `${data.history.length} snapshot${data.history.length === 1 ? "" : "s"}` })),
    h("div", { class: "tr-chart" }, lineChart(historyPoints, { id: "bank-history", width: 360, height: 176, valueKey: "value", valueFormatter: gpCompact, ariaLabel: "Bank value over time" })),
    h(
      "div",
      { class: "tr-mini-stats tr-mini-stats--tight" },
      h("div", { class: "tr-mini-stat" }, h("span", { text: "All-time high" }), h("strong", { text: gpCompact(historyHigh) })),
      h("div", { class: "tr-mini-stat" }, h("span", { text: "Lowest point" }), h("strong", { text: gpCompact(historyLow) })),
    ),
    data.history.length < 2 ? h("p", { class: "tr-muted tr-footnote", text: "Value history grows each time your bank changes and RuneLite syncs." }) : null,
  );

  // Top holdings
  const maxHolding = Math.max(1, ...(data.topHoldings || []).map((holding) => holding.value));
  const holdingsCard = h(
    "section",
    { class: "tr-card tr-side-card", "aria-label": "Top bank holdings" },
    h("div", { class: "tr-card-head" }, h("h2", { class: "tr-card-title", text: "Top holdings" }), h("span", { class: "tr-muted", text: "by GE value" })),
    h(
      "div",
      { class: "holdings-list" },
      (data.topHoldings || []).map((holding) =>
        h(
          "div",
          { class: "holding-row" },
          itemIcon(holding.id, 28, { alt: holding.name }),
          h(
            "div",
            { class: "holding-main" },
            h("div", { class: "holding-top" }, h("span", { class: "holding-name", text: holding.name }), h("span", { class: "holding-value", text: gpCompact(holding.value) })),
            h("div", { class: "holding-bar" }, h("i", { style: { width: `${Math.max(3, Math.round((holding.value / maxHolding) * 100))}%` } })),
            h("div", { class: "holding-meta", text: `×${formatCompact(holding.quantity)} · ${holding.share}% of bank` }),
          ),
        ),
      ),
    ),
  );

  renderGrid();

  return trackerShell(
    profile,
    "bank",
    head,
    stats,
    h("div", { class: "bank-layout" }, bankCardEl, h("aside", { class: "bank-side" }, historyCard, holdingsCard)),
    priceNote(data.prices),
  );
}

// =================================================================== XP PAGE
const XP_RANGES = [
  { key: "24h", label: "24 hours" },
  { key: "7d", label: "7 days" },
  { key: "30d", label: "30 days" },
  { key: "all", label: "All time" },
];

export function renderXpPage({ profile, data, game, icons, route, app }) {
  const activeRange = data.range || "7d";
  const rangeTabs = h(
    "nav",
    { class: "range-tabs", "aria-label": "XP time range" },
    XP_RANGES.map((range) => {
      const href = hrefForProfile(profile.username, "xp", range.key === "7d" ? null : { range: range.key });
      return h("a", {
        class: `range-tab${range.key === activeRange ? " is-active" : ""}`,
        href,
        "data-link": true,
        "aria-current": range.key === activeRange ? "page" : null,
        text: range.label,
      });
    }),
  );

  const head = pageHead({
    eyebrow: "XP Tracker",
    title: data.hasHistory ? "Gains, charted over time." : "XP tracking starts at your next sync.",
    subtitle: data.hasHistory
      ? `${profile.username} · ${formatNumber(data.gains.totalXp)} XP gained since ${formatDate(data.effectiveSince)} across ${data.snapshotCount} sync snapshot${data.snapshotCount === 1 ? "" : "s"}.`
      : `${profile.username} · XP snapshots are recorded automatically each time RuneLite syncs your profile.`,
    actions: rangeTabs,
  });

  const stats = data.hasHistory
    ? h(
        "section",
        { class: "tr-stats tr-stats--4", "aria-label": "XP summary" },
        statCard({ iconName: "sparkles", label: "XP gained", value: formatCompact(data.gains.totalXp), sub: `${formatNumber(data.gains.totalXp)} XP`, tone: "tr-stat-hero" }),
        statCard({ iconName: "pulse", label: "XP per day", value: formatCompact(data.gains.perDay), sub: `${formatNumber(data.gains.perHour)} XP / hour avg` }),
        statCard({ iconName: "trophy", label: "Levels gained", value: `+${formatNumber(data.gains.totalLevels)}`, sub: `total level now ${formatNumber(data.current.totalLevel)}` }),
        statCard({
          iconName: "target",
          label: "Top skill",
          value: data.gains.topSkill || "—",
          sub: data.gains.topSkill ? `+${formatNumber((data.skills.find((s) => s.name === data.gains.topSkill) || {}).gainedXp || 0)} XP` : "No XP gained in this range",
        }),
      )
    : h(
        "section",
        { class: "tr-stats tr-stats--4", "aria-label": "XP summary" },
        statCard({ iconName: "sparkles", label: "Total XP", value: formatCompact(data.current.totalXp), sub: `${formatNumber(data.current.totalXp)} XP`, tone: "tr-stat-hero" }),
        statCard({ iconName: "trophy", label: "Total level", value: formatNumber(data.current.totalLevel), sub: `combat ${profile.summary.combatLevel}` }),
        statCard({ iconName: "clock", label: "Snapshots", value: String(data.snapshotCount), sub: data.snapshotCount ? "baseline recorded" : "waiting for first sync" }),
        statCard({ iconName: "target", label: "Top skill", value: data.gains.topSkill || "—", sub: "by total XP" }),
      );

  if (!data.hasHistory) {
    const topByXp = [...data.skills].sort((a, b) => b.xp - a.xp)[0];
    const notice = h(
      "div",
      { class: "tr-card tr-notice-card" },
      h("div", { class: "tr-notice-icon" }, icon("pulse", 22)),
      h(
        "div",
        null,
        h("h2", { class: "tr-card-title", text: "No XP history yet" }),
        h(
          "p",
          { class: "tr-sub", style: { marginTop: "4px" } },
          "RuneProgress saves a lightweight XP snapshot every time the plugin syncs. The first snapshot is the baseline; after your next sync, gains, XP per day and the total XP chart appear here automatically. ",
          "Current totals are already live below.",
        ),
      ),
    );
    const table = skillGainTable(data, icons, false);
    return trackerShell(
      profile,
      "xp",
      head,
      stats,
      notice,
      h("div", { class: "tr-card" }, h("div", { class: "tr-card-head" }, h("h2", { class: "tr-card-title", text: "Current skills" }), h("span", { class: "tr-muted", text: topByXp ? `Highest XP: ${topByXp.name}` : "" })), table),
    );
  }

  const timelinePoints = data.timeline.map((point) => ({ at: point.at, value: point.totalXp }));
  const chartCard = h(
    "section",
    { class: "tr-card tr-side-card", "aria-label": "Total XP history" },
    h("div", { class: "tr-card-head" }, h("h2", { class: "tr-card-title", text: "Total XP over time" }), h("span", { class: "tr-muted", text: `${formatDate(data.timeline[0]?.at)} → ${formatDate(data.timeline[data.timeline.length - 1]?.at)}` })),
    h("div", { class: "tr-chart tr-chart--wide" }, lineChart(timelinePoints, { id: "xp-history", width: 800, height: 230, valueKey: "value", valueFormatter: (value) => `${formatCompact(value)} XP`, color: "#ffc266", colorSoft: "#ff981f", ariaLabel: "Total XP over time" })),
    h(
      "div",
      { class: "tr-mini-stats tr-mini-stats--tight" },
      h("div", { class: "tr-mini-stat" }, h("span", { text: "Starting XP" }), h("strong", { text: formatNumber(data.baseline.totalXp) })),
      h("div", { class: "tr-mini-stat" }, h("span", { text: "Current XP" }), h("strong", { text: formatNumber(data.current.totalXp) })),
      h("div", { class: "tr-mini-stat" }, h("span", { text: "Gained" }), h("strong", { text: `+${formatNumber(data.gains.totalXp)}` })),
      h("div", { class: "tr-mini-stat" }, h("span", { text: "Tracked span" }), h("strong", { text: `${Math.max(1, Math.round(data.trackedSeconds / 86400))} day${Math.round(data.trackedSeconds / 86400) === 1 ? "" : "s"}` })),
    ),
  );

  const tableCard = h(
    "section",
    { class: "tr-card", "aria-label": "Skill XP breakdown" },
    h("div", { class: "tr-card-head" }, h("h2", { class: "tr-card-title", text: "Skill breakdown" }), h("span", { class: "tr-muted", text: `Gains since ${formatDate(data.effectiveSince)}` })),
    skillGainTable(data, icons, true),
  );

  return trackerShell(
    profile,
    "xp",
    head,
    stats,
    h("div", { class: "xp-layout" }, chartCard, tableCard),
  );
}

function skillGainTable(data, icons, showGains) {
  const rows = [...data.skills].sort((a, b) => (showGains ? b.gainedXp - a.gainedXp : b.xp - a.xp) || a.name.localeCompare(b.name));
  const maxGain = Math.max(1, ...rows.map((skill) => skill.gainedXp));
  const body = rows.map((skill) => {
    const iconUrl = icons.skillsIcons[skill.name.toLowerCase()];
    return h(
      "tr",
      null,
      h("td", null, h("span", { class: "tr-item-cell" }, h("img", { class: "tr-skill-icon", src: `data:image/png;base64,${iconUrl}`, alt: "", width: 24, height: 24 }), h("span", { class: "tr-item-name", text: skill.name }))),
      h("td", { class: `tr-num tr-strong${skill.level >= 99 ? " c-green" : ""}`.trim(), text: String(skill.level) }),
      h("td", { class: "tr-num tr-gain-cell", text: showGains && skill.gainedXp > 0 ? `+${formatNumber(skill.gainedXp)}` : "—" }),
      h("td", { class: "tr-num tr-hide-sm", text: showGains && skill.gainedLevels > 0 ? `+${skill.gainedLevels}` : "—" }),
      h("td", { class: "tr-share-cell tr-hide-sm" }, showGains && skill.gainedXp > 0 ? [h("span", { class: "tr-share-bar" }, h("i", { style: { width: `${Math.max(2, Math.round((skill.gainedXp / maxGain) * 100))}%` } })), h("span", { class: "tr-share-num", text: `${skill.share}%` })] : h("span", { class: "tr-share-num", text: "—" })),
      h("td", { class: "tr-num tr-hide-sm", text: showGains && skill.perDay > 0 ? formatCompact(skill.perDay) : "—" }),
      h("td", { class: "tr-num", text: formatNumber(skill.xp) }),
    );
  });
  return h(
    "div",
    { class: "tr-table-wrap" },
    h(
      "table",
      { class: "tr-table" },
      h(
        "thead",
        null,
        h(
          "tr",
          null,
          h("th", { text: "Skill" }),
          h("th", { class: "tr-num", text: "Level" }),
          h("th", { class: "tr-num", text: "XP gained" }),
          h("th", { class: "tr-num tr-hide-sm", text: "Levels" }),
          h("th", { class: "tr-hide-sm", text: "Share" }),
          h("th", { class: "tr-num tr-hide-sm", text: "Per day" }),
          h("th", { class: "tr-num", text: "Total XP" }),
        ),
      ),
      h("tbody", null, body),
    ),
  );
}
