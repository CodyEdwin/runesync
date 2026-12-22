// Left-column Skills tab: 3x8 stat tiles + combat/total summary.

import { dataUri, skillIcon } from "../game.js";
import { attachTooltip, h, tooltipBox } from "../ui.js";
import { formatNumber } from "../xp.js";

function skillTooltip(skill) {
  const rows = [
    [`${skill.name} XP`, formatNumber(skill.xp)],
    ["XP to next level", formatNumber(skill.xpToNextLevel)],
  ];
  if (skill.virtualLevel >= 99) rows.push(["Virtual level", String(skill.virtualLevel)]);
  return tooltipBox({ title: `${skill.name} — Level ${skill.level}`, rows, note: "Progress synced from RuneLite." });
}

function SkillTile({ skill, icons }) {
  const level = Number(skill.level);
  const xp = Number(skill.xp);
  const classes = ["rs-tile", "skill-tile"];
  if (level >= 99 && xp < 200_000_000) classes.push("is-maxed");
  const levelClasses = ["skill-level"];
  if (xp >= 200_000_000) levelClasses.push("shimmer-text");
  else if (level >= 99) levelClasses.push("is-maxed");
  else if (level === 1 || (skill.name === "Hitpoints" && level === 10)) levelClasses.push("is-low");

  const tile = h(
    "button",
    {
      class: classes.join(" "),
      type: "button",
      "aria-label": `${skill.name}: level ${level}, ${formatNumber(xp)} experience`,
    },
    h("img", { class: "skill-icon", src: skillIcon(skill.name, icons), alt: "", width: 24, height: 24, draggable: false }),
    h("span", { class: levelClasses.join(" "), text: String(level) }),
  );
  attachTooltip(tile, () => skillTooltip(skill));
  return tile;
}

export function SkillsPanel({ profile, icons }) {
  const summary = profile.summary;
  const grid = h("div", { class: "skills-grid" }, profile.skills.map((skill) => SkillTile({ skill, icons })));

  const combatTile = h(
    "div",
    { class: "rs-tile summary-tile", tabIndex: 0, role: "img", "aria-label": `Combat level ${summary.combatLevel}` },
    h("img", { src: dataUri(icons.miscIcons.combat), alt: "", width: 20, height: 20 }),
    h("span", { class: "summary-value is-combat", text: String(summary.combatLevel) }),
  );
  const totalTile = h(
    "div",
    { class: "rs-tile summary-tile", tabIndex: 0, role: "img", "aria-label": `Total level ${summary.totalLevel}` },
    h("img", { src: "/runesync/assets/icons/skills.png", alt: "", width: 20, height: 20 }),
    h("span", { class: "summary-value", text: String(summary.totalLevel) }),
  );
  attachTooltip(combatTile, () =>
    tooltipBox({ title: "Combat Level", rows: [["Combat level", formatNumber(summary.combatLevel)], ["Combat XP", formatNumber(summary.combatXp)]] }),
  );
  attachTooltip(totalTile, () =>
    tooltipBox({ title: "Total Level", rows: [["Total level", formatNumber(summary.totalLevel)], ["Total XP", formatNumber(summary.totalXp)]] }),
  );

  return h("div", { class: "skills-panel" }, grid, h("div", { class: "skills-summary" }, combatTile, totalTile));
}
