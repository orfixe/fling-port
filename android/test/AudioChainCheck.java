// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

/** JVM self-check of which device gets the volume (AudioChain.java), no device needed:
 *    cd android && javac -d build/check src/app/fling/AudioChain.java test/AudioChainCheck.java \
 *      && java -ea -cp build/check app.fling.AudioChainCheck
 *  One case per set of devices: an Android TV alone, a box on a network TV, on a TV over HDMI-CEC
 *  only, on a receiver / soundbar, a box whose volume is fixed, a network TV alone. */
public final class AudioChainCheck {
    // one line CI reads (.github/workflows/tests.yml): name, checks run, failures
    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("CHECKS AudioChainCheck " + AudioChainCheck.checks + " " + AudioChainCheck.failures)));
    }

    private static int failures, checks;

    public static void main(String[] a) {
        tvAlone();
        boxOnNetworkTv();
        boxOnCecTv();
        boxOnReceiver();
        fixedBox();
        direct();
        System.out.println(failures == 0 ? "AudioChainCheck: all " + checks + " checks passed" : "AudioChainCheck: " + failures + " of " + checks + " FAILED");
        if (failures != 0) System.exit(1);
    }

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) { failures++; System.out.println("FAILED: " + what); }
    }

    private static void eq(String what, Object got, Object want) {
        check(what + " — got " + got + ", want " + want, want == null ? got == null : want.equals(got));
    }

    private static AudioChain.Facts box(int level, int max) {
        AudioChain.Facts f = new AudioChain.Facts();
        f.selfName = "Demo Box";
        f.selfLevel = level;
        f.selfMax = max;
        return f;
    }

    private static String kinds(AudioChain c) {
        StringBuilder s = new StringBuilder();
        for (AudioChain.Hop h : c.hops) s.append(s.length() == 0 ? "" : ",").append(new String[]{"self", "box", "tv", "avr"}[h.kind]);
        return s.toString();
    }

    /** 1. An Android TV / Google TV itself: its own level, nothing else. */
    private static void tvAlone() {
        AudioChain.Facts f = box(20, 100);
        f.selfName = "Demo TV";
        f.selfIsTv = true;
        f.tv = true;                                   // its own CEC line at address 0: still itself
        AudioChain c = AudioChain.decide(f);
        eq("tv alone: hops", kinds(c), "self");
        check("tv alone: slider", c.main.known() && c.main.pct() == 20);
        eq("tv alone: via", c.main.via, AudioChain.VIA_DEVICE);
        f.selfLevel = -1;
        check("tv alone, no level: keys", !AudioChain.decide(f).main.known());
        // an Android TV with a soundbar in System Audio: the soundbar is the main one, the TV's keys reach it
        f = box(30, 100);
        f.selfIsTv = true;
        f.avr = f.avrActive = true;
        f.avrName = "Demo Bar";
        c = AudioChain.decide(f);
        eq("tv + soundbar: hops", kinds(c), "avr,self");
        eq("tv + soundbar: via the TV", c.main.via, AudioChain.VIA_DEVICE);
        check("tv + soundbar: keys", !c.main.known());
        eq("tv + soundbar: name", c.main.name, "Demo Bar");
        // nothing known at all (no ADB, no CEC): the device itself
        c = AudioChain.decide(box(-1, -1));
        eq("unknown device: itself", kinds(c), "self");
    }

    /** 2. A box on a TV with a network remote: the TV's slider; the box a tap away. */
    private static void boxOnNetworkTv() {
        AudioChain.Facts f = box(15, 15);
        f.tv = true;
        f.tvName = "Demo TV";
        f.tvHost = "192.0.2.10";
        f.tvLevel = 23;
        AudioChain c = AudioChain.decide(f);
        eq("net tv: hops", kinds(c), "tv,box");
        eq("net tv: via", c.main.via, AudioChain.VIA_NET);
        eq("net tv: host", c.main.host, "192.0.2.10");
        check("net tv: slider", c.main.known() && c.main.pct() == 23);
        check("net tv: box at top stays closed", !c.autoOpen());
        f.selfLevel = 9;
        c = AudioChain.decide(f);
        check("net tv: box below top opens by itself", c.autoOpen());
        eq("net tv: box level", c.of(AudioChain.BOX).level, 9);
        // a Roku TV: keys only (no level), the box still a tap away
        f.tvLevel = -1;
        c = AudioChain.decide(f);
        eq("keys-only tv: hops", kinds(c), "tv,box");
        check("keys-only tv: keys", !c.main.known());
        eq("keys-only tv: via", c.main.via, AudioChain.VIA_NET);
        // the box's own level unknown (no ADB): just the TV
        c = AudioChain.decide(withTv(box(-1, -1)));
        eq("net tv, box unknown", kinds(c), "tv");
    }

    private static AudioChain.Facts withTv(AudioChain.Facts f) {
        f.tv = true;
        f.tvName = "Demo TV";
        f.tvHost = "192.0.2.10";
        f.tvLevel = 40;
        return f;
    }

    /** 3. A box on a TV reached over HDMI-CEC only. */
    private static void boxOnCecTv() {
        AudioChain.Facts f = box(15, 15);
        f.tv = true;
        f.tvName = "Demo TV";
        // the box keeps its keys (no forwarding): only the box's own level can be changed
        AudioChain c = AudioChain.decide(f);
        eq("cec tv, no forwarding: hops", kinds(c), "box");
        check("cec tv, no forwarding: box slider", c.main.known());
        // the box passes its keys on: the TV's keys through the box, no box slider
        f.selfFixed = true;
        c = AudioChain.decide(f);
        eq("cec tv, forwarding: hops", kinds(c), "tv");
        eq("cec tv, forwarding: via the box", c.main.via, AudioChain.VIA_DEVICE);
        check("cec tv, forwarding: keys", !c.main.known());
        eq("cec tv, forwarding: name", c.main.name, "Demo TV");
    }

    /** 4. A box on a receiver / soundbar in System Audio. */
    private static void boxOnReceiver() {
        AudioChain.Facts f = withTv(box(15, 15));
        f.avr = f.avrActive = true;
        f.avrName = "Demo AVR";
        // over HDMI-CEC only, the box passes its keys on: the receiver's keys; TV and box a tap away (box: fixed)
        f.selfFixed = true;
        AudioChain c = AudioChain.decide(f);
        eq("avr via cec: hops", kinds(c), "avr,tv");
        eq("avr via cec: via the box", c.main.via, AudioChain.VIA_DEVICE);
        check("avr via cec: keys", !c.main.known());
        // the receiver on the network with a level: its slider; the TV's and the box's levels under it
        f.selfFixed = false;
        f.avrHost = "192.0.2.20";
        f.avrLevel = 35;
        c = AudioChain.decide(f);
        eq("avr on net: hops", kinds(c), "avr,tv,box");
        eq("avr on net: host", c.main.host, "192.0.2.20");
        check("avr on net: slider", c.main.known() && c.main.pct() == 35);
        // on the network, keys only
        f.avrLevel = -1;
        c = AudioChain.decide(f);
        eq("avr keys on net: via", c.main.via, AudioChain.VIA_NET);
        check("avr keys on net: keys", !c.main.known());
        // a receiver Flingport can't reach (CEC only, the box keeps its keys): the box, not the TV
        f.avrHost = null;
        c = AudioChain.decide(f);
        eq("avr unreachable: main", c.main.kind, AudioChain.BOX);
        check("avr unreachable: the TV isn't the main one", c.of(AudioChain.TV) == null || c.main.kind != AudioChain.TV);
        // a receiver on the bus that isn't playing (System Audio off): the TV as before
        f.avrActive = false;
        c = AudioChain.decide(f);
        eq("avr idle: main", c.main.kind, AudioChain.TV);
    }

    /** 5. A box with fixed volume: no box slider anywhere. */
    private static void fixedBox() {
        AudioChain.Facts f = withTv(box(15, 15));
        f.selfFixed = true;
        AudioChain c = AudioChain.decide(f);
        eq("fixed box + net tv", kinds(c), "tv");
        f = box(15, 15);
        f.selfFixed = true;
        c = AudioChain.decide(f);
        eq("fixed box alone", kinds(c), "self");
        check("fixed box alone: keys, no slider", !c.main.known());
    }

    /** 6. A network TV with no box: its slider only. */
    private static void direct() {
        AudioChain.Facts f = new AudioChain.Facts();
        f.direct = true;
        f.selfName = "Demo TV";
        f.selfLevel = 12;
        f.selfMax = 100;
        AudioChain c = AudioChain.decide(f);
        eq("direct: hops", kinds(c), "tv");
        check("direct: slider", c.main.known() && c.main.pct() == 12);
        f.selfLevel = -1;
        check("direct, no level: keys", !AudioChain.decide(f).main.known());
        check("direct: nothing under it", AudioChain.decide(f).others().isEmpty());
    }
}
