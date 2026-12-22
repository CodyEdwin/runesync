// Friendly full-page states for unknown profiles and fatal boot errors.

import { hrefForProfile } from "../router.js";
import { h, icon } from "../ui.js";

export function renderNotFound({ username, profiles = [] }) {
  const suggestions = profiles.slice(0, 5);
  return h(
    "div",
    { class: "error-view" },
    h(
      "div",
      { class: "error-card" },
      h("img", { src: "/runesync/assets/icons/question-mark.png", alt: "", width: 64, height: 64 }),
      h("div", { class: "drawer-eyebrow", text: "Profile not found" }),
      h("h1", { text: username ? `No profile for ${username}` : "Page not found" }),
      h("p", {
        text: username
          ? `Nothing has been synced under “${username}” on this machine yet. Open RuneLite with the RuneSync plugin and run a sync — or try one of the local profiles below.`
          : "That page doesn’t exist in RuneSync. Head back to the dashboard to pick a profile.",
      }),
      h(
        "div",
        { class: "error-actions" },
        h("a", { class: "btn btn-primary", href: "/runesync/", "data-link": true }, icon("arrowLeft", 15), "Back to dashboard"),
        suggestions.length ? null : h("a", { class: "btn", href: "/runesync/", "data-link": true }, icon("settings", 15), "Open Sync Setup from the home page"),
      ),
      suggestions.length
        ? h(
            "div",
            { class: "error-suggestions" },
            suggestions.map((profile) =>
              h("a", { class: "btn btn-sm", href: hrefForProfile(profile.username), "data-link": true }, h("img", { class: "account-icon account-icon--sm", src: "/runesync/assets/avatar.svg", alt: "" }), profile.username),
            ),
          )
        : null,
    ),
  );
}

export function renderFatal(error) {
  return h(
    "div",
    { class: "error-view" },
    h(
      "div",
      { class: "error-card" },
      h("img", { src: "/runesync/assets/logo.svg", alt: "", width: 64, height: 64 }),
      h("div", { class: "drawer-eyebrow", text: "Could not start RuneSync" }),
      h("h1", { text: "The RuneSync server did not answer" }),
      h("p", { text: error && error.message ? error.message : "An unexpected error occurred while loading the app." }),
      h(
        "div",
        { class: "error-actions" },
        h("button", { class: "btn btn-primary", type: "button", onClick: () => window.location.reload() }, icon("refresh", 15), "Reload page"),
      ),
    ),
  );
}
