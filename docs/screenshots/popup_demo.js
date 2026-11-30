// SPDX-License-Identifier: MIT
// The extension popup on demo data, for docs/screenshots: a stand-in for the browser's API.
"use strict";
(() => {
  const msgs = window.DEMO_MESSAGES || {};
  const apps = [
    ["YouTube", "com.google.android.youtube.tv"], ["Netflix", "com.netflix.ninja"],
    ["Prime Video", "com.amazon.amazonvideo.livingroom"], ["VLC", "org.videolan.vlc"]].map(([name, pkg]) => ({ name, pkg }));
  const status = {
    ok: true, catt: true, panel: "idle", volume: 40, cast_volume: false,
    device: { name: "Living room", ip: "192.0.2.20" },
    devices: [{ name: "Living room", ip: "192.0.2.20" }, { name: "Bedroom", ip: "100.64.0.21" }],
    remote: { paired: true, ready: true, on: true, app: "YouTube", pkg: "com.google.android.youtube.tv" },
    tv_apps: apps,
  };
  const answers = {
    status, action: status, recent: { recent: [], keep: true }, ytAllowed: { allowed: true, dismissed: true },
    probe: { tab: { title: "Big Buck Bunny", url: "https://vimeo.com/1084537" } },
  };
  const api = {
    i18n: {
      getMessage: (k, subs) => {
        const m = msgs[k];
        if (!m) return "";
        let s = m.message;
        (subs || []).forEach((v, i) => { s = s.split("$" + (i + 1)).join(v); });
        if (m.placeholders) for (const [n, p] of Object.entries(m.placeholders)) s = s.split("$" + n.toUpperCase() + "$").join(p.content.replace(/\$(\d)/, (_, d) => (subs || [])[d - 1] ?? ""));
        return s;
      },
      getUILanguage: () => "en",
    },
    runtime: { sendMessage: async (m) => answers[m.type] ?? null, openOptionsPage() {} },
    commands: { getAll: async () => [{ name: "cast-tab", shortcut: "Alt+Shift+C" }] },
    permissions: { request: async () => true },
    storage: { local: { get: async () => ({ ytOfferDismissed: true }), set: async () => {} } },
  };
  globalThis.chrome = api;
})();
