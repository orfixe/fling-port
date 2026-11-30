// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
package app.fling.tv;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Process;

import java.util.List;

/** The agent's state for Flingport over ADB:
 *    adb shell content query --uri content://app.fling.tv.state/health
 *  Rows key / value: the TV's state (Health), `problem` rows ("<code>\t<detail>"), `fixed` rows
 *  (what the agent put back), `checked_at` (ms). Answers only the shell (adb), root and the
 *  system — other apps on the TV get nothing. Read-only. */
public final class StateProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        int uid = Binder.getCallingUid();
        if (uid != 2000 && uid != 0 && uid != Process.SYSTEM_UID && uid != Process.myUid()) return null;
        MatrixCursor c = new MatrixCursor(new String[]{"key", "value"});
        c.addRow(new Object[]{"agent", "app"});
        c.addRow(new Object[]{"agent_version", version()});
        List<String[]> rows = AgentService.last;
        if (rows.isEmpty()) {
            long id = Binder.clearCallingIdentity();
            try {
                rows = Health.collect(getContext());        // the watch hasn't run yet
            } finally {
                Binder.restoreCallingIdentity(id);
            }
        }
        for (String[] r : rows) c.addRow(new Object[]{r[0], r[1]});
        for (String f : AgentService.fixedLast) c.addRow(new Object[]{"fixed", f});
        c.addRow(new Object[]{"checked_at", String.valueOf(AgentService.checkedAt)});
        c.addRow(new Object[]{"can_fix", getContext().getPackageManager().checkPermission(      // API 1: Android 5 too
                "android.permission.WRITE_SECURE_SETTINGS", getContext().getPackageName())
                == android.content.pm.PackageManager.PERMISSION_GRANTED ? "1" : "0"});
        return c;
    }

    private String version() {
        try {
            return getContext().getPackageManager().getPackageInfo(getContext().getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
