// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
package app.fling;

/** JVM self-check of the person's own remote keys (CustomKeys.java), no phone needed:
 *    cd android && javac -d build/check src/app/fling/CustomKeys.java test/CustomKeysCheck.java \
 *      && java -ea -cp build/check app.fling.CustomKeysCheck
 *  Saved keys come back exactly; names with ; and : survive; broken or unknown entries are dropped. */
public final class CustomKeysCheck {
    // one line CI reads (.github/workflows/tests.yml): name, checks run, failures
    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("CHECKS CustomKeysCheck " + CustomKeysCheck.checks + " " + CustomKeysCheck.failures)));
    }

    private static int failures, checks;

    public static void main(String[] a) {
        CustomKeys c = new CustomKeys();
        check("add key", c.add(new CustomKeys.Key("k", "85", "Пауза", "pause")));
        check("add app", c.add(new CustomKeys.Key("a", "com.netflix.ninja", "Netflix", "")));
        check("add text", c.add(new CustomKeys.Key("t", "a;b:c%d", "Па:роль;1", "")));
        check("add volume", c.add(new CustomKeys.Key("v", "20", "Тихо", "")));
        check("bad app refused", !c.add(new CustomKeys.Key("a", "not a package", "x", "")));
        check("a Samsung's own app is a key", CustomKeys.valid("a", "tizen:vYmY3ACVaa.emby:2"));
        check("a broken Samsung link is not", !CustomKeys.valid("a", "tizen:a b:2") && !CustomKeys.valid("a", "tizen:"));
        check("bad code refused", !c.add(new CustomKeys.Key("k", "-3", "x", "")));
        check("bad volume refused", !c.add(new CustomKeys.Key("v", "101", "x", "")));
        check("unknown kind refused", !c.add(new CustomKeys.Key("z", "1", "x", "")));

        CustomKeys r = CustomKeys.parse(c.toString());
        check("round trip", r.toString().equals(c.toString()) && r.keys.size() == 4);
        check("escaped text back", r.keys.get(2).value.equals("a;b:c%d") && r.keys.get(2).label.equals("Па:роль;1"));

        check("move right", r.move(0, 1) && r.keys.get(1).value.equals("85"));
        check("move off the end", !r.move(3, 1) && !r.move(0, -1));

        for (String junk : new String[]{null, "", "garbage", "v1;;;", "v1;k", "v1;k:99999:x:", "v1;q:1:x:y",
                "v1;k:85:x:<script>", "v1;a:..:x:"}) {
            CustomKeys j = CustomKeys.parse(junk);
            boolean ok = true;
            for (CustomKeys.Key k : j.keys) ok &= CustomKeys.valid(k.kind, k.value) && k.icon.matches("[a-z_0-9]*");
            check("junk " + junk, ok);
        }
        StringBuilder many = new StringBuilder("v1");
        for (int i = 0; i < 40; i++) many.append(";k:24:+:spk_plus");
        check("at most MAX", CustomKeys.parse(many.toString()).keys.size() == CustomKeys.MAX);

        for (CustomKeys.Choice[] g : CustomKeys.GROUPS) {
            for (int i = 1; i < g.length; i++) check("catalogue " + g[i].label, CustomKeys.valid("k", String.valueOf(g[i].code)));
        }
        System.out.println(checks + " checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) { failures++; System.out.println("FAIL " + what); }
    }
}
