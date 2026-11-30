// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/** Every TV system with its own network remote (TvLink), in one place. An address belongs to
 *  at most one of them: of() asks them in a fixed order, and a system that has just recognised
 *  an address as its own TV makes the others forget it (the router gave it to another TV). */
final class TvLinks {
    final SamsungLink samsung;
    final WebOs webos;
    final Roku roku;
    final PhilipsTv philips;
    final Viera viera;
    private final TvLink[] all;

    TvLinks(Context ctx, TvLink.Listener l) {
        samsung = new SamsungLink(ctx, l, h -> claimed(0, h));
        webos = new WebOs(ctx, l, h -> claimed(1, h));
        roku = new Roku(ctx, l, h -> claimed(2, h));
        philips = new PhilipsTv(ctx, l, h -> claimed(3, h));
        viera = new Viera(ctx, l, h -> claimed(4, h));
        all = new TvLink[]{samsung, webos, roku, philips, viera};   // a new TV system: one more line here
    }

    TvLink[] all() { return all; }

    /** The system this address belongs to, or null (Android TV, Cast, anything else). */
    TvLink of(String host) {
        if (host == null) return null;
        for (TvLink k : all) if (k.handles(host)) return k;
        return null;
    }

    private void claimed(int by, String host) {
        TvLink[] a = all;
        if (a == null) return;                             // still being built
        for (int i = 0; i < a.length; i++)
            if (i != by && a[i].handles(host)) a[i].forget(host);
    }

    /** The TVs every system has seen before; no address twice. */
    List<Discovery.Device> known() {
        List<Discovery.Device> out = new ArrayList<>();
        for (TvLink k : all)
            for (Discovery.Device d : k.known()) {
                boolean seen = false;
                for (Discovery.Device o : out) if (o.host.equals(d.host)) seen = true;
                if (!seen) out.add(d);
            }
        return out;
    }

    void discover(Runnable changed) { for (TvLink k : all) k.discover(changed); }

    /** A TV added by address: the first system that recognises it keeps it. Slow: off the main thread. */
    boolean probe(String host) {
        TvLink had = of(host);                             // its own system first: it renews what it knows
        if (had != null && had.probe(host)) return true;
        for (TvLink k : all) if (k != had && k.probe(host)) return true;
        return had != null;
    }

    void disconnect() { for (TvLink k : all) k.disconnect(); }
}
