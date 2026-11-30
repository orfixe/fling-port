// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;
import java.util.Locale;

/** Speech to text with the phone's own recognizer. Main thread only. */
final class Dictation {
    interface Listener {
        void onState(boolean listening);
        void onPartial(String text);
        void onText(String text);
        void onError(String message);
    }

    private final Context ctx;
    private final Listener l;
    private SpeechRecognizer sr;
    private boolean on;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable silent = this::silent;

    Dictation(Context ctx, Listener l) { this.ctx = ctx; this.l = l; }

    boolean listening() { return on; }

    void start() {
        if (on) return;
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            l.onError(L.t("На телефоне нет распознавания речи."));
            return;
        }
        sr = SpeechRecognizer.createSpeechRecognizer(ctx);
        sr.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle b) {}
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float v) {}
            @Override public void onBufferReceived(byte[] b) {}
            @Override public void onEndOfSpeech() {}
            @Override public void onEvent(int type, Bundle b) {}
            @Override public void onPartialResults(Bundle b) {
                String t = first(b);
                if (on && !t.isEmpty()) l.onPartial(t);
            }
            @Override public void onResults(Bundle b) {
                String t = first(b);
                close();
                if (t.isEmpty()) l.onError(L.t("Речь не распознана.")); else l.onText(t);
            }
            @Override public void onError(int code) {
                Diag.log("dictation", "error " + code);
                close();
                l.onError(why(code));
            }
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, language());
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.getPackageName());
        try { sr.startListening(i); }
        catch (SecurityException e) { close(); l.onError(L.t("Микрофон недоступен.")); return; }
        on = true;
        l.onState(true);
    }

    /** End of speech: the result still comes. */
    void stop() {
        if (!on || sr == null) return;
        sr.stopListening();
        main.removeCallbacks(silent);
        main.postDelayed(silent, 8000);
    }

    void cancel() { if (sr != null) close(); }

    private void silent() {
        if (!on) return;
        close();
        l.onError(L.t("Речь не распознана."));
    }

    private void close() {
        main.removeCallbacks(silent);
        SpeechRecognizer s = sr;
        sr = null;
        if (s != null) try { s.destroy(); } catch (Exception ignored) {}
        if (on) { on = false; l.onState(false); }
    }

    private String language() {
        String pref = L.lang(ctx);
        if ("ru".equals(pref)) return "ru-RU";
        if ("en".equals(pref)) return "en-US";
        return Locale.getDefault().toLanguageTag();
    }

    private static String first(Bundle b) {
        ArrayList<String> r = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return r == null || r.isEmpty() || r.get(0) == null ? "" : r.get(0).trim();
    }

    private static String why(int code) {
        switch (code) {
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return L.t("Речь не распознана.");
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
            case SpeechRecognizer.ERROR_SERVER:
                return L.t("Распознаванию речи нужен интернет.");
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return L.t("Без доступа к микрофону голосовой ввод не работает.");
            case 12: case 13:   // ERROR_LANGUAGE_NOT_SUPPORTED, ERROR_LANGUAGE_UNAVAILABLE (API 31)
                return L.t("Для этого языка на телефоне нет распознавания речи.");
            case SpeechRecognizer.ERROR_AUDIO:
                return L.t("Микрофон недоступен.");
            default:
                return L.f("Распознавание речи не сработало (код %d).", code);
        }
    }
}
