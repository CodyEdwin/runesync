// Left-column Quests tab with status filters and per-quest tooltips.

import { attachTooltip, h, replace, tooltipBox } from "../ui.js";

const DIFFICULTY = ["Novice", "Intermediate", "Experienced", "Master", "Grandmaster", "Special"];
const FILTERS = [
  { key: "all", label: "All" },
  { key: "done", label: "Done" },
  { key: "progress", label: "Active" },
  { key: "todo", label: "Todo" },
];

const SECTIONS = [
  { type: 0, title: "Free Quests" },
  { type: 1, title: "Members' Quests" },
  { type: 2, title: "Miniquests" },
];

function questTooltip(quest) {
  const stateLabel = quest.state === 2 ? "Completed" : quest.state === 1 ? "In progress" : "Not started";
  const typeLabel = quest.type === 0 ? "Free quest" : quest.type === 1 ? "Members' quest" : "Miniquest";
  return tooltipBox({
    title: quest.name,
    rows: [
      ["Status", stateLabel],
      ["Type", typeLabel],
      ["Difficulty", DIFFICULTY[quest.difficulty] || "Unknown"],
      ["Quest points", quest.points ? String(quest.points) : "None"],
    ],
  });
}

function QuestRow(quest) {
  const cls = quest.state === 2 ? "is-done" : quest.state === 1 ? "is-progress" : "is-todo";
  const row = h(
    "div",
    { class: `quest-row ${cls}`, tabIndex: 0, "data-quest": quest.name },
    h("span", { class: "quest-name", text: quest.name }),
    quest.points ? h("span", { class: "quest-points", text: `${quest.points} pt${quest.points === 1 ? "" : "s"}` }) : null,
  );
  attachTooltip(row, () => questTooltip(quest));
  return row;
}

export function QuestsPanel({ profile }) {
  const qs = profile.questSummary;
  let activeFilter = "all";

  const head = h(
    "div",
    { class: `quest-head${qs.completed === qs.total ? " is-complete" : ""}` },
    h("span", { text: `Quest Points: ${qs.earnedPoints}` }),
    h("span", { text: `${qs.completed}/${qs.total}` }),
  );
  const list = h("div", { class: "quest-scroll rs-scroll" });

  function matches(quest) {
    if (activeFilter === "done") return quest.state === 2;
    if (activeFilter === "progress") return quest.state === 1;
    if (activeFilter === "todo") return quest.state === 0;
    return true;
  }

  function renderList() {
    const nodes = [];
    for (const section of SECTIONS) {
      const quests = profile.quests.filter((quest) => quest.type === section.type && matches(quest));
      if (!quests.length) continue;
      nodes.push(
        h(
          "div",
          { class: "quest-section" },
          h("div", { class: "quest-section-title", text: section.title }),
          quests.map((quest) => QuestRow(quest)),
        ),
      );
    }
    if (!nodes.length) nodes.push(h("div", { class: "quest-empty", text: "No quests match this filter." }));
    replace(list, nodes);
    list.scrollTop = 0;
  }

  const filterBar = h(
    "div",
    { class: "quest-filters", role: "group", "aria-label": "Filter quests" },
    FILTERS.map((filter) =>
      h("button", {
        class: `chip-btn${filter.key === activeFilter ? " is-active" : ""}`,
        type: "button",
        "aria-pressed": filter.key === activeFilter ? "true" : "false",
        text: filter.label,
        onClick: (event) => {
          activeFilter = filter.key;
          for (const btn of filterBar.children) {
            const isActive = btn === event.currentTarget;
            btn.classList.toggle("is-active", isActive);
            btn.setAttribute("aria-pressed", isActive ? "true" : "false");
          }
          renderList();
        },
      }),
    ),
  );

  renderList();
  return h("div", { class: "quest-panel" }, head, filterBar, list);
}
