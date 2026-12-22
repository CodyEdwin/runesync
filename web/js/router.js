// Tiny History-API router for /, /<username>, /<username>/loot|bank|xp.

const TRACKER_SECTIONS = new Set(["loot", "bank", "xp"]);

export function parseLocation(location = window.location) {
  // Static builds (e.g. GitHub Pages under /runesync/) set window.__RUNESYNC_BASE__.
  const base = (typeof window !== "undefined" && window.__RUNESYNC_BASE__) || "";
  let pathname = location.pathname || "/";
  if (base && (pathname === base || pathname.startsWith(`${base}/`))) {
    pathname = pathname.slice(base.length) || "/";
  }
  const segments = pathname
    .split("/")
    .filter(Boolean)
    .map((part) => {
      try {
        return decodeURIComponent(part);
      } catch {
        return part;
      }
    });
  const params = new URLSearchParams(location.search);
  if (segments.length === 0) return { name: "home", username: null, section: null, params };
  const [username, section, ...rest] = segments;
  if (rest.length > 0) return { name: "not-found", username, section, params };
  if (!section) return { name: "profile", username, section: "profile", params };
  if (TRACKER_SECTIONS.has(section.toLowerCase())) {
    const normalized = section.toLowerCase();
    return { name: normalized, username, section: normalized, params };
  }
  return { name: "not-found", username, section, params };
}

export function hrefForProfile(username, section = "profile", params = null) {
  let href = `/${encodeURIComponent(username)}`;
  if (section && section !== "profile") href += `/${section}`;
  if (params) {
    // Caller may pass a URLSearchParams or a plain object.
    const search = params instanceof URLSearchParams ? params.toString() : new URLSearchParams(cleanParams(params)).toString();
    if (search) href += `?${search}`;
  }
  return href;
}

export function cleanParams(params) {
  const out = {};
  if (!params) return out;
  for (const [key, value] of Object.entries(params)) {
    if (value === null || value === undefined || value === "" || value === "0" && key === "ca-tier") continue;
    out[key] = String(value);
  }
  return out;
}

export function currentParamsObject() {
  const out = {};
  for (const [key, value] of new URLSearchParams(window.location.search).entries()) out[key] = value;
  return out;
}

export function navigate(href, { replace = false } = {}) {
  if (replace) window.history.replaceState(null, "", href);
  else window.history.pushState(null, "", href);
  window.dispatchEvent(new PopStateEvent("popstate", { state: null }));
}

/**
 * Update the current page's query string without triggering a re-render or
 * adding history entries. Used for tab/page/filter state.
 */
export function setQuery(params) {
  const url = new URL(window.location.href);
  const search = new URLSearchParams();
  for (const [key, value] of Object.entries(cleanParams(params))) search.set(key, value);
  const query = search.toString();
  url.search = query ? `?${query}` : "";
  window.history.replaceState(null, "", url.pathname + url.search + url.hash);
}

export function onRouteChange(callback) {
  const handler = () => callback(parseLocation());
  window.addEventListener("popstate", handler);
  return () => window.removeEventListener("popstate", handler);
}

export function installLinkHandler() {
  document.addEventListener("click", (event) => {
    if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
    const anchor = event.target instanceof Element ? event.target.closest("a[data-link]") : null;
    if (!anchor) return;
    const href = anchor.getAttribute("href");
    if (!href || !href.startsWith("/")) return;
    event.preventDefault();
    const base = (typeof window !== "undefined" && window.__RUNESYNC_BASE__) || "";
    let current = window.location.pathname;
    if (base && (current === base || current.startsWith(`${base}/`))) current = current.slice(base.length) || "/";
    if (href !== current + window.location.search) navigate(href);
  });
}
