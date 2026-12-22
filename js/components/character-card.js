// Profile identity card: portrait or worn-equipment paper-doll, account
// metadata and quick actions.

import { accountTypeIcon, itemWikiUrl } from "../game.js";
import { itemIcon } from "../item-icon.js";
import {
  attachTooltip,
  copyWithToast,
  h,
  icon,
  openModal,
  tooltipBox,
} from "../ui.js";
import { formatCompact, formatDateTime, formatNumber, timeAgo } from "../xp.js";

const GEAR_LAYOUT = {
  left: ["head", "cape", "amulet", "weapon", "body"],
  right: ["shield", "arms", "legs", "gloves", "boots"],
  bottom: ["ring", "ammo"],
};

const SLOT_GLYPH = {
  head: "Hd",
  cape: "Cp",
  amulet: "Nk",
  weapon: "Wp",
  body: "Bd",
  shield: "Sh",
  arms: "Ar",
  legs: "Lg",
  gloves: "Hd",
  boots: "Ft",
  ring: "Rg",
  ammo: "Am",
};

function slotTooltip(slot) {
  if (!slot.itemId) return tooltipBox({ title: `${slot.label} — empty`, note: "No item equipped in this slot." });
  const name = slot.name || `Item #${slot.itemId}`;
  return tooltipBox({
    title: name,
    rows: [
      ["Slot", slot.label],
      ["GE value", slot.priceKnown ? `${formatNumber(slot.value)} gp` : "Not traded on GE"],
      ["High alch", slot.alchValue ? `${formatNumber(slot.alchValue)} gp` : "—"],
    ],
    wikiHref: itemWikiUrl(name),
  });
}

function renderGearSlot(slot) {
  const filled = Boolean(slot.itemId);
  const node = h(
    "div",
    {
      class: `gear-slot${filled ? " is-filled" : " is-empty"}`,
      tabIndex: filled ? 0 : -1,
      role: "img",
      "aria-label": filled ? `${slot.label}: ${slot.name}` : `${slot.label}: empty`,
    },
    filled ? itemIcon(slot.itemId, 30, { alt: slot.name || "" }) : h("span", { class: "gear-slot-glyph", "aria-hidden": "true", text: SLOT_GLYPH[slot.slot] || "?" }),
  );
  attachTooltip(node, () => slotTooltip(slot));
  return node;
}

function characterInfoModal(profile) {
  const s = profile.summary;
  const rows = [
    ["Account type", profile.accountType.name],
    ["Total level", formatNumber(s.totalLevel)],
    ["Combat level", formatNumber(s.combatLevel)],
    ["Total XP", formatNumber(s.totalXp)],
    ["Bank value", s.bankValue ? `${formatNumber(s.bankValue)} gp` : "No bank synced"],
    ["Loot value tracked", s.lootValue ? `${formatNumber(s.lootValue)} gp` : "No loot tracked"],
    ["Gear value", s.equipmentValue ? `${formatNumber(s.equipmentValue)} gp` : "No gear synced"],
    ["Profile created", formatDateTime(profile.createdAt)],
    ["Last updated", `${formatDateTime(profile.updatedAt)} (${timeAgo(profile.updatedAt)})`],
    ["Last plugin sync", profile.lastSyncAt ? `${formatDateTime(profile.lastSyncAt)} · ${profile.lastSyncSource || "plugin"}` : "Not synced by plugin yet"],
    ["Data source", profile.source === "seed" ? "Imported snapshot" : "RuneLite plugin"],
  ];
  const list = h(
    "dl",
    { class: "info-list" },
    ...rows.map(([label, value]) => h("div", { class: "info-row" }, h("dt", { text: label }), h("dd", { text: String(value) }))),
  );
  openModal({
    title: `${profile.username} — Profile info`,
    eyebrow: "Character",
    content: list,
    actions: [{ label: "Close", onClick: () => {} }],
  });
}

export function CharacterCard({ profile, icons, onToggleGear = null }) {
  const uid = `char-${profile.username.replace(/[^A-Za-z0-9_-]/g, "")}`;
  const headerId = `${uid}-title`;
  const hasGear = Array.isArray(profile.equipment) && profile.equipment.some((slot) => slot.itemId);
  let showGear = hasGear;
  if (onToggleGear) showGear = Boolean(onToggleGear(profile.username, hasGear));

  const typeIcon = accountTypeIcon(profile.accountType && profile.accountType.key, icons);
  const banner = h(
    "div",
    { class: "character-banner", id: headerId },
    typeIcon ? h("img", { class: "account-icon", src: typeIcon, alt: profile.accountType.name }) : null,
    h("span", { text: profile.username }),
  );

  const actions = h(
    "div",
    { class: "char-actions" },
    h(
      "button",
      { class: "char-mini-btn", type: "button", "aria-label": "Profile information", onClick: () => characterInfoModal(profile) },
      icon("info", 14),
    ),
    h(
      "button",
      {
        class: "char-mini-btn",
        type: "button",
        "aria-label": "Copy profile link",
        onClick: () => copyWithToast(`${window.location.origin}/${encodeURIComponent(profile.username)}`, "Profile link copied"),
      },
      icon("share", 14),
    ),
  );
  attachTooltip(actions.children[0], () => tooltipBox({ title: "Profile information", note: "Account details, sync source and timestamps." }));
  attachTooltip(actions.children[1], () => tooltipBox({ title: "Copy profile link", note: "Share this local profile URL." }));

  let toggleBtn = null;
  if (hasGear) {
    toggleBtn = h(
      "button",
      {
        class: "char-mini-btn char-toggle-btn",
        type: "button",
        "aria-label": showGear ? "Show portrait" : "Show worn equipment",
        "aria-pressed": showGear ? "true" : "false",
        onClick: () => {
          showGear = !showGear;
          if (onToggleGear) onToggleGear(profile.username, hasGear, showGear);
          renderStage();
        },
      },
      icon(showGear ? "portrait" : "armor", 14),
    );
    attachTooltip(toggleBtn, () =>
      tooltipBox({
        title: showGear ? "Show portrait" : "Show worn equipment",
        note: showGear ? "Switch back to the classic adventurer portrait." : "Paper-doll view of every equipped item.",
      }),
    );
    actions.insertBefore(toggleBtn, actions.firstChild);
  }

  const stats = h(
    "div",
    { class: "char-stats" },
    h("span", { class: "char-stat is-combat", title: "Combat level" }, "Cmb ", h("strong", { text: String(profile.summary.combatLevel) })),
    h("span", { class: "char-stat", title: "Total level" }, "Total ", h("strong", { text: String(profile.summary.totalLevel) })),
  );

  const foot = h("div", { class: "character-foot" }, actions, stats);
  const stage = h("div", { class: "character-stage" });

  function renderPortrait() {
    const taglineBits = [profile.accountType.name];
    const badges = [];
    if (profile.clan) badges.push(h("span", { class: "char-badge", text: profile.clan.name }));
    if (profile.groupName) badges.push(h("span", { class: "char-badge", text: `Group · ${profile.groupName}` }));
    const lastSync = profile.lastSyncAt ? `Synced ${timeAgo(profile.lastSyncAt)}` : `Updated ${timeAgo(profile.updatedAt)}`;
    return [
      h(
        "div",
        { class: "character-avatar" },
        h("img", { src: "/runesync/assets/avatar.svg", alt: `Adventurer portrait for ${profile.username}`, width: 196, height: 196 }),
      ),
      h(
        "div",
        { class: "character-tagline" },
        h("span", { text: taglineBits.join("") }),
        h("span", { class: "sep-dot", text: "•" }),
        h("span", { text: lastSync }),
      ),
      h("div", { class: "character-badges" }, badges.length ? badges : h("span", { class: "char-badge", text: "OSRS · Local profile" })),
    ];
  }

  function renderGear() {
    const bySlot = new Map((profile.equipment || []).map((slot) => [slot.slot, slot]));
    const slotFor = (key) => bySlot.get(key) || { slot: key, label: key, itemId: null, name: null, value: 0, priceKnown: false };
    const col = (keys, side) => h("div", { class: `gear-col gear-col--${side}` }, keys.map((key) => renderGearSlot(slotFor(key))));
    const equippedCount = (profile.equipment || []).filter((slot) => slot.itemId).length;
    return h(
      "div",
      { class: "gear-doll", role: "group", "aria-label": "Worn equipment" },
      col(GEAR_LAYOUT.left, "left"),
      h(
        "div",
        { class: "gear-center" },
        h("div", { class: "gear-avatar" }, h("img", { src: "/runesync/assets/avatar.svg", alt: "", width: 108, height: 108 })),
        h(
          "div",
          { class: "gear-value" },
          h("span", { text: "Gear value" }),
          h("strong", { text: profile.summary.equipmentValue ? `${formatCompact(profile.summary.equipmentValue)} gp` : "—" }),
        ),
        h("div", { class: "gear-count", text: `${equippedCount}/12 slots` }),
      ),
      col(GEAR_LAYOUT.right, "right"),
      h("div", { class: "gear-bottom" }, GEAR_LAYOUT.bottom.map((key) => renderGearSlot(slotFor(key)))),
    );
  }

  function renderStage() {
    stage.replaceChildren();
    if (!hasGear || !showGear) {
      stage.classList.remove("is-gear");
      stage.append(...renderPortrait());
      if (toggleBtn) {
        toggleBtn.replaceChildren(icon("armor", 14));
        toggleBtn.setAttribute("aria-label", "Show worn equipment");
        toggleBtn.setAttribute("aria-pressed", "false");
        toggleBtn.__tooltipBuilder = () => tooltipBox({ title: "Show worn equipment", note: "Paper-doll view of every equipped item." });
      }
    } else {
      stage.classList.add("is-gear");
      stage.replaceChildren(renderGear());
      if (toggleBtn) {
        toggleBtn.replaceChildren(icon("portrait", 14));
        toggleBtn.setAttribute("aria-label", "Show portrait");
        toggleBtn.setAttribute("aria-pressed", "true");
        toggleBtn.__tooltipBuilder = () => tooltipBox({ title: "Show portrait", note: "Switch back to the classic adventurer portrait." });
      }
    }
  }

  renderStage();

  const card = h(
    "section",
    {
      class: "rs-panel character-card",
      "aria-labelledby": headerId,
    },
    banner,
    stage,
    foot,
  );
  if (showGear && hasGear) card.classList.add("has-gear-view");
  return card;
}
