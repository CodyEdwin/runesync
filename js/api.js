// Local API client. All calls are same-origin GETs; the sync key never touches the browser.

export class ApiError extends Error {
  constructor(message, { status = 0, code = "error", field = null } = {}) {
    super(message);
    this.name = "ApiError";
    this.status = status;
    this.code = code;
    this.field = field;
  }
}

async function request(path, options = {}) {
  let response;
  try {
    response = await fetch(path, {
      credentials: "same-origin",
      headers: { Accept: "application/json", ...(options.headers || {}) },
      ...options,
    });
  } catch {
    throw new ApiError("Could not reach the local RuneSync server.", { code: "network_error" });
  }
  let payload = null;
  const contentType = response.headers.get("content-type") || "";
  if (contentType.includes("application/json")) {
    try {
      payload = await response.json();
    } catch {
      payload = null;
    }
  }
  if (!response.ok) {
    const message = (payload && (payload.error || payload.message)) || `Request failed (${response.status})`;
    throw new ApiError(message, {
      status: response.status,
      code: (payload && payload.code) || "http_error",
      field: payload && payload.field ? payload.field : null,
    });
  }
  return payload;
}

export function apiGet(path) {
  return request(path);
}

export function getProfiles(query) {
  const search = query ? `?q=${encodeURIComponent(query)}` : "";
  return apiGet(`/runesync/api/profiles${search}`);
}

export function getProfile(username) {
  return apiGet(`/runesync/api/profiles/${encodeURIComponent(username)}`);
}

export function getActivities(username, { limit = 20, cursor = null, types = [] } = {}) {
  const params = new URLSearchParams();
  params.set("limit", String(limit));
  if (cursor) params.set("cursor", String(cursor));
  if (types.length) params.set("types", types.join(","));
  return apiGet(`/runesync/api/profiles/${encodeURIComponent(username)}/activities?${params.toString()}`);
}

export function getHiscores(username) {
  return apiGet(`/runesync/api/profiles/${encodeURIComponent(username)}/hiscores`);
}

export function getSetup() {
  return apiGet("/runesync/api/setup");
}

export function getHealth() {
  return apiGet("/runesync/api/health");
}

export function getLoot(username, { source = null, events = 25 } = {}) {
  const params = new URLSearchParams();
  if (source) params.set("source", source);
  if (events) params.set("events", String(events));
  const query = params.toString();
  return apiGet(`/runesync/api/profiles/${encodeURIComponent(username)}/loot${query ? `?${query}` : ""}`);
}

export function getBank(username) {
  return apiGet(`/runesync/api/profiles/${encodeURIComponent(username)}/bank`);
}

export function getXp(username, range = "7d") {
  return apiGet(`/runesync/api/profiles/${encodeURIComponent(username)}/xp?range=${encodeURIComponent(range)}`);
}

export function refreshPrices() {
  return request("/runesync/api/prices/refresh", { method: "POST", headers: {} });
}
