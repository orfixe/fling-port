// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import java.util.Arrays;

/** JVM self-check of the remote's saved layout (RemoteLayout.java), no phone needed:
 *    cd android && javac -d build/check src/app/fling/RemoteLayout.java test/LayoutCheck.java \
 *      && java -ea -cp build/check app.fling.LayoutCheck
 *  Whatever is saved — by an older or newer Flingport, or broken — loads into a layout with every
 *  block exactly once and only known blocks hidden. */
public final class LayoutCheck {
    // one line CI reads (.github/workflows/tests.yml): name, checks run, failures
    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("CHECKS LayoutCheck " + LayoutCheck.checks + " " + LayoutCheck.failures)));
    }

    private static int failures, checks;

    public static void main(String[] a) {
        RemoteLayout d = new RemoteLayout();
        check("default order", d.order.equals(RemoteLayout.BLOCKS));
        check("default shows all", d.hidden.isEmpty() && !d.linkAbove && d.cols == 0 && d.size == 1);

        for (String id : RemoteLayout.PRESETS) {
            RemoteLayout p = RemoteLayout.preset(id);
            check(id + " round trip", RemoteLayout.parse(p.toString()).toString().equals(p.toString()));
            check(id + " has every block", p.order.size() == RemoteLayout.BLOCKS.size() && p.order.containsAll(RemoteLayout.BLOCKS));
        }

        RemoteLayout x = RemoteLayout.parse("v9|order=type,ghost,apps,type,pad|hide=footer,credit,settings,help,tv,sleep|"
                + "link=above|cols=7|size=9|preset=weird|future=1");
        check("unknown blocks dropped, missing back", x.order.size() == RemoteLayout.BLOCKS.size() && x.order.containsAll(RemoteLayout.BLOCKS));
        check("kept order first", x.order.get(0).equals("type") || x.order.indexOf("type") < x.order.indexOf("pad"));
        check("locked things can't be hidden", x.hidden.equals(new java.util.LinkedHashSet<>(Arrays.asList("sleep"))));
        check("bad numbers to defaults", x.cols == 0 && x.size == 1 && x.linkAbove);
        check("unknown preset is custom", x.preset.equals("custom"));

        for (String junk : new String[]{null, "", "garbage", "{\"order\":[1,2]}", "v1|||==|order=", "v1|order=,,,|hide=,"}) {
            RemoteLayout j = RemoteLayout.parse(junk);
            check("junk " + junk, j.order.size() == RemoteLayout.BLOCKS.size() && j.order.containsAll(RemoteLayout.BLOCKS));
        }

        RemoteLayout m = new RemoteLayout();
        check("first can't go up", !m.move("apps", -1));
        check("moves down", m.move("apps", 1) && m.order.get(1).equals("apps") && m.preset.equals("custom"));
        check("last can't go down", !m.move(m.order.get(m.order.size() - 1), 1));
        m.setHidden("footer", true);
        check("setHidden ignores unknown", !m.hides("footer"));

        System.out.println(checks + " checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) { failures++; System.out.println("FAIL " + what); }
    }
}
