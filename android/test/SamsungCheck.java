// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import java.util.List;
import java.util.Map;

/** JVM self-check of a Samsung TV's app messages (SamsungProto.java), no TV needed:
 *    cd android && javac -d build/check src/app/fling/WebOsProto.java src/app/fling/SamsungProto.java \
 *      test/SamsungCheck.java && java -ea -cp build/check app.fling.SamsungCheck
 *  The same cases as desktop/tests/test_samsung_apps.py. It checks the text only: what a real
 *  TV does with it is not checked here. */
public final class SamsungCheck {
    // one line CI reads (.github/workflows/tests.yml): name, checks run, failures
    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("CHECKS SamsungCheck " + SamsungCheck.checks + " " + SamsungCheck.failures)));
    }

    private static int failures, checks;

    public static void main(String[] a) {
        request();
        answer();
        links();
        launch();
        System.out.println(failures == 0 ? "SamsungCheck: all " + checks + " checks passed" : "SamsungCheck: " + failures + " of " + checks + " FAILED");
        if (failures != 0) System.exit(1);
    }

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) { failures++; System.out.println("FAILED: " + what); }
    }

    private static void eq(String what, Object got, Object want) {
        check(what + " — got " + got + ", want " + want, want == null ? got == null : want.equals(got));
    }

    private static Map<String, Object> obj(Object o) { return WebOsProto.Json.obj(o); }

    private static void request() {
        eq("request text", SamsungProto.appsRequest(),
                "{\"method\":\"ms.channel.emit\",\"params\":{\"event\":\"ed.installedApp.get\",\"to\":\"host\"}}");
    }

    private static void answer() {
        String text = "{\"event\":\"ed.installedApp.get\",\"from\":\"host\",\"data\":{\"data\":["
                + "{\"appId\":\"111299001912\",\"app_type\":2,\"icon\":\"/opt/share/webappservice/apps_icon/FirstScreen/111299001912/250x250.png\",\"is_lock\":0,\"name\":\"YouTube\"},"
                + "{\"appId\":\"org.tizen.browser\",\"app_type\":4,\"name\":\"Internet\"},"
                + "{\"appId\":\"vYmY3ACVaa.emby\",\"name\":\" emby \"},"
                + "{\"app_type\":2,\"name\":\"No id\"},"
                + "{\"appId\":\"3201907018807\",\"app_type\":2},"
                + "{\"appId\":\"3201907018807\",\"app_type\":2,\"name\":\"\"},"
                + "{\"appId\":\"bad id;rm\",\"app_type\":2,\"name\":\"Bad id\"},"
                + "\"junk\","
                + "{\"appId\":\"3201606009684\",\"app_type\":\"2\",\"name\":\"Spotify\"}"
                + "]}}";
        List<String[]> apps = SamsungProto.apps(text);
        check("answer parsed", apps != null);
        eq("answer: entries without an id or a name are skipped", apps.size(), 4);
        eq("answer name", apps.get(0)[0], "YouTube");
        eq("answer id", apps.get(0)[1], "111299001912");
        eq("answer type", apps.get(0)[2], "2");
        eq("answer type 4", apps.get(1)[1] + ":" + apps.get(1)[2], "org.tizen.browser:4");
        eq("answer name trimmed", apps.get(2)[0], "emby");
        eq("answer without app_type", apps.get(2)[2], "2");
        eq("answer app_type as text", apps.get(3)[1] + ":" + apps.get(3)[2], "3201606009684:2");
        eq("answer to a tile link", SamsungProto.link(apps.get(1)[1], Integer.parseInt(apps.get(1)[2])), "tizen:org.tizen.browser:4");

        check("another event", SamsungProto.apps("{\"event\":\"ms.channel.connect\",\"data\":{\"id\":\"x\"}}") == null);
        check("not JSON", SamsungProto.apps("ed.installedApp.get") == null);
        check("null text", SamsungProto.apps(null) == null);
        eq("answer without a list", SamsungProto.apps("{\"event\":\"ed.installedApp.get\",\"data\":{}}").size(), 0);
        eq("answer with text for data", SamsungProto.apps("{\"event\":\"ed.installedApp.get\",\"data\":\"x\"}").size(), 0);
        eq("answer with an odd app_type", SamsungProto.apps("{\"event\":\"ed.installedApp.get\",\"data\":{\"data\":["
                + "{\"appId\":\"a\",\"name\":\"A\",\"app_type\":-7}]}}").get(0)[2], "2");
    }

    private static void links() {
        String[][] good = {{"111299001912", "2"}, {"org.tizen.browser", "4"}, {"3201907018807", "2"}, {"vYmY3ACVaa.emby", "2"}};
        for (String[] g : good) {
            String[] back = SamsungProto.parseLink(SamsungProto.link(g[0], Integer.parseInt(g[1])));
            check("round trip " + g[0], back != null && back[0].equals(g[0]) && back[1].equals(g[1]));
        }
        eq("link text", SamsungProto.link("org.tizen.browser", 4), "tizen:org.tizen.browser:4");
        String[] bare = SamsungProto.parseLink("tizen:111299001912");
        check("type defaults to 2", bare != null && bare[0].equals("111299001912") && bare[1].equals("2"));
        eq("no type given", SamsungProto.link("111299001912", 0), "tizen:111299001912:2");
        String[] odd = SamsungProto.parseLink("tizen:111299001912:x");
        check("a type that is not a number is 2", odd != null && odd[0].equals("111299001912") && odd[1].equals("2"));
        StringBuilder max = new StringBuilder(), over = new StringBuilder();
        for (int i = 0; i < 120; i++) max.append('x');
        over.append(max).append('x');
        check("an id of 120 characters", SamsungProto.parseLink("tizen:" + max + ":2") != null);
        for (String bad : new String[]{null, "", "netflix://", "https://example.com", "tizen:", "tizen::2", "tizen:a b:2",
                "tizen:" + over + ":2", "tizen:id;rm:2", "tizen:a:b:2", "tizen:a/b", "tizen:a\"b:2", "Tizen:abc:2",
                "vnd.youtube.launch://", "market://launch?id=tizen:abc"})
            check("refused: " + bad, SamsungProto.parseLink(bad) == null);
    }

    private static void launch() {
        eq("launch text", SamsungProto.launch("vYmY3ACVaa.emby", 2, ""),
                "{\"method\":\"ms.channel.emit\",\"params\":{\"event\":\"ed.apps.launch\",\"to\":\"host\","
                        + "\"data\":{\"appId\":\"vYmY3ACVaa.emby\",\"action_type\":\"DEEP_LINK\",\"metaTag\":\"\"}}}");
        Map<String, Object> m = obj(WebOsProto.Json.parse(SamsungProto.launch("org.tizen.browser", 4, "https://example.com/?a=\"b\"")));
        Map<String, Object> p = obj(m.get("params")), d = obj(p.get("data"));
        eq("launch method", m.get("method"), "ms.channel.emit");
        eq("launch event", p.get("event"), "ed.apps.launch");
        eq("launch to", p.get("to"), "host");
        eq("launch id", d.get("appId"), "org.tizen.browser");
        eq("launch type 4", d.get("action_type"), "NATIVE_LAUNCH");
        eq("launch meta", d.get("metaTag"), "https://example.com/?a=\"b\"");
        eq("launch type 2", obj(obj(obj(WebOsProto.Json.parse(SamsungProto.launch("111299001912", 2, null))).get("params")).get("data"))
                .get("action_type"), "DEEP_LINK");
        eq("launch without meta", obj(obj(obj(WebOsProto.Json.parse(SamsungProto.launch("111299001912", 2, null))).get("params")).get("data"))
                .get("metaTag"), "");
        String[] tile = SamsungProto.parseLink("tizen:org.tizen.browser:4");
        check("a tile opens that very app", SamsungProto.launch(tile[0], Integer.parseInt(tile[1]), "")
                .contains("\"appId\":\"org.tizen.browser\",\"action_type\":\"NATIVE_LAUNCH\""));
    }
}
