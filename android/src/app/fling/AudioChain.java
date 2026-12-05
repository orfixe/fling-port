// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Where the sound's loudness is set, for any set of devices: a box, its TV, an AV receiver or
 *  soundbar (as desktop/fling_tvaudio.py reads them). Plain Java, no Android: the screen only
 *  draws it, and android/test/AudioChainCheck.java checks the choices on a JVM.
 *
 *  One hop is the main one — the device that really sets the loudness and that Flingport can
 *  reach; the phone's volume keys and the main slider (or − 🔇 + when its level isn't known) go
 *  there. The others are a tap away under it. A box at its top isn't the main one when a TV or
 *  a receiver behind it can be reached: turning the box down only throws sound away. */
final class AudioChain {
    /** The device on screen itself (an Android TV, or a box with nothing reachable behind it),
     *  a box under its TV / receiver, the TV, the receiver or soundbar. */
    static final int SELF = 0, BOX = 1, TV = 2, AVR = 3;
    /** How − / + reach a hop: the device's own remote / ADB (the box forwards them over HDMI-CEC
     *  when the hop is behind it), the hop's own network remote (`host`), none. */
    static final int VIA_DEVICE = 0, VIA_NET = 1, VIA_NONE = 2;

    static final class Hop {
        final int kind, via;
        final String name, host;                   // host: its network address (VIA_NET), else null
        final int level, max;                      // level −1: not known (the keys, no slider)
        Hop(int kind, String name, String host, int via, int level, int max) {
            this.kind = kind; this.name = name; this.host = host; this.via = via; this.level = level; this.max = max;
        }
        boolean known() { return level >= 0 && max > 0; }
        /** The level as 0–100 for a slider, −1 when not known. */
        int pct() { return known() ? Math.round(Math.min(level, max) * 100f / max) : -1; }
        /** Below its top: a box here holds the sound of what's behind it down. */
        boolean low() { return known() && level < max; }
        @Override public String toString() { return kind + ":" + name + "@" + via + "=" + level + "/" + max; }
    }

    /** What is known about the devices; -1 / null: not known. */
    static final class Facts {
        /** The device on screen is a TV's own Android TV / Google TV (CEC type 0), not a box. */
        boolean selfIsTv;
        String selfName;
        int selfLevel = -1, selfMax = -1;
        /** The box passes its volume keys on over HDMI-CEC ("fixed volume": its own level can't change). */
        boolean selfFixed;
        /** The device on screen is a network TV itself (LG, Samsung, … with no box): its own remote. */
        boolean direct;
        /** A TV at CEC address 0 behind the box, or one found over the network for it. */
        boolean tv;
        String tvName, tvHost;                     // tvHost: its network remote for the volume, else null
        int tvLevel = -1;                          // 0–100 over the network
        /** An AV receiver / soundbar at CEC address 5, and the sound goes through it (System Audio). */
        boolean avr, avrActive;
        String avrName, avrHost;
        int avrLevel = -1;
    }

    final List<Hop> hops;                          // main first
    final Hop main;

    private AudioChain(List<Hop> hops) {
        this.hops = Collections.unmodifiableList(hops);
        this.main = hops.isEmpty() ? null : hops.get(0);
    }

    /** The hops under the main one, in the order they are listed. */
    List<Hop> others() { return hops.size() < 2 ? Collections.emptyList() : hops.subList(1, hops.size()); }

    /** The others' line opens by itself only when a box below its top holds the sound down. */
    boolean autoOpen() {
        for (Hop h : others()) if (h.kind == BOX && h.low()) return true;
        return false;
    }

    Hop of(int kind) {
        for (Hop h : hops) if (h.kind == kind) return h;
        return null;
    }

    static AudioChain decide(Facts f) {
        List<Hop> out = new ArrayList<>();
        if (f.direct) {                            // a network TV on its own: its level, else its keys
            out.add(new Hop(TV, f.selfName, null, VIA_DEVICE, f.selfLevel, f.selfLevel >= 0 ? Math.max(f.selfMax, 1) : -1));
            return new AudioChain(out);
        }
        boolean avrOn = f.avr && f.avrActive;
        if (f.selfIsTv || !f.tv && !avrOn) {
            // an Android TV itself, or a box with nothing known behind it: its own level. An
            // Android TV passes its volume keys to a receiver in System Audio itself.
            Hop self = new Hop(SELF, f.selfName, null, VIA_DEVICE, f.selfFixed ? -1 : f.selfLevel, f.selfMax);
            if (avrOn) {
                out.add(avr(f, true));
                if (self.known()) out.add(self);
            } else out.add(self);
            return new AudioChain(out);
        }
        Hop box = new Hop(BOX, f.selfName, null, VIA_DEVICE, f.selfLevel, f.selfMax);
        Hop tv = f.tvHost != null
                ? new Hop(TV, f.tvName, f.tvHost, VIA_NET, f.tvLevel, f.tvLevel >= 0 ? 100 : -1)
                : f.tv ? new Hop(TV, f.tvName, null, f.selfFixed ? VIA_DEVICE : VIA_NONE, -1, -1) : null;
        Hop main;
        if (avrOn && (f.avrHost != null || f.selfFixed)) main = avr(f, f.selfFixed);
        else if (avrOn) main = null;               // a receiver Flingport can't reach: the box is all there is
        else if (tv != null && tv.via != VIA_NONE) main = tv;
        else main = null;
        if (main == null) {                        // nothing behind the box to reach: the box's own volume
            out.add(new Hop(BOX, f.selfName, null, VIA_DEVICE, f.selfFixed ? -1 : f.selfLevel, f.selfMax));
            if (tv != null && tv.known()) out.add(tv);
            return new AudioChain(out);
        }
        out.add(main);
        if (main != tv && tv != null && tv.known()) out.add(tv);    // the TV's level stays a tap away
        if (!f.selfFixed && box.known()) out.add(box);                // a box that forwards its keys has no level of its own
        return new AudioChain(out);
    }

    private static Hop avr(Facts f, boolean viaDevice) {
        if (f.avrHost != null) return new Hop(AVR, f.avrName, f.avrHost, VIA_NET, f.avrLevel, f.avrLevel >= 0 ? 100 : -1);
        return new Hop(AVR, f.avrName, null, viaDevice ? VIA_DEVICE : VIA_NONE, -1, -1);
    }

    @Override public String toString() { return hops.toString(); }
}
