// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Unofficial port of Fling by Damion Rashford and Tatiana - see CREDITS.md and NOTICE
package app.fling;

import java.util.List;

/** A network TV that isn't Android TV: it has its own remote protocol (Samsung's Smart View,
 *  LG's webOS, …). One implementation per TV system; TvLinks picks the one an address belongs
 *  to, and Atv sends every remote call for that address there — so the app's normal remote
 *  works on such a TV unchanged, and the systems know nothing about each other.
 *
 *  Adding a system: write a class that implements this, add it in TvLinks' constructor. What a
 *  system can't do keeps its default here, and the app hides it or says so. */
interface TvLink {
    /** state: waiting (the TV asks on its screen) | ready | denied | error | offline — the remote's
     *  own state; info (only a message to show); apps | volume (they changed: redraw). Called on
     *  any thread. */
    interface Listener { void onLink(TvLink link, String state, String message); }

    /** A short name for logs and saved settings: "samsung", "webos". */
    String id();
    /** The protocol by its real name, for the TV's card: "Samsung Remote", "LG webOS". */
    String tag();
    /** The status line while the remote is up: "Samsung · Smart View". */
    String label();
    /** The status line while the TV asks on its own screen. */
    String askText();
    /** The ports this remote answers on (the TV list checks them), the preferred one first. */
    int[] ports();

    /** The TVs of this system seen before. */
    List<Discovery.Device> known();
    boolean handles(String host);
    /** The TV allowed this phone once (its token / key is kept). */
    boolean allowed(String host);
    /** A connection to this TV is up or being set up (it may be asking): leave it be. */
    boolean linked(String host);
    /** A TV added by address: if it is one of this system, remember it. Slow: off the main thread. */
    boolean probe(String host);
    /** Looks for this system's TVs on the Wi‑Fi; `changed` runs off the main thread when some were found. */
    void discover(Runnable changed);
    void forget(String host);

    void connect(String host);
    /** Connect again even if a connection is waiting: the TV asks on its screen once more. */
    default void ask(String host) { connect(host); }
    void disconnect();

    /** An Android key code (Atv's constants); a key the TV doesn't have does nothing. */
    void key(String host, int code);
    void text(String host, String s);
    /** The whole text of the TV's field, as typed. */
    void textLive(String host, String s);
    /** What Atv.launch gets (an app's link or id, or a web page). */
    void launch(String host, String link);
    /** Off, never on (the sleep timer). */
    void powerOff(String host);
    /** On over the network (Wake-on-LAN). */
    void wake(String host);
    /** Plays a file or a stream by its URL. Slow: off the main thread. */
    void play(String host, String url, String title, String mime) throws Exception;

    /** First steps wait until the TV has allowed this phone (a step of its own). */
    default boolean asks() { return false; }
    /** How fast the remote's port answers (ms), or -1; only for ports the app doesn't check anyway. */
    default long pingMs(String host, int timeoutMs) { return -1; }
    /** The TV's own apps as tiles {name, link, id}; null: this system has no such list. */
    default List<String[]> apps(String host) { return null; }
    /** The TV's volume 0–100 as it last said, or -1. */
    default int volume(String host) { return -1; }
    default void setVolume(String host, int level) {}
    /** What to say when voice search is asked for. */
    default String noVoice() { return L.t("Этот ТВ не принимает голос — напечатайте запрос."); }
}
