// Left-column Combat Achievements tier grid.

import { tierIcon } from "../game.js";
import { h } from "../ui.js";
import { percent } from "../xp.js";

export function CombatAchievementsGrid({ progress, icons, selectedTierId, onTierSelect }) {
  const allCompleted = progress.tiers.length > 0 && progress.tiers.every((tier) => tier.tasksCount > 0 && tier.completedCount >= tier.tasksCount);

  const cards = progress.tiers.map((tier) => {
    const pct = percent(tier.completedCount, tier.tasksCount);
    const countClass = pct >= 100 ? "is-complete" : pct === 0 ? "is-zero" : "";
    const isSelected = selectedTierId === tier.id;
    return h(
      "button",
      {
        class: `ca-tier-card${isSelected ? " is-selected" : ""}`,
        type: "button",
        "aria-pressed": isSelected ? "true" : "false",
        "aria-label": `${tier.name}: ${tier.completedCount} of ${tier.tasksCount} tasks. Filter by this tier.`,
        onClick: () => onTierSelect(isSelected ? 0 : tier.id),
      },
      h("span", { class: "ca-tier-name", text: tier.name }),
      h("img", { class: "ca-tier-icon", src: tierIcon(tier.id, icons), alt: "", width: 38, height: 38, draggable: false }),
      h("span", { class: `ca-tier-count ${countClass}${allCompleted ? " shimmer-text" : ""}`.trim(), text: `${tier.completedCount}/${tier.tasksCount}` }),
      h(
        "span",
        { class: "ca-tier-bar" },
        h("i", { class: `ca-tier-sep s1` }),
        h("i", { class: `ca-tier-sep s2` }),
        h("i", { class: `ca-tier-sep s3` }),
        h("i", { class: `ca-tier-fill${pct >= 100 ? " is-complete" : ""}${allCompleted ? " shimmer-bar" : ""}`, style: { width: `${pct}%` } }),
      ),
    );
  });

  return h("div", { class: "ca-panel" }, h("div", { class: "ca-grid" }, cards));
}
