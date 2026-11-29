// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
package app.fling.tv;

import android.content.Context;

/** Fling Agent's one-off check over ADB, for a TV without the Fling Agent app (or before it is
 *  installed): `CLASSPATH=… app_process / app.fling.tv.Agent health`. Runs as the shell user,
 *  nothing installed; any processor, Android 5.0 on. Prints key\tvalue lines and one
 *  `problem\t<code>\t<detail>` line per problem (see Health). Reads only. */
public final class Agent {
    private Agent() {}

    public static void main(String[] args) throws Exception {
        android.os.Looper.prepareMainLooper();
        Object at = Class.forName("android.app.ActivityThread").getMethod("systemMain").invoke(null);
        Context ctx = (Context) at.getClass().getMethod("getSystemContext").invoke(at);
        if (args.length > 0 && args[0].equals("health")) {
            System.out.println("agent\tadb");
            for (String[] kv : Health.collect(ctx)) System.out.println(kv[0] + "\t" + kv[1]);
        } else {
            System.out.println("usage: health");
        }
        System.exit(0);
    }
}
