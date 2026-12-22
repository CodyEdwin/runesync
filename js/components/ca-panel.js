// Right-column Combat Achievements panel: task list with filters and boss list.

import { tierIcon } from "../game.js";
import { h, replace } from "../ui.js";
import { formatNumber, percent } from "../xp.js";

const PAGE_SIZE = 40;

function initialCaState(initial = {}) {
  return {
    view: initial["ca-view"] === "bosses" ? "bosses" : "tasks",
    monster: initial["ca-monster"] || "all",
    type: initial["ca-type"] || "all",
    completed: initial["ca-completed"] || "all",
    taskSearch: "",
    bossSearch: "",
    visible: PAGE_SIZE,
  };
}

export function CombatAchievementPanel({
  profile,
  game,
  icons,
  progress,
  selectedTierId,
  initial = {},
  onPersist = null,
  onTierChange = null,
  onViewClog = null,
}) {
  const state = initialCaState(initial);
  const completedSet = progress.completedSet;
  const taskByIndex = progress.taskByIndex;
  const tierName = (id) => (game.caTiers.find((tier) => tier.id === Number(id)) || {}).name || "";
  const monsterOptions = ["all", ...new Set(progress.tasks.map((task) => task.monster))].sort((a, b) => (a === "all" ? -1 : b === "all" ? 1 : a.localeCompare(b)));
  if (state.monster !== "all" && !monsterOptions.includes(state.monster)) state.monster = "all";
  if (state.type !== "all" && !game.caTaskTypes.includes(state.type)) state.type = "all";
  if (!["all", "completed", "incomplete"].includes(state.completed)) state.completed = "all";

  function persist() {
    if (onPersist) {
      onPersist({
        "ca-view": state.view,
        "ca-monster": state.monster,
        "ca-type": state.type,
        "ca-completed": state.completed,
      });
    }
  }

  // ----------------------------------------------------------------- top bar
  const toggleBtn = h("button", { class: "ca-toggle-btn", type: "button" });
  const pointsBar = h("div", { class: "ca-points-bar" });

  function renderTopbar() {
    toggleBtn.textContent = state.view === "tasks" ? "Boss List" : "Task List";
    toggleBtn.setAttribute("aria-label", state.view === "tasks" ? "Switch to boss list" : "Switch to task list");
    const next = progress.nextThreshold;
    const bits = [
      h("span", null, "Total Points: ", h("strong", { text: formatNumber(progress.totalPoints) })),
    ];
    if (next) {
      const remaining = Math.max(0, next.points - progress.totalPoints);
      bits.push(h("span", { class: "ca-next", text: `Next unlock in ${formatNumber(remaining)} pts` }));
    } else {
      bits.push(h("span", { class: "ca-next", text: "All tiers unlocked" }));
    }
    replace(pointsBar, bits);
  }

  // ---------------------------------------------------------------- filters
  function makeSelect(label, options, value, onChange, ariaLabel) {
    const select = h(
      "select",
      { class: "ca-select", "aria-label": ariaLabel, onChange: (event) => onChange(event.target.value) },
      options.map((option) =>
        h("option", { value: String(option.value), selected: String(option.value) === String(value), text: option.label }),
      ),
    );
    return h("label", { class: "ca-filter-label" }, label, select);
  }

  const tierSelect = makeSelect(
    "Tier:",
    [{ value: "0", label: "All" }, ...game.caTiers.map((tier) => ({ value: String(tier.id), label: tier.name }))],
    String(selectedTierId || 0),
    (value) => {
      if (onTierChange) onTierChange(Number(value));
    },
    "Filter combat achievements by tier",
  );
  const typeSelect = makeSelect(
    "Type:",
    [{ value: "all", label: "All" }, ...game.caTaskTypes.map((type) => ({ value: type, label: type }))],
    state.type,
    (value) => {
      state.type = value;
      state.visible = PAGE_SIZE;
      persist();
      renderResults();
    },
    "Filter combat achievements by task type",
  );
  const monsterSelect = makeSelect(
    "Monster:",
    monsterOptions.map((monster) => ({ value: monster, label: monster === "all" ? "All" : monster })),
    state.monster,
    (value) => {
      state.monster = value;
      state.visible = PAGE_SIZE;
      persist();
      renderResults();
    },
    "Filter combat achievements by monster",
  );
  const completedSelect = makeSelect(
    "Completed:",
    [
      { value: "all", label: "All" },
      { value: "completed", label: "Complete" },
      { value: "incomplete", label: "Incomplete" },
    ],
    state.completed,
    (value) => {
      state.completed = value;
      state.visible = PAGE_SIZE;
      persist();
      renderResults();
    },
    "Filter combat achievements by completion",
  );

  const filters = h(
    "aside",
    { class: "ca-filters", "aria-label": "Combat achievement filters" },
    h("div", { class: "ca-filters-title", text: "Filters" }),
    tierSelect,
    typeSelect,
    monsterSelect,
    completedSelect,
    h(
      "p",
      { class: "ca-filters-note" },
      state.view === "tasks"
        ? "Click a tier card on the left to focus that tier. "
        : "Pick a boss to jump straight to its tasks. ",
      h("button", { type: "button", text: "Reset filters", onClick: resetFilters }),
    ),
  );

  function resetFilters() {
    state.monster = "all";
    state.type = "all";
    state.completed = "all";
    state.taskSearch = "";
    state.bossSearch = "";
    state.visible = PAGE_SIZE;
    state.view = "tasks";
    persist();
    if (selectedTierId !== 0 && onTierChange) {
      onTierChange(0);
    } else {
      renderEverything();
    }
  }

  // ---------------------------------------------------------------- results
  const resultsHead = h("div", { class: "ca-results-head" });
  const resultsScroll = h("div", { class: "ca-results-scroll rs-scroll" });
  const results = h("section", { class: "ca-results", "aria-label": "Combat achievement results" }, resultsHead, resultsScroll);

  function filteredTasks() {
    const needle = state.taskSearch.trim().toLowerCase();
    return progress.tasks.filter((task) => {
      if (selectedTierId && task.tierId !== selectedTierId) return false;
      if (state.type !== "all" && task.type !== state.type) return false;
      if (state.monster !== "all" && task.monster !== state.monster) return false;
      const done = completedSet.has(task.index);
      if (state.completed === "completed" && !done) return false;
      if (state.completed === "incomplete" && done) return false;
      if (needle) {
        const haystack = `${task.name} ${task.description} ${task.monster} ${task.type}`.toLowerCase();
        if (!haystack.includes(needle)) return false;
      }
      return true;
    });
  }

  function taskRow(task) {
    const done = completedSet.has(task.index);
    return h(
      "article",
      { class: `ca-task${done ? " is-done" : ""}`, "data-task-index": task.index },
      h("img", { class: "ca-task-icon", src: tierIcon(task.tierId, icons), alt: "", width: 28, height: 28, loading: "lazy" }),
      h(
        "div",
        { class: "ca-task-main" },
        h(
          "div",
          { class: "ca-task-head" },
          h("span", { class: "ca-task-name", text: task.name }),
          h("span", { class: "ca-task-state", text: done ? "Done" : "Open" }),
        ),
        h("p", { class: "ca-task-desc", text: task.description }),
        h(
          "div",
          { class: "ca-task-tags" },
          h("span", { class: `ca-tag tier-${task.tierId}`, text: tierName(task.tierId) }),
          h("span", { class: "ca-tag", text: task.type }),
          h("span", { class: "ca-tag", text: task.monster }),
        ),
      ),
    );
  }

  function bossRow(boss) {
    const pct = percent(boss.completedCount, boss.totalCount);
    const countClass = pct >= 100 ? "is-complete" : boss.completedCount === 0 ? "is-zero" : "";
    return h(
      "button",
      {
        class: "ca-boss-row",
        type: "button",
        "aria-label": `${boss.name}: ${boss.completedCount} of ${boss.totalCount} tasks. View tasks.`,
        onClick: () => {
          state.view = "tasks";
          state.monster = boss.name;
          state.completed = "all";
          state.taskSearch = "";
          state.visible = PAGE_SIZE;
          persist();
          if (selectedTierId !== 0 && onTierChange) {
            onTierChange(0);
          } else {
            renderEverything();
          }
        },
      },
      h("span", { class: "ca-boss-top" }, h("span", { text: boss.name }), h("span", { class: `count ${countClass}`.trim(), text: `${boss.completedCount}/${boss.totalCount}` })),
      h("span", { class: "ca-boss-bar" }, h("i", { class: `ca-boss-fill${pct >= 100 ? " is-complete" : ""}`, style: { display: "block", width: `${pct}%` } })),
    );
  }

  function makeSearch(placeholder, value, onInput, label) {
    return h("input", {
      class: "ca-search",
      type: "search",
      placeholder,
      value,
      "aria-label": label,
      autocomplete: "off",
      spellcheck: false,
      onInput: (event) => onInput(event.target.value),
    });
  }

  function renderResults() {
    const scrollTop = resultsScroll.scrollTop;
    replace(resultsHead);
    replace(resultsScroll);

    if (state.view === "bosses") {
      const needle = state.bossSearch.trim().toLowerCase();
      const bosses = progress.bosses.filter((boss) => !needle || boss.name.toLowerCase().includes(needle));
      const search = makeSearch("Search bosses…", state.bossSearch, (value) => {
        state.bossSearch = value;
        renderResults();
        const again = resultsHead.querySelector(".ca-search");
        if (again) {
          again.focus({ preventScroll: true });
          again.setSelectionRange(again.value.length, again.value.length);
        }
      }, "Search bosses");
      resultsHead.append(
        h("span", { text: "Bosses" }),
        h("span", { class: "ca-count", text: `${bosses.length} bosses` }),
        search,
      );
      if (!bosses.length) {
        resultsScroll.append(h("div", { class: "ca-empty", text: "No bosses match your search." }));
      } else {
        resultsScroll.append(...bosses.map(bossRow));
      }
      resultsScroll.scrollTop = scrollTop;
      return;
    }

    const tasks = filteredTasks();
    const shown = tasks.slice(0, state.visible);
    const search = makeSearch("Search tasks…", state.taskSearch, (value) => {
      state.taskSearch = value;
      state.visible = PAGE_SIZE;
      renderResults();
      const again = resultsHead.querySelector(".ca-search");
      if (again) {
        again.focus({ preventScroll: true });
        again.setSelectionRange(again.value.length, again.value.length);
      }
    }, "Search combat achievement tasks");
    resultsHead.append(
      h("span", { text: selectedTierId ? `${tierName(selectedTierId)} tasks` : "Tasks" }),
      h("span", { class: "ca-count", text: `${formatNumber(progress.completedIndices.length)} / ${formatNumber(progress.totalTasks)}` }),
      search,
    );

    if (!tasks.length) {
      resultsScroll.append(
        h("div", { class: "ca-empty", text: "No combat achievement tasks match these filters. Try clearing the search or choosing All." }),
      );
    } else {
      resultsScroll.append(...shown.map(taskRow));
      if (tasks.length > shown.length) {
        resultsScroll.append(
          h("button", {
            class: "ca-load-more",
            type: "button",
            text: `Show ${Math.min(PAGE_SIZE, tasks.length - shown.length)} more (${formatNumber(tasks.length - shown.length)} remaining)`,
            onClick: () => {
              state.visible += PAGE_SIZE;
              const keep = resultsScroll.scrollTop;
              renderResults();
              resultsScroll.scrollTop = keep;
            },
          }),
        );
      }
    }
    resultsScroll.scrollTop = scrollTop;
  }

  function renderEverything() {
    renderTopbar();
    renderResults();
  }

  toggleBtn.addEventListener("click", () => {
    state.view = state.view === "tasks" ? "bosses" : "tasks";
    persist();
    renderEverything();
  });

  const topbar = h("div", { class: "ca-topbar" }, toggleBtn, pointsBar);
  const body = h("div", { class: "ca-body" }, filters, results);
  const root = h("div", { class: "ca-shell" }, topbar, body);
  renderEverything();
  return root;
}
