// Latest Collections / Latest Activities panels for the profile page, plus the
// richer activity row used by the Activities drawer.

import { describeActivity, itemName, itemWikiUrl } from "../game.js";
import { itemIcon } from "../item-icon.js";
import { attachTooltip, h, tooltipBox } from "../ui.js";
import { formatDateTime, formatNumber, timeAgo } from "../xp.js";

function activityIconNode(desc, icons, size) {
  if (!desc) return null;
  if (desc.icon.type === "item") {
    return itemIcon(desc.icon.itemId, size, { alt: desc.icon.alt });
  }
  return h("img", {
    src: desc.icon.src || "/runesync/assets/icons/question-mark.png",
    alt: "",
    width: size,
    height: size,
    draggable: false,
    loading: "lazy",
  });
}

function activityTooltip(desc) {
  return tooltipBox({
    title: desc.title,
    rows: [["Detail", desc.detail]],
    note: `${timeAgo(desc.createdAt)} · ${formatDateTime(desc.createdAt)}`,
    wikiHref: desc.icon.type === "item" ? itemWikiUrl(itemNameFromDesc(desc)) : null,
  });
}

function itemNameFromDesc(desc) {
  return desc.icon.alt || "Item";
}

export function ActivityRow({ activity, game, icons }) {
  const desc = describeActivity(activity, game, icons);
  if (!desc) return null;
  return h(
    "article",
    { class: "activity-item", "data-activity-type": activity.type },
    h("div", { class: "activity-icon" }, activityIconNode(desc, icons, 28)),
    h(
      "div",
      { class: "activity-main" },
      h("div", { class: "activity-title" }, desc.title, " · ", h("strong", { text: desc.detail })),
      h("div", { class: "activity-time", title: formatDateTime(desc.createdAt), text: `${timeAgo(desc.createdAt)} · ${formatDateTime(desc.createdAt)}` }),
    ),
  );
}

export function RecentCollections({ profile, game, icons }) {
  const events = profile.recentItems || [];
  const panel = h("div", { class: "rs-panel recent-panel" });
  if (!events.length) {
    panel.append(h("p", { class: "empty-note", text: "None tracked yet" }));
  } else {
    const grid = h(
      "div",
      { class: "recent-collections-grid" },
      events.slice(0, 10).map((event) => {
        const itemId = Number(event.data.itemId);
        const name = itemName(game, itemId);
        const link = h(
          "a",
          {
            class: "recent-col-item",
            href: itemWikiUrl(name),
            target: "_blank",
            rel: "noopener noreferrer",
            "aria-label": `${name}, obtained ${timeAgo(event.createdAt)}`,
          },
          itemIcon(itemId, 48, { alt: name }),
        );
        attachTooltip(link, () =>
          tooltipBox({ title: name, note: `${timeAgo(event.createdAt)} · ${formatDateTime(event.createdAt)}`, wikiHref: itemWikiUrl(name) }),
        );
        return link;
      }),
    );
    panel.append(grid);
  }
  return h("section", { class: "recent-block", "aria-labelledby": "latest-collections-heading" }, h("h3", { class: "panel-heading", id: "latest-collections-heading", text: "Latest Collections" }), panel);
}

export function RecentActivities({ profile, game, icons }) {
  const events = profile.recentActivities || [];
  const panel = h("div", { class: "rs-panel recent-panel" });
  if (!events.length) {
    panel.append(h("p", { class: "empty-note", text: "None tracked yet" }));
  } else {
    const items = [];
    for (const event of events) {
      const desc = describeActivity(event, game, icons);
      if (!desc) continue;
      const node = h(
        "div",
        {
          class: "mini-activity",
          tabIndex: 0,
          role: "img",
          "aria-label": `${desc.title}: ${desc.detail}. ${timeAgo(desc.createdAt)}`,
        },
        activityIconNode(desc, icons, 36),
        h("span", { class: `mini-label${desc.shimmer ? " shimmer-text" : ""}`, text: desc.label }),
      );
      attachTooltip(node, () => activityTooltip(desc));
      items.push(node);
      if (items.length >= 10) break;
    }
    if (!items.length) panel.append(h("p", { class: "empty-note", text: "None tracked yet" }));
    else panel.append(h("div", { class: "recent-activities-grid" }, items));
  }
  return h("section", { class: "recent-block", "aria-labelledby": "latest-activities-heading" }, h("h3", { class: "panel-heading", id: "latest-activities-heading", text: "Latest Activities" }), panel);
}

export { activityIconNode };
