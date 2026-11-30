// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Panasonic Viera TVs, over their network remote: UPnP SOAP on port 55000 (NetTvProto has the
 *  requests). Keys, the volume as a level, a file or a stream by its URL in the TV's player.
 *  Sets that ask for a code on the screen first (2018 and later) refuse these requests: Flingport
 *  says so and does nothing else there. The TV can't be turned on over the network. */
final class Viera extends NetTv {
    Viera(Context ctx, Listener l, Consumer<String> claim) { super(ctx, l, claim); }

    @Override public String id() { return "viera"; }
    @Override public String tag() { return "Panasonic Viera"; }
    @Override public String label() { return "Panasonic · Viera"; }
    @Override public int[] ports() { return new int[]{NetTvProto.VIERA_PORT}; }
    @Override String[] searchTargets() { return new String[]{NetTvProto.VIERA_NRC}; }

    private static String at(String h, String path) { return "http://" + h + ":" + NetTvProto.VIERA_PORT + path; }

    @Override JSONObject identify(String h) throws Exception {
        String[] i = NetTvProto.vieraInfo(http("GET", at(h, NetTvProto.VIERA_DESC), null, null, null, 2500));
        return i == null ? null : new JSONObject().put("name", i[0]).put("model", ("Panasonic " + i[1]).trim());
    }

    private String call(String h, String path, String[] soap) throws IOException {
        return http("POST", at(h, path), soap[1], "text/xml; charset=\"utf-8\"", new String[]{"SOAPACTION", soap[0]}, 4000);
    }

    private void readVolume(String h) {
        try {
            int v = NetTvProto.volumeOf(call(h, NetTvProto.VIERA_DMR_PATH, NetTvProto.getVolume()));
            if (v >= 0 && vol != v) { vol = v; l.onLink(this, "volume", ""); }
        } catch (Exception ignored) {}
    }

    @Override void opened(String h) { readVolume(h); }

    @Override public void key(String h, int code) {
        String k = NetTvProto.vieraKey(code);
        if (k == null) return;
        boolean volume = code == Atv.VOL_UP || code == Atv.VOL_DOWN || code == Atv.MUTE;
        send(h, () -> { call(h, NetTvProto.VIERA_NRC_PATH, NetTvProto.vieraSendKey(k)); if (volume) readVolume(h); });
    }

    /** Power is one key on this TV; it answers only while it is on, so this never turns it on. */
    @Override public void powerOff(String h) { if (offOnce(h)) key(h, Atv.POWER); }

    @Override public void wake(String h) { say(L.t("Этот ТВ не включается по сети")); }

    @Override public void setVolume(String h, int level) {
        final int v = Math.max(0, Math.min(100, level));
        if (linked(h)) vol = v;
        send(h, () -> call(h, NetTvProto.VIERA_DMR_PATH, NetTvProto.setVolume(v)));
    }

    @Override public void play(String h, String url, String title, String mime) throws IOException {
        call(h, NetTvProto.VIERA_DMR_PATH, NetTvProto.avSetUri(url, title, mime));   // the caller is off the main thread
        call(h, NetTvProto.VIERA_DMR_PATH, NetTvProto.avPlay());
    }

    /** No app list over this remote: an empty one, so the app doesn't ask for ADB. */
    @Override public List<String[]> apps(String h) { return new ArrayList<>(); }
}
