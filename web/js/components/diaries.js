// Left-column Achievement Diaries tab. Each diary card opens a tier breakdown.

import { h, openModal } from "../ui.js";
import { percent } from "../xp.js";

function diaryFillClass(completed, total) {
  const pct = percent(completed, total);
  if (pct <= 0) return "is-zero";
  if (pct >= 100) return "is-full";
  if (pct <= 33) return "is-low";
  if (pct <= 66) return "is-med";
  return "is-high";
}

export function diaryBar(completed, total, fillClass = "") {
  const pct = percent(completed, total);
  return h(
    "div",
    { class: "diary-bar", role: "presentation" },
    h("div", { class: `diary-fill ${diaryFillClass(completed, total)} ${fillClass}`.trim(), style: { width: `${pct}%` } }),
  );
}

export function DiaryDetailContent({ area, tiers }) {
  const legend = h(
    "div",
    { class: "diary-detail-legend" },
    h("span", null, h("i", { class: "legend-dot", style: { background: "var(--red)" } }), "0%"),
    h("span", null, h("i", { class: "legend-dot", style: { background: "var(--diary-med)" } }), "34-66%"),
    h("span", null, h("i", { class: "legend-dot", style: { background: "var(--diary-high)" } }), "67-99%"),
    h("span", null, h("i", { class: "legend-dot", style: { background: "var(--green)" } }), "100%"),
  );
  const rows = tiers.map((tier) => {
    const pct = percent(tier.completedCount, tier.tasksCount);
    return h(
      "div",
      { class: "diary-detail-row" },
      h(
        "div",
        { class: "diary-detail-top" },
        h("span", { class: "tier-name", text: tier.tierName }),
        h("span", { class: `tier-count${pct >= 100 ? " c-green" : ""}`, text: `${tier.completedCount} / ${tier.tasksCount} tasks · ${pct}%` }),
      ),
      h("div", { class: "diary-detail-bar" }, h("div", { class: `diary-detail-fill diary-fill ${diaryFillClass(tier.completedCount, tier.tasksCount)}`.trim(), style: { width: `${pct}%` } })),
    );
  });
  const totalDone = tiers.reduce((sum, tier) => sum + tier.completedCount, 0);
  const totalTasks = tiers.reduce((sum, tier) => sum + tier.tasksCount, 0);
  return h(
    "div",
    { class: "diary-detail" },
    h("p", { class: "drawer-subtitle", text: `${totalDone} of ${totalTasks} tasks completed in ${area.name}.` }),
    rows,
    legend,
  );
}

export function DiariesPanel({ profile, game }) {
  const byArea = new Map();
  for (const tier of profile.achievementDiaryTiers) {
    if (!byArea.has(tier.areaId)) byArea.set(tier.areaId, []);
    byArea.get(tier.areaId).push(tier);
  }
  const areas = game.diaries.map((diary) => {
    const tiers = (byArea.get(diary.id) || []).sort((a, b) => a.tierIndex - b.tierIndex);
    const done = tiers.reduce((sum, tier) => sum + tier.completedCount, 0);
    const total = tiers.reduce((sum, tier) => sum + tier.tasksCount, 0);
    return { id: diary.id, name: diary.name, tiers, done, total };
  });

  const list = h(
    "div",
    { class: "diary-list rs-scroll", role: "list", "aria-label": "Achievement diary areas" },
    areas.map((area) => {
      const isEmpty = area.done === 0;
      const isComplete = area.total > 0 && area.done >= area.total;
      const cls = `diary-card${isEmpty ? " is-empty" : isComplete ? " is-complete" : ""}`;
      return h(
        "button",
        {
          class: cls,
          type: "button",
          role: "listitem",
          "aria-label": `${area.name}: ${area.done} of ${area.total} tasks completed. Open breakdown.`,
          onClick: () =>
            openModal({
              title: `${area.name} Achievement Diary`,
              eyebrow: "Achievement Diary",
              content: DiaryDetailContent({ area, tiers: area.tiers }),
              actions: [{ label: "Close", onClick: () => {} }],
            }),
        },
        h("span", { class: "diary-top" }, h("span", { class: "diary-name", text: area.name }), h("span", { class: "diary-count", text: `${area.done}/${area.total}` })),
        h("span", { class: "diary-bars" }, area.tiers.map((tier) => diaryBar(tier.completedCount, tier.tasksCount))),
      );
    }),
  );
  return h("div", { class: "diary-panel" }, list);
}
