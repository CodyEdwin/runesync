// DOM helpers, inline icon set, tooltip/toast/modal primitives.
// This module is browser-only; pure formatting/logic modules stay in xp.js/game.js.

const ICONS = {
  search: '<circle cx="11" cy="11" r="7"/><path d="M20 20l-3.6-3.6"/>',
  pulse: '<path d="M3 12h4l2.5-7 5 14 2.5-7h4"/>',
  settings: '<circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.7 1.7 0 0 0 .34 1.87l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.7 1.7 0 0 0-1.87-.34 1.7 1.7 0 0 0-1 1.55V21a2 2 0 1 1-4 0v-.09a1.7 1.7 0 0 0-1.11-1.55 1.7 1.7 0 0 0-1.87.34l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06A1.7 1.7 0 0 0 4.6 15a1.7 1.7 0 0 0-1.55-1H3a2 2 0 1 1 0-4h.09A1.7 1.7 0 0 0 4.6 8.89a1.7 1.7 0 0 0-.34-1.87l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.7 1.7 0 0 0 1.87.34H9a1.7 1.7 0 0 0 1-1.55V3a2 2 0 1 1 4 0v.09a1.7 1.7 0 0 0 1 1.55 1.7 1.7 0 0 0 1.87-.34l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.7 1.7 0 0 0-.34 1.87V9c.14.62.68 1.06 1.55 1.06H21a2 2 0 1 1 0 4h-.09a1.7 1.7 0 0 0-1.51 1z"/>',
  close: '<path d="M6 6l12 12M18 6L6 18"/>',
  info: '<circle cx="12" cy="12" r="9"/><path d="M12 11v5M12 8h.01"/>',
  share: '<circle cx="18" cy="5" r="2.5"/><circle cx="6" cy="12" r="2.5"/><circle cx="18" cy="19" r="2.5"/><path d="M8.2 10.8l7.6-4.4M8.2 13.2l7.6 4.4"/>',
  copy: '<rect x="9" y="9" width="11" height="11" rx="2"/><path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1"/>',
  check: '<path d="M20 6L9 17l-5-5"/>',
  download: '<path d="M12 3v12M7 10l5 5 5-5M4 21h16"/>',
  arrowLeft: '<path d="M19 12H5M11 18l-6-6 6-6"/>',
  arrowRight: '<path d="M5 12h14M13 6l6 6-6 6"/>',
  arrowUpRight: '<path d="M7 17L17 7M8 7h9v9"/>',
  chevronDown: '<path d="M6 9l6 6 6-6"/>',
  external: '<path d="M14 3h7v7M10 14L21 3M21 14v5a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5"/>',
  refresh: '<path d="M20 11a8 8 0 0 0-14.7-4M4 4v5h5M4 13a8 8 0 0 0 14.7 4M20 20v-5h-5"/>',
  lock: '<rect x="4" y="10" width="16" height="11" rx="2"/><path d="M8 10V7a4 4 0 0 1 8 0v3"/>',
  eye: '<path d="M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7S2 12 2 12z"/><circle cx="12" cy="12" r="3"/>',
  eyeOff: '<path d="M3 3l18 18M10.6 5.2A10.7 10.7 0 0 1 12 5c6.4 0 10 7 10 7a18 18 0 0 1-3.2 4.2M6.5 6.7A17.5 17.5 0 0 0 2 12s3.6 7 10 7a10 10 0 0 0 4.2-.9M9.9 9.9a3 3 0 0 0 4.2 4.2"/>',
  users: '<path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/><path d="M22 21v-2a4 4 0 0 0-3-3.87M16 3.13a4 4 0 0 1 0 7.75"/>',
  shield: '<path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z"/><path d="M9 12l2 2 4-4"/>',
  sparkles: '<path d="M12 3l1.9 5.1L19 10l-5.1 1.9L12 17l-1.9-5.1L5 10l5.1-1.9L12 3zM19 16l.8 2.2L22 19l-2.2.8L19 22l-.8-2.2L16 19l2.2-.8L19 16zM5 2l.6 1.6L7 4.2 5.6 4.8 5 6.4 4.4 4.8 3 4.2l1.4-.6L5 2z"/>',
  grid: '<rect x="3" y="3" width="7" height="7" rx="1.5"/><rect x="14" y="3" width="7" height="7" rx="1.5"/><rect x="3" y="14" width="7" height="7" rx="1.5"/><rect x="14" y="14" width="7" height="7" rx="1.5"/>',
  trophy: '<path d="M8 21h8M12 17v4M7 4h10v5a5 5 0 0 1-10 0V4zM7 6H4v2a3 3 0 0 0 3 3M17 6h3v2a3 3 0 0 1-3 3"/>',
  clock: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
  database: '<ellipse cx="12" cy="5" rx="8" ry="3"/><path d="M4 5v6c0 1.7 3.6 3 8 3s8-1.3 8-3V5M4 11v6c0 1.7 3.6 3 8 3s8-1.3 8-3v-6"/>',
  play: '<path d="M8 5l11 7-11 7V5z"/>',
  crown: '<path d="M3 7l4.5 4L12 4l4.5 7L21 7l-2 11H5L3 7z"/>',
  target: '<circle cx="12" cy="12" r="9"/><circle cx="12" cy="12" r="5"/><circle cx="12" cy="12" r="1"/>',
  coins: '<circle cx="8.5" cy="8.5" r="5.5"/><path d="M15.5 8.2A5.5 5.5 0 1 1 8 15.5M8.5 6v5M10.5 8.5h-4"/>',
  book: '<path d="M4 19.5A2.5 2.5 0 0 1 6.5 17H20V3H6.5A2.5 2.5 0 0 0 4 5.5v14zM4 19.5A2.5 2.5 0 0 0 6.5 22H20v-5"/>',
  map: '<path d="M3 6l6-3 6 3 6-3v15l-6 3-6-3-6 3V6zM9 3v15M15 6v15"/>',
  sword: '<path d="M14.5 17.5L3 6V3h3l11.5 11.5M13 19l6-6M16 16l4 4M19 21l2-2"/>',
  wifi: '<path d="M5 12.5a10 10 0 0 1 14 0M8.5 16a5 5 0 0 1 7 0M12 19.5h.01M2 9a15 15 0 0 1 20 0"/>',
  armor: '<path d="M8 3l4 2 4-2 4 3-2 4-2-1v12H8V9l-2 1-2-4 4-3z"/>',
  portrait: '<circle cx="12" cy="8" r="4"/><path d="M4 21a8 8 0 0 1 16 0"/>',
  chevronRight: '<path d="M9 6l6 6-6 6"/>',
  sort: '<path d="M8 4v16M4 8l4-4 4 4M16 20V4M12 16l4 4 4-4"/>',
};

export function icon(name, size = 18, extraClass = "") {
  const markup = ICONS[name] || ICONS.info;
  const template = document.createElement("template");
  template.innerHTML =
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="${size}" height="${size}" fill="none" ` +
    `stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" ` +
    `class="ui-icon ${extraClass}">${markup}</svg>`;
  return template.content.firstElementChild;
}

function appendChildren(el, children) {
  for (const child of children) {
    if (child === null || child === undefined || child === false || child === true) continue;
    if (Array.isArray(child)) appendChildren(el, child);
    else if (child instanceof Node) el.appendChild(child);
    else el.appendChild(document.createTextNode(String(child)));
  }
}

/**
 * Hyperscript-style element builder.
 * Keys: class, text, html (trusted static strings only!), style object, dataset object,
 * on<Event> function, aria-* / data-* attributes, regular DOM properties.
 */
export function h(tag, attrs = null, ...children) {
  const el = document.createElement(tag);
  if (attrs) {
    for (const [key, value] of Object.entries(attrs)) {
      if (value === null || value === undefined || value === false) continue;
      if (key === "class" || key === "className") {
        el.className = Array.isArray(value) ? value.filter(Boolean).join(" ") : String(value);
      } else if (key === "text") {
        el.textContent = String(value);
      } else if (key === "html") {
        el.innerHTML = value;
      } else if (key === "style" && typeof value === "object") {
        for (const [prop, val] of Object.entries(value)) {
          if (val === null || val === undefined) continue;
          if (prop.startsWith("--")) el.style.setProperty(prop, String(val));
          else el.style[prop] = String(val);
        }
      } else if (key === "dataset" && typeof value === "object") {
        for (const [prop, val] of Object.entries(value)) {
          if (val !== null && val !== undefined) el.dataset[prop] = String(val);
        }
      } else if (key === "ref" && typeof value === "function") {
        value(el);
      } else if (/^on[A-Z]/.test(key) && typeof value === "function") {
        el.addEventListener(key.slice(2).toLowerCase(), value);
      } else if (key.startsWith("aria-") || key.startsWith("data-") || key === "role" || key === "for" || key === "list" || key === "popover") {
        el.setAttribute(key, value === true ? "" : String(value));
      } else if (key in el) {
        try {
          el[key] = value;
        } catch {
          el.setAttribute(key, String(value));
        }
      } else {
        el.setAttribute(key, value === true ? "" : String(value));
      }
    }
  }
  appendChildren(el, children);
  return el;
}

export function clear(el) {
  while (el && el.firstChild) el.removeChild(el.firstChild);
  return el;
}

export function replace(el, ...children) {
  clear(el);
  appendChildren(el, children);
  return el;
}

export function qs(selector, root = document) {
  return root.querySelector(selector);
}

export function qsa(selector, root = document) {
  return [...root.querySelectorAll(selector)];
}

export function debounce(fn, wait = 180) {
  let timer = null;
  const wrapped = (...args) => {
    clearTimeout(timer);
    timer = setTimeout(() => fn(...args), wait);
  };
  wrapped.cancel = () => clearTimeout(timer);
  return wrapped;
}

// ----------------------------------------------------------------------- tooltip
let tooltipEl = null;
let tooltipOwner = null;

function ensureTooltip() {
  if (!tooltipEl) tooltipEl = document.getElementById("tooltip-root");
  return tooltipEl;
}

function positionTooltip(owner) {
  const tip = ensureTooltip();
  if (!tip || tip.hidden || !owner) return;
  const rect = owner.getBoundingClientRect();
  const tipRect = tip.getBoundingClientRect();
  const vw = window.innerWidth;
  const vh = window.innerHeight;
  const gap = 9;
  let left = rect.left + rect.width / 2 - tipRect.width / 2;
  left = Math.max(8, Math.min(vw - tipRect.width - 8, left));
  let top = rect.top - tipRect.height - gap;
  if (top < 8) top = rect.bottom + gap;
  if (top + tipRect.height > vh - 8) top = Math.max(8, vh - tipRect.height - 8);
  tip.style.left = `${Math.round(left)}px`;
  tip.style.top = `${Math.round(top)}px`;
}

function showTooltip(owner) {
  const builder = owner.__tooltipBuilder;
  if (!builder) return;
  const tip = ensureTooltip();
  if (!tip) return;
  let content;
  try {
    content = typeof builder === "function" ? builder() : builder;
  } catch (error) {
    console.error("Tooltip builder failed", error);
    return;
  }
  if (!content) return;
  clear(tip);
  if (content instanceof Node) tip.appendChild(content);
  else tip.textContent = String(content);
  tip.hidden = false;
  tooltipOwner = owner;
  positionTooltip(owner);
}

export function hideTooltip() {
  const tip = ensureTooltip();
  if (!tip) return;
  tip.hidden = true;
  tooltipOwner = null;
}

export function attachTooltip(el, builder) {
  el.__tooltipBuilder = builder;
  el.addEventListener("mouseenter", () => showTooltip(el));
  el.addEventListener("mouseleave", () => {
    if (tooltipOwner === el) hideTooltip();
  });
  el.addEventListener("focus", () => showTooltip(el));
  el.addEventListener("blur", () => {
    if (tooltipOwner === el) hideTooltip();
  });
  el.addEventListener("click", hideTooltip);
  el.addEventListener("keydown", (event) => {
    if (event.key === "Escape") hideTooltip();
  });
  return el;
}

export function tooltipBox({ title, rows = [], note = null, footer = null, wikiHref = null }) {
  const box = h("div", { class: "tt-content" });
  if (title) box.appendChild(h("div", { class: "tt-title", text: title }));
  if (rows.length) {
    if (title) box.appendChild(h("div", { class: "tt-sep" }));
    for (const row of rows) {
      const label = Array.isArray(row) ? row[0] : row.label;
      const value = Array.isArray(row) ? row[1] : row.value;
      box.appendChild(h("div", { class: "tt-row" }, h("span", { class: "tt-label", text: label }), h("span", { class: "tt-value", text: value })));
    }
  }
  if (note) box.appendChild(h("div", { class: "tt-muted", text: note }));
  if (wikiHref) {
    box.appendChild(
      h("div", { class: "tt-muted" }, h("a", { class: "tt-wiki", href: wikiHref, target: "_blank", rel: "noopener noreferrer" }, "View on OSRS Wiki ↗")),
    );
  }
  if (footer) {
    box.appendChild(h("div", { class: "tt-sep" }));
    box.appendChild(footer);
  }
  return box;
}

window.addEventListener("scroll", hideTooltip, true);
window.addEventListener("resize", hideTooltip);
document.addEventListener("keydown", (event) => {
  if (event.key === "Escape") hideTooltip();
});

// ------------------------------------------------------------------------- toast
export function toast(message, kind = "info", timeout = 3000) {
  const root = document.getElementById("toast-root");
  if (!root) return;
  const node = h(
    "div",
    { class: `toast${kind === "error" ? " is-error" : kind === "success" ? " is-success" : ""}`, role: "status" },
    icon(kind === "error" ? "info" : "check", 16),
    h("span", { text: String(message) }),
  );
  root.appendChild(node);
  while (root.children.length > 3) root.removeChild(root.firstElementChild);
  setTimeout(() => {
    node.style.opacity = "0";
    node.style.transform = "translateY(6px)";
    node.style.transition = "opacity .18s ease, transform .18s ease";
    setTimeout(() => node.remove(), 200);
  }, timeout);
}

// --------------------------------------------------------------------- clipboard
export async function copyText(text) {
  try {
    if (navigator.clipboard && window.isSecureContext) {
      await navigator.clipboard.writeText(text);
      return true;
    }
  } catch {
    // fall through to the legacy path
  }
  try {
    const area = document.createElement("textarea");
    area.value = text;
    area.setAttribute("readonly", "");
    area.style.position = "fixed";
    area.style.opacity = "0";
    document.body.appendChild(area);
    area.select();
    const ok = document.execCommand("copy");
    area.remove();
    return ok;
  } catch {
    return false;
  }
}

export async function copyWithToast(text, successMessage = "Copied to clipboard") {
  const ok = await copyText(text);
  toast(ok ? successMessage : "Could not copy — select the text and copy manually", ok ? "success" : "error");
  return ok;
}

// ------------------------------------------------------------------------- modal
let activeModal = null;

export function closeModal() {
  if (!activeModal) return;
  const { layer, onKey, previousFocus } = activeModal;
  activeModal = null;
  document.removeEventListener("keydown", onKey, true);
  layer.remove();
  if (previousFocus && typeof previousFocus.focus === "function") {
    try {
      previousFocus.focus({ preventScroll: true });
    } catch {
      // ignore
    }
  }
}

export function openModal({ title, content, actions = [], eyebrow = null, labelledBy = "modal-title" }) {
  closeModal();
  const previousFocus = document.activeElement;
  const overlay = document.getElementById("overlay-root") || document.body;
  const closeBtn = h("button", { class: "icon-btn modal-close", type: "button", "aria-label": "Close dialog", onClick: closeModal }, icon("close", 16));
  const body = h("div", { class: "modal-body" }, content);
  const card = h(
    "div",
    { class: "modal-card", role: "dialog", "aria-modal": "true", "aria-labelledby": labelledBy },
    h(
      "div",
      { class: "modal-head" },
      h("div", null, eyebrow ? h("div", { class: "drawer-eyebrow", text: eyebrow }) : null, h("h2", { class: "modal-title", id: labelledBy, text: title })),
      closeBtn,
    ),
    body,
    actions.length
      ? h(
          "div",
          { class: "modal-foot" },
          actions.map((action) =>
            h("button", {
              class: `btn ${action.variant === "primary" ? "btn-primary" : ""}`,
              type: "button",
              text: action.label,
              onClick: () => {
                const result = action.onClick ? action.onClick() : undefined;
                if (result !== false) closeModal();
              },
            }),
          ),
        )
      : null,
  );
  const layer = h(
    "div",
    {
      class: "modal-layer",
      onMousedown: (event) => {
        if (event.target === event.currentTarget) closeModal();
      },
    },
    card,
  );
  const onKey = (event) => {
    if (event.key === "Escape") {
      event.preventDefault();
      event.stopPropagation();
      closeModal();
    }
  };
  document.addEventListener("keydown", onKey, true);
  overlay.appendChild(layer);
  activeModal = { layer, onKey, previousFocus };
  closeBtn.focus({ preventScroll: true });
  return { close: closeModal, element: card, body };
}

export function modalOpen() {
  return Boolean(activeModal);
}
