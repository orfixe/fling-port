// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.os.SystemClock;
import android.content.Context;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Samsung (Samsung.java, untouched) as a TvLink: each call goes straight to it. What only a
 *  Samsung has (DLNA transport keys, Smart View mirroring, the TV behind a box) is still used
 *  through `sam` itself. */
final class SamsungLink implements TvLink {
    final Samsung sam;
    private final Consumer<String> claim;

    SamsungLink(Context ctx, Listener l, Consumer<String> claim) {
        this.claim = claim;
        sam = new Samsung(ctx, (state, message) -> l.onLink(this, state, message));
    }

    @Override public String id() { return "samsung"; }
    @Override public String tag() { return "Samsung Remote"; }
    @Override public String label() { return "Samsung · Smart View"; }
    @Override public String askText() { return L.t("Нажмите «Разрешить» на экране ТВ"); }
    @Override public int[] ports() { return new int[]{8002}; }

    @Override public List<Discovery.Device> known() { return sam.known(); }
    @Override public boolean handles(String host) { return sam.handles(host); }
    @Override public boolean allowed(String host) { return sam.hasToken(host); }
    @Override public boolean linked(String host) { return sam.linked(host); }

    @Override public boolean probe(String host) {
        if (!sam.probe(host)) return false;
        claim.accept(host);
        return true;
    }

    @Override public void discover(Runnable changed) {
        final Set<String> before = hosts();
        sam.discover(() -> {
            for (String h : hosts()) if (!before.contains(h)) claim.accept(h);   // new here: no other system keeps it
            if (changed != null) changed.run();
        });
    }

    private Set<String> hosts() {
        Set<String> s = new HashSet<>();
        for (Discovery.Device d : sam.known()) s.add(d.host);
        return s;
    }

    @Override public void forget(String host) { sam.forget(host); }
    @Override public void connect(String host) { sam.connect(host); }
    @Override public void disconnect() { sam.disconnect(); }
    @Override public void key(String host, int code) {
        sam.key(host, code);
        if (code == Atv.VOL_UP || code == Atv.VOL_DOWN || code == Atv.MUTE) volAt = SystemClock.elapsedRealtime() - VOL_FRESH + 500;
    }

    private static final long VOL_FRESH = 3000;
    private final ExecutorService volIo = Executors.newSingleThreadExecutor();
    private volatile String volHost;
    private volatile int vol = -1;
    private volatile long volAt;
    private volatile boolean volBusy;

    @Override public int volume(String host) {
        if (host == null || !sam.linked(host)) return -1;
        if (!host.equals(volHost)) { volHost = host; vol = -1; volAt = 0; }
        if (!volBusy && SystemClock.elapsedRealtime() - volAt > VOL_FRESH) {
            volBusy = true;
            volIo.execute(() -> {
                int v = TvAudio.samsungLevel(host);
                if (host.equals(volHost)) { vol = v; volAt = SystemClock.elapsedRealtime(); }
                volBusy = false;
            });
        }
        return vol;
    }

    @Override public void setVolume(String host, int level) {
        vol = level;
        volAt = SystemClock.elapsedRealtime();
        volIo.execute(() -> {
            try { TvAudio.samsungSet(host, level); }
            catch (Exception e) { Diag.log("samsung", "volume: " + e); volAt = 0; }
        });
    }
    @Override public void text(String host, String s) { sam.text(host, s); }
    @Override public void textLive(String host, String s) { sam.textLive(host, s); }
    @Override public void launch(String host, String link) { sam.launch(host, link); }
    @Override public void powerOff(String host) { sam.key(host, Atv.POWER); }   // the TV is on if it answers
    @Override public void wake(String host) { sam.wake(host); }
    @Override public void play(String host, String url, String title, String mime) throws Exception { sam.play(host, url, title, mime); }
}
