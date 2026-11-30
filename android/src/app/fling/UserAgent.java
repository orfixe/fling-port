// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
package app.fling;

import android.os.Build;

/** How Flingport for Android introduces itself to servers (GitHub, YouTube): the same format as the
 *  computer app — the project's public page, the Android version, nothing about the person.
 *    FlingPort/0.8.1 (Android 14; app; +https://github.com/orfixe/fling-port) */
public final class UserAgent {
    public static final String PROJECT_URL = "https://github.com/orfixe/fling-port";
    public static final String VALUE = "FlingPort/" + BuildConfig.VERSION_NAME
            + " (Android " + Build.VERSION.RELEASE + "; app; +" + PROJECT_URL + ")";

    private UserAgent() {}
}
