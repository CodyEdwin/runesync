// Shared top utility bar: back link, Profile / Loot / Bank / XP navigation and
// a compact sync-status chip.

import { hrefForProfile } from "../router.js";
import { h, icon } from "../ui.js";
import { timeAgo } from "../xp.js";

const SECTIONS = [
  { key: "profile", label: "Profile", icon: "portrait" },
  { key: "loot", label: "Loot Tracker", icon: "coins" },
  { key: "bank", label: "Bank", icon: "database" },
  { key: "xp", label: "XP Tracker", icon: "pulse" },
];

export function buildTrackerNav(username, active) {
  return h(
    "nav",
    { class: "tracker-nav", "aria-label": "Profile sections" },
    SECTIONS.map((section) => {
      const href = section.key === "profile" ? hrefForProfile(username) : hrefForProfile(username, section.key);
      const isActive = active === section.key;
      return h(
        "a",
        {
          class: `tracker-tab${isActive ? " is-active" : ""}`,
          href,
          "data-link": true,
          "aria-current": isActive ? "page" : null,
        },
        icon(section.icon, 14),
        h("span", { text: section.label }),
      );
    }),
  );
}

export function buildTopline({ username, active, profile, backLabel = "All profiles" }) {
  const synced = Boolean(profile && profile.lastSyncAt);
  const syncText = profile
    ? synced
      ? `Synced ${timeAgo(profile.lastSyncAt)}`
      : `Snapshot · ${timeAgo(profile.updatedAt)}`
    : "Local tracker";
  const chip = h(
    "span",
    { class: `sync-chip${synced ? " is-live" : ""}`, title: profile ? `Last updated ${profile.updatedAt}` : null },
    h("i", { class: "dot" }),
    h("span", { text: syncText }),
  );
  return h(
    "div",
    { class: "profile-topline tracker-topline" },
    h(
      "div",
      { class: "topline-left" },
      h("a", { class: "back-link", href: "/runesync/", "data-link": true }, icon("arrowLeft", 14), h("span", { class: "back-label", text: backLabel })),
      buildTrackerNav(username, active),
    ),
    h("div", { class: "topline-right" }, chip),
  );
}
