// Right-column Collection Log browser (Bosses/Raids/Clues/Minigames/Other).

import {
  findClogPage,
  getClogIndex,
  itemName,
  itemWikiUrl,
  pageClogCount,
  pageCounters,
} from "../game.js";
import { itemIcon } from "../item-icon.js";
import { attachTooltip, h, icon, replace, tooltipBox } from "../ui.js";
import { formatDate, formatNumber } from "../xp.js";

function itemTooltip(itemId, name, item) {
  if (!item) {
    return tooltipBox({ title: name, rows: [["Status", "Not obtained yet"]], note: "Missing from your collection log.", wikiHref: itemWikiUrl(name) });
  }
  return tooltipBox({
    title: name,
    rows: [
      ["Quantity", formatNumber(item.quantity)],
      ["First obtained", formatDate(item.createdAt)],
    ],
    wikiHref: itemWikiUrl(name),
  });
}

export function CollectionLogPanel({ profile, game, icons, initialPage = null, onPageChange = null, onViewCas = null }) {
  const index = getClogIndex(game);
  const itemsById = new Map(profile.items.map((item) => [item.id, item]));
  let currentPage = findClogPage(game, initialPage) || index.allPages[0];
  let query = "";

  const tabsEl = h("div", { class: "clog-tabs", role: "tablist", "aria-label": "Collection log categories" });
  const searchInput = h("input", {
    class: "clog-search",
    type: "search",
    placeholder: "Search all pages…",
    "aria-label": "Search collection log pages",
    autocomplete: "off",
    spellcheck: false,
    onInput: (event) => {
      query = event.target.value;
      renderPages();
    },
  });
  const pagesEl = h("div", { class: "clog-pages rs-scroll", role: "tablist", "aria-label": "Collection log pages", "aria-orientation": "vertical" });
  const detailHead = h("div", { class: "clog-detail-head" });
  const itemsScroll = h("div", { class: "clog-items-scroll rs-scroll" });
  const detail = h("div", { class: "clog-detail" }, detailHead, itemsScroll);

  const side = h("div", { class: "clog-side" }, h("div", { class: "clog-search-wrap" }, searchInput), pagesEl);
  const body = h("div", { class: "clog-body" }, side, detail);
  const shell = h("div", { class: "clog-shell" }, tabsEl, body);

  function selectPage(name) {
    const page = findClogPage(game, name);
    if (!page) return;
    currentPage = page;
    query = "";
    searchInput.value = "";
    renderTabs();
    renderPages();
    renderDetail();
    if (onPageChange) onPageChange(page.name);
  }

  function renderTabs() {
    replace(
      tabsEl,
      index.tabs.map((tab) =>
        h("button", {
          class: `clog-tab${tab.name === currentPage.tabName ? " is-active" : ""}`,
          type: "button",
          role: "tab",
          "aria-selected": tab.name === currentPage.tabName ? "true" : "false",
          text: tab.name,
          onClick: () => {
            if (tab.name !== currentPage.tabName) selectPage(tab.pages[0].name);
          },
        }),
      ),
    );
  }

  function renderPages() {
    const needle = query.trim().toLowerCase();
    let pages;
    if (needle) {
      pages = index.allPages.filter((page) => page.searchText.includes(needle));
    } else {
      pages = index.tabs[currentPage.tabIndex].pages;
    }
    if (!pages.length) {
      replace(pagesEl, h("div", { class: "clog-page-empty", text: `No pages match “${query.trim()}”.` }));
      return;
    }
    replace(
      pagesEl,
      pages.map((page) => {
        const counts = pageClogCount(page, itemsById);
        const cls = counts.isComplete ? "is-complete" : counts.isEmpty ? "is-empty" : "";
        return h("button", {
          class: `clog-page-btn ${cls}${page.name === currentPage.name ? " is-active" : ""}`.trim(),
          type: "button",
          role: "tab",
          "aria-selected": page.name === currentPage.name ? "true" : "false",
          title: `${page.name} — ${counts.obtained}/${counts.total}`,
          text: page.name,
          onClick: () => selectPage(page.name),
        });
      }),
    );
    pagesEl.scrollTop = 0;
  }

  function renderDetail() {
    const page = currentPage;
    const counts = pageClogCount(page, itemsById);
    const caBoss = game.clogToCaBoss[page.name] || page.name;
    const hasCa = game.caBosses.includes(caBoss);
    const toolbar = h(
      "div",
      { class: "clog-detail-actions" },
      h(
        "button",
        {
          class: "clog-ca-btn",
          type: "button",
          "aria-label": "View combat achievements for this page",
          title: "View Combat Achievements",
          onClick: () => onViewCas && onViewCas(caBoss),
        },
        h("img", { src: "/runesync/assets/icons/combat-achievements-small.png", alt: "", width: 18, height: 18 }),
      ),
    );
    const counters = pageCounters(page, profile);
    const countLines = counters.map((counter) =>
      h("p", { class: `clog-kc-line${counter.type === "pb" ? " is-pb" : ""}` }, `${counter.label}: `, h("span", { class: "kc-value", text: counter.display })),
    );
    const obtainedClass = counts.isComplete ? "is-complete" : counts.isEmpty ? "is-zero" : "is-partial";
    replace(
      detailHead,
      h("h3", { class: "clog-page-title", text: page.name }),
      hasCa ? toolbar : null,
      countLines,
      h(
        "p",
        { class: `clog-obtained ${obtainedClass}` },
        "Obtained: ",
        h("span", { class: `obtained-value ${obtainedClass}`, text: `${counts.obtained}/${counts.total}` }),
      ),
    );

    const cells = page.items.map((itemId) => {
      const item = itemsById.get(itemId) || null;
      const name = itemName(game, itemId);
      const node = h(
        "a",
        {
          class: `clog-item${item ? "" : " is-missing"}`,
          href: itemWikiUrl(name),
          target: "_blank",
          rel: "noopener noreferrer",
          "aria-label": `${name} — ${item ? `obtained, quantity ${item.quantity}` : "not obtained"}`,
        },
        item && item.quantity > 1 ? h("span", { class: "clog-item-qty", text: String(item.quantity) }) : null,
        itemIcon(itemId, 50, { alt: name }),
      );
      attachTooltip(node, () => itemTooltip(itemId, name, item));
      return node;
    });
    replace(itemsScroll, h("div", { class: "clog-items-grid" }, cells));
    itemsScroll.scrollTop = 0;
  }

  renderTabs();
  renderPages();
  renderDetail();
  return shell;
}
