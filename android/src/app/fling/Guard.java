// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Flingport checks itself before it talks to a TV.
 *
 *  - The signature: the GitHub release APK must be signed with Flingport's own key (or the old key
 *    it was signed with up to 0.5.0, which Android 8 still checks). A repacked APK — someone
 *    else's key — shows one message and does nothing with the TV. BuildConfig.SIGNERS (from
 *    build.gradle.kts) is empty for debug builds and the Play bundle (Play signs it itself),
 *    so those always run.
 *  - The files pushed to the TV (tv-icons.dex, tv-keyboard.apk, tv-agent.apk, scrcpy-server, tv-cleanup.json) must match the
 *    SHA-256 the build computed (BuildConfig.ASSET_SHA256); scrcpy-server is pinned in
 *    ScrcpyProto.SERVER_SHA256. */
final class Guard {
    private Guard() {}

    private static volatile Boolean genuine;

    /** A random value of this process: Flingport's own screens put it on the intents they send to an
     *  exported activity, so extras like "host" are trusted only from Flingport itself. */
    private static final String CALLER = java.util.UUID.randomUUID().toString();
    private static final String EXTRA_CALLER = "app.fling.caller";

    static Intent ours(Intent i) { return i.putExtra(EXTRA_CALLER, CALLER); }

    static boolean fromFling(Intent i) {
        try { return i != null && CALLER.equals(i.getStringExtra(EXTRA_CALLER)); }
        catch (Exception e) { return false; }                   // a broken parcel from outside
    }

    /** The certificate check applies to this build (the GitHub release APK). */
    static boolean active() { return !BuildConfig.DEBUG && !BuildConfig.SIGNERS.isEmpty(); }

    private static Set<String> allowed() {
        Set<String> s = new HashSet<>();
        for (String x : BuildConfig.SIGNERS.split(",")) if (!x.trim().isEmpty()) s.add(x.trim().toLowerCase(Locale.ROOT));
        return s;
    }

    /** True when this APK is signed by Flingport's key (always true where the check doesn't apply). */
    static boolean genuine(Context c) {
        Boolean g = genuine;
        if (g != null) return g;
        boolean ok = true;
        if (active()) {
            try {
                Set<String> have = signers(c.getPackageManager(), c.getPackageName());
                ok = !have.isEmpty() && allowed().containsAll(have);
            } catch (Exception e) {
                ok = false;
            }
            if (!ok) Diag.log("app", "signature check failed");
        }
        genuine = ok;
        return ok;
    }

    /** An update file: our package and our key, before PackageInstaller sees it (Android checks
     *  the signature again itself). Only a definite mismatch refuses: some Android versions
     *  can't read an archive's certificates. */
    static void checkUpdate(Context c, File apk) {
        if (!active()) return;
        PackageManager pm = c.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo pi = pm.getPackageArchiveInfo(apk.getPath(), flags);
        if (pi == null) throw new SecurityException(L.t("Файл обновления повреждён"));
        if (!c.getPackageName().equals(pi.packageName)) throw new SecurityException(L.t("Файл обновления не от Flingport"));
        Set<String> have;
        try { have = digests(pi); } catch (Exception e) { return; }
        if (!have.isEmpty() && !allowed().containsAll(have)) throw new SecurityException(L.t("Файл обновления не от Flingport"));
    }

    @SuppressWarnings("deprecation")
    private static Set<String> signers(PackageManager pm, String pkg) throws Exception {
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        return digests(pm.getPackageInfo(pkg, flags));
    }

    /** SHA-256 of the current signing certificates (Android 9+: the newest in the rotation). */
    @SuppressWarnings("deprecation")
    private static Set<String> digests(PackageInfo pi) throws Exception {
        Set<String> out = new HashSet<>();
        Signature[] sigs;
        if (Build.VERSION.SDK_INT >= 28) {
            if (pi.signingInfo == null) return out;
            sigs = pi.signingInfo.hasMultipleSigners() ? pi.signingInfo.getApkContentsSigners()
                    : pi.signingInfo.getSigningCertificateHistory();
            // one signer with a rotation: the history ends with the current key; only it counts
            if (!pi.signingInfo.hasMultipleSigners() && sigs != null && sigs.length > 1)
                sigs = new Signature[]{sigs[sigs.length - 1]};
        } else {
            sigs = pi.signatures;
        }
        if (sigs == null) return out;
        for (Signature s : sigs) out.add(hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray())));
        return out;
    }

    /** A bundled file for the TV, only when it matches the checksum computed at build time. */
    static byte[] asset(Context c, String name) throws Exception {
        String want = null;
        for (String kv : BuildConfig.ASSET_SHA256.split(";")) {
            int eq = kv.indexOf('=');
            if (eq > 0 && kv.substring(0, eq).equals(name)) want = kv.substring(eq + 1);
        }
        byte[] b;
        try (InputStream in = c.getAssets().open(name)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
            b = o.toByteArray();
        }
        if (want == null || !want.equals(hex(MessageDigest.getInstance("SHA-256").digest(b)))) {
            Diag.log("app", "asset checksum mismatch: " + name);
            throw new SecurityException(L.f("Файл %s повреждён — переустановите Flingport", name));
        }
        return b;
    }

    static String hex(byte[] d) {
        StringBuilder s = new StringBuilder();
        for (byte x : d) s.append(String.format("%02x", x));
        return s.toString();
    }

    /** The whole screen of a repacked APK: one message, the authorship and the download link. */
    static void showBlocked(Activity a, Ui ui) {
        a.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(ui.page));
        LinearLayout box = ui.col();
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(ui.page);
        box.setPadding(ui.dp(24), ui.dp(24), ui.dp(24), ui.dp(24));
        TextView t = ui.text(L.t("Эта копия Flingport изменена и не работает с ТВ."), 18, ui.fg, true);
        t.setGravity(Gravity.CENTER);
        box.addView(t);
        TextView get = ui.text(L.t("Скачать Flingport с GitHub"), 15, ui.accent, true);
        get.setGravity(Gravity.CENTER);
        get.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        get.setBackground(ui.rippleRound(ui.accA(ui.dark ? 0.22f : 0.14f), 14));
        get.setOnClickListener(v -> {
            try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/orfixe/fling-port/releases/latest"))); }
            catch (Exception ignored) {}
        });
        box.addView(get, ui.margins(Ui.lp(-2, -2), 0, 20, 0, 0));
        TextView credit = ui.text(L.t("Оригинальный Fling создали Damion Rashford и Tatiana · порт — orfixe, с разрешения авторов"), 12, ui.fgA(0.45f), false);
        credit.setGravity(Gravity.CENTER);
        box.addView(credit, ui.margins(Ui.lp(-2, -2), 0, 24, 0, 0));
        a.setContentView(box);
    }
}
