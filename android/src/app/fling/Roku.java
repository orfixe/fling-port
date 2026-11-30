// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** Roku TVs (TCL, Hisense, Sharp, Philips and others sold as "Roku TV") and Roku boxes, over
 *  Roku's External Control Protocol: plain HTTP on port 8060 (NetTvProto has the requests).
 *  Keys, typing, the TV's own apps as tiles with their icons, a file or a stream by its URL in
 *  "Play on Roku". Nothing to pair; the TV's setting "Control by mobile apps" must allow it. */
final class Roku extends NetTv {
    private final Map<String, List<String[]>> appsOf = new ConcurrentHashMap<>();   // host → {name, id}
    private String live = "";                               // what textLive has typed so far

    Roku(Context ctx, Listener l, Consumer<String> claim) { super(ctx, l, claim); }

    @Override public String id() { return "roku"; }
    @Override public String tag() { return "Roku"; }
    @Override public String label() { return "Roku"; }
    @Override public int[] ports() { return new int[]{NetTvProto.ROKU_PORT}; }
    @Override String[] searchTargets() { return new String[]{NetTvProto.ROKU_ST}; }

    private static String at(String h, String path) { return "http://" + h + ":" + NetTvProto.ROKU_PORT + path; }

    @Override JSONObject identify(String h) throws Exception {
        String[] i = NetTvProto.rokuInfo(http("GET", at(h, "/query/device-info"), null, null, null, 2500));
        if (i == null) return null;
        return new JSONObject().put("name", i[0]).put("model", ("Roku " + i[1]).trim()).put("mac", i[2]);
    }

    private void post(String h, String path) throws IOException { http("POST", at(h, path), "", null, null, 4000); }

    @Override public void key(String h, int code) {
        if (code == Atv.POWER) {                            // a Roku TV; a box has no such key and ignores it
            send(h, () -> {
                try { post(h, NetTvProto.rokuKeyPath("Power")); }
                catch (Refused e) { throw e; }
                catch (IOException e) { wol(h); throw e; }   // deep sleep: only the network card listens
            });
            return;
        }
        String k = NetTvProto.rokuKey(code);
        if (k != null) send(h, () -> post(h, NetTvProto.rokuKeyPath(k)));
    }

    @Override public void powerOff(String h) { if (offOnce(h)) send(h, () -> post(h, NetTvProto.rokuKeyPath("PowerOff"))); }

    @Override public void wake(String h) {
        boolean sent = wol(h);
        send(h, () -> post(h, NetTvProto.rokuKeyPath("PowerOn")));
        if (!sent && !linked(h)) super.wake(h);
    }

    @Override public void text(String h, String s) {
        if (s == null || s.isEmpty()) return;
        send(h, () -> { for (int i = 0; i < s.length(); i += Character.charCount(s.codePointAt(i))) post(h, NetTvProto.rokuLit(s.codePointAt(i))); });
    }

    /** The field as typed: the TV has no "set the text", so only what changed at the end is sent. */
    @Override public void textLive(String h, String s) {
        if (s == null) return;
        send(h, () -> {
            int same = 0;
            while (same < live.length() && same < s.length() && live.charAt(same) == s.charAt(same)) same++;
            if (same > 0 && ((same < s.length() && Character.isLowSurrogate(s.charAt(same)))
                    || (same < live.length() && Character.isLowSurrogate(live.charAt(same))))) same--;   // never half a character
            int gone = live.codePointCount(same, live.length());
            String add = s.substring(same);
            live = s;
            for (int i = 0; i < gone; i++) post(h, NetTvProto.rokuKeyPath("Backspace"));
            for (int i = 0; i < add.length(); i += Character.charCount(add.codePointAt(i))) post(h, NetTvProto.rokuLit(add.codePointAt(i)));
        });
    }

    @Override public void launch(String h, String link) {
        String path = NetTvProto.rokuLaunch(link, list(h));
        if (path == null) { say(L.t("Этого приложения нет на ТВ.")); return; }
        live = "";
        send(h, () -> post(h, path));
    }

    @Override public void play(String h, String url, String title, String mime) throws IOException {
        post(h, NetTvProto.rokuPlay(url, title, mime));     // the caller is off the main thread
    }

    // ------------------------------------------------------------ the TV's apps

    @Override void opened(String h) {
        try {
            List<String[]> got = NetTvProto.rokuApps(http("GET", at(h, "/query/apps"), null, null, null, 4000));
            if (got.isEmpty()) return;
            JSONArray a = new JSONArray();
            for (String[] x : got) a.put(new JSONArray().put(x[0]).put(x[1]));
            prefs.edit().putString("apps_" + h, a.toString()).apply();
            appsOf.put(h, got);
            for (String[] x : got) TvIcons.put(ctx, x[1], x[0], null);       // their names, as the TV spells them
            l.onLink(this, "apps", "");
            int fetched = 0, tried = 0;
            for (String[] x : got) {
                if (TvIcons.icon(ctx, x[1]) != null) continue;
                if (++tried > 40) break;
                try {
                    if (TvIcons.put(ctx, x[1], x[0], httpBytes("GET", at(h, "/query/icon/" + x[1]), null, null, null, 4000, 1 << 20))) fetched++;
                } catch (Refused e) {
                    // no icon for this one
                } catch (IOException e) {
                    break;                                   // the TV is gone
                }
            }
            if (fetched > 0) l.onLink(this, "apps", "");
        } catch (Exception e) {
            Diag.log("roku", "apps: " + e.getMessage());
        }
    }

    private List<String[]> list(String h) {
        if (h == null) return new ArrayList<>();
        List<String[]> have = appsOf.get(h);
        if (have != null) return have;
        List<String[]> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString("apps_" + h, "[]"));
            for (int i = 0; i < a.length(); i++) out.add(new String[]{a.getJSONArray(i).getString(0), a.getJSONArray(i).getString(1)});
        } catch (Exception ignored) { out.clear(); }
        appsOf.put(h, out);
        return out;
    }

    /** The TV's own apps as tiles {name, link, id}, in the order of its home screen. */
    @Override public List<String[]> apps(String h) {
        List<String[]> out = new ArrayList<>();
        for (String[] x : list(h)) out.add(new String[]{x[0], "", x[1]});
        return out;
    }
}
