// Renders item icons: collection-log items from the bundled sprite atlas,
// everything else through the local /api/items/icon/<id>.png cache endpoint.

import { h } from "./ui.js";

let atlas = null;
let atlasUrl = "";

export function configureItemIcons(manifest) {
  atlas = manifest || null;
  if (atlas && atlas.atlas) {
    atlasUrl = /^https?:/.test(atlas.atlas) ? atlas.atlas : `/${String(atlas.atlas).replace(/^\/+/, "")}`;
  } else {
    atlasUrl = "";
  }
}

export function hasAtlasIcon(itemId) {
  return Boolean(atlas && atlas.icons && atlas.icons[String(itemId)]);
}

/**
 * Create an item icon element.
 * opts: { alt, className, title }
 */
export function itemIcon(itemId, size = 32, opts = {}) {
  const id = Number(itemId) || 0;
  const alt = opts.alt || `Item ${id}`;
  const extra = opts.className ? ` ${opts.className}` : "";
  const coords = atlas && atlas.icons ? atlas.icons[String(id)] : null;

  if (coords && atlasUrl) {
    const cellW = atlas.cellWidth || 36;
    const cellH = atlas.cellHeight || 32;
    const scale = size / cellW;
    const inner = h("span", {
      class: "item-icon-atlas-cell",
      style: {
        width: `${cellW}px`,
        height: `${cellH}px`,
        backgroundImage: `url("${atlasUrl}")`,
        backgroundPosition: `-${coords[0]}px -${coords[1]}px`,
        transform: `scale(${scale})`,
      },
    });
    return h(
      "span",
      {
        class: `item-icon item-icon--atlas${extra}`,
        role: "img",
        "aria-label": alt,
        title: opts.title || null,
        style: { width: `${size}px`, height: `${size}px` },
      },
      inner,
    );
  }

  const fallback = h("span", { class: "item-icon-fallback", "aria-hidden": "true", text: "?" });
  const img = h("img", {
    class: "item-icon-img",
    src: `/runesync/api/items/icon/${id}.png`,
    alt,
    width: size,
    height: size,
    loading: "lazy",
    decoding: "async",
    draggable: false,
    onError: () => {
      img.remove();
      wrapper.classList.add("is-missing");
    },
  });
  const wrapper = h(
    "span",
    {
      class: `item-icon item-icon--img${extra}`,
      style: { width: `${size}px`, height: `${size}px` },
    },
    fallback,
    img,
  );
  return wrapper;
}
