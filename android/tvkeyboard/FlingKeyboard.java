// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling.keyboard;

import android.content.SharedPreferences;
import android.inputmethodservice.InputMethodService;
import android.net.Credentials;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.system.Os;
import android.system.OsConstants;
import android.util.Base64;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** Flingport's keyboard on the TV. It draws nothing, so LIVE shows the picture and not the TV's own
 *  on-screen keyboard while the phone types.
 *
 *  Flingport switches the TV to it only when the phone's keyboard opens in LIVE, and talks to it
 *  over ADB through the abstract socket "fling-kb" (only the shell or root may connect), one
 *  line per command: "V <keyboard to go back to>", "S <base64 text>" (the field becomes that
 *  text), "E" (Enter / the field's action), "X" (done). Nothing runs while nobody types: no
 *  timer, no polling — one thread waits in accept().
 *
 *  It hands the TV back to the keyboard it had before:
 *   - when a key comes from a real remote (not injected by LIVE) — someone took the remote;
 *   - when Flingport's connection ends (LIVE closed, the phone gone, the app killed);
 *   - when it starts with nobody connected (e.g. after a TV restart). */
public class FlingKeyboard extends InputMethodService {
    private static final String TAG = "FlingKeyboard";
    private static final String SOCKET = "fling-kb";

    private static final Handler h = new Handler(Looper.getMainLooper());
    /** One socket per process (the process outlives the service when the keyboard is switched
     *  away and back); the keyboard in use now takes the commands. */
    private static Thread server;
    private static volatile FlingKeyboard current;
    private static volatile LocalSocket client;
    private SharedPreferences prefs;

    private final Runnable backIfAlone = () -> { if (client == null) back(); };

    @Override public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences("kb", MODE_PRIVATE);
        current = this;
        synchronized (FlingKeyboard.class) {
            if (server == null) {
                server = new Thread(FlingKeyboard::serve, "fling-kb");
                server.setDaemon(true);
                server.start();
            }
        }
        h.postDelayed(backIfAlone, 5000);              // switched on without Flingport: give it back
    }

    @Override public void onDestroy() {
        h.removeCallbacks(backIfAlone);
        if (current == this) {
            current = null;
            LocalSocket c = client;                    // switched away: Flingport's line ends, it knows
            if (c != null) try { Os.shutdown(c.getFileDescriptor(), OsConstants.SHUT_RDWR); } catch (Exception ignored) {}
        }
        super.onDestroy();
    }

    // nothing on the screen, ever
    @Override public boolean onEvaluateInputViewShown() { return false; }
    @Override public boolean onEvaluateFullscreenMode() { return false; }
    @Override public View onCreateInputView() { return new View(this); }

    /** A key from a real remote while a field is focused: the TV's own keyboard is wanted. */
    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (physical(e)) h.post(this::back);
        return super.onKeyDown(code, e);
    }

    private static boolean physical(KeyEvent e) {
        if (e.getDeviceId() == KeyCharacterMap.VIRTUAL_KEYBOARD || e.getDeviceId() < 0) return false;
        InputDevice d = e.getDevice();
        return d != null && !d.isVirtual();
    }

    // ------------------------------------------------------------ Flingport's line

    private static void serve() {
        LocalServerSocket server;
        try {
            server = new LocalServerSocket(SOCKET);
        } catch (Exception e) { Log.w(TAG, "socket: " + e); return; }
        while (true) {
            boolean fling = false;
            try (LocalSocket s = server.accept()) {
                Credentials c = s.getPeerCredentials();
                if (c.getUid() != 2000 && c.getUid() != 0) continue;   // the shell (ADB) or root only
                fling = true;
                client = s;
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                for (String line; (line = in.readLine()) != null; ) {
                    final String l = line;
                    h.post(() -> { FlingKeyboard k = current; if (k != null) k.handle(l); });
                }
            } catch (Exception ignored) {
            } finally {
                client = null;
            }
            if (fling) h.post(() -> { FlingKeyboard k = current; if (k != null) k.back(); });   // Flingport is gone
        }
    }

    private void handle(String line) {
        if (line.isEmpty()) return;
        char c = line.charAt(0);
        String arg = line.length() > 2 ? line.substring(2) : "";
        InputConnection ic = getCurrentInputConnection();
        switch (c) {
            case 'V':
                if (!arg.isEmpty() && !arg.startsWith(getPackageName() + "/")) prefs.edit().putString("prev", arg).apply();
                break;
            case 'S': {                                // the field becomes exactly this text
                if (ic == null) return;
                String t = "";
                try { t = new String(Base64.decode(arg, Base64.DEFAULT), StandardCharsets.UTF_8); }
                catch (Exception ignored) {}
                ic.beginBatchEdit();
                ic.finishComposingText();
                CharSequence b = ic.getTextBeforeCursor(10000, 0), a = ic.getTextAfterCursor(10000, 0);
                ic.deleteSurroundingText(b == null ? 0 : b.length(), a == null ? 0 : a.length());
                ic.commitText(t, 1);
                ic.endBatchEdit();
                break;
            }
            case 'E': {
                if (ic == null) return;
                EditorInfo ei = getCurrentInputEditorInfo();
                int action = ei == null ? EditorInfo.IME_ACTION_NONE : ei.imeOptions & EditorInfo.IME_MASK_ACTION;
                if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED
                        && (ei.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0) ic.performEditorAction(action);
                else sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER);
                break;
            }
            case 'X':
                back();
                break;
            default:
                break;
        }
    }

    /** The keyboard the TV had before Flingport's. */
    private void back() {
        if (Build.VERSION.SDK_INT < 28) return;
        String prev = prefs.getString("prev", null);
        try {
            if (prev != null) { switchInputMethod(prev); return; }
        } catch (Exception e) { Log.w(TAG, "switch to " + prev + ": " + e); }
        try { switchToPreviousInputMethod(); } catch (Exception e) { Log.w(TAG, "switch back: " + e); }
    }
}
