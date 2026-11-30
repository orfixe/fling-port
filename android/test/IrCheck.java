// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import java.util.Arrays;

/** JVM self-check of the infrared encoders and the brand table (IrProto.java), no phone needed:
 *    cd android && javac -d build/check src/app/fling/IrProto.java test/IrCheck.java \
 *      && java -ea -cp build/check app.fling.IrCheck
 *  The expected timings are worked out by hand from the protocols' descriptions, for codes
 *  whose bits are widely published (LG power 20DF10EF, Samsung power E0E040BF, Panasonic power
 *  40040100BCBD …). Where a recording of an original remote is at hand (TCL, Sharp, Xiaomi) the
 *  encoder's output is also laid over it, with the tolerance a recording needs.
 *  This proves the timings, not that a phone's emitter reaches a TV: that needs a phone with one. */
public final class IrCheck {
    // one line CI reads (.github/workflows/tests.yml): name, checks run, failures
    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("CHECKS IrCheck " + IrCheck.checks + " " + IrCheck.failures)));
    }

    private static int failures, checks;

    public static void main(String[] a) {
        // ---- NEC: LG power, address 04 command 08 — 20DF10EF as it goes out
        int[] nec = IrProto.nec(0x04, 0x08);
        same("NEC 04/08", nec, distance("00100000 11011111 00010000 11101111", 9000, 4500, 562, 562, 1687, true, 39970));
        check("NEC frame is 108 ms", sum(nec) == 108000);
        // extended NEC: Hisense power, address bytes 00 BF, command 0D
        same("NEC 00BF/0D", IrProto.nec(0xBF00, 0x0D),
                distance("00000000 11111101 10110000 01001111", 9000, 4500, 562, 562, 1687, true, 41095));
        // a held key: 9 ms, 2.25 ms, one mark, then silence to 108 ms
        same("NEC repeat", IrProto.necRepeat(), new int[]{9000, 2250, 562, 96188});

        // ---- Samsung32: power E0E040BF (address 07 twice, command 02, its inverse)
        same("Samsung 07/02", IrProto.samsung(0x07, 0x02),
                distance("11100000 11100000 01000000 10111111", 4500, 4500, 562, 562, 1687, true, 46720));

        // ---- Sony SIRC 12-bit: TV power, command 21 (1010100 LSB first), device 1 (10000)
        same("Sony12 01/15", IrProto.sony(12, 0x01, 0x15, 0), new int[]{
                2400, 600,
                1200, 600, 600, 600, 1200, 600, 600, 600, 1200, 600, 600, 600, 600, 600,   // command
                1200, 600, 600, 600, 600, 600, 600, 600, 600, 25800});                      // device, then silence to 45 ms
        // 15-bit: Back, command 23 (1100010), device 97 (11101001)
        same("Sony15 97/23", IrProto.sony(15, 0x97, 0x23, 0), width("1100010 11101001", 19800));
        // 20-bit: command 15, device 01, extension 80
        int[] s20 = IrProto.sony(20, 0x01, 0x15, 0x80);
        same("Sony20 01/15/80", s20, width("1010100 10000 00000001", 45000 - 3000 - 5 * 1200 - 15 * 600 - 19 * 600));
        check("Sony frame is 45 ms", sum(s20) == 45000 && sum(IrProto.sony(12, 1, 0x15, 0)) == 45000);

        // ---- RC5: Philips TV power, system 0 command 12, toggle 0 — bits 11 0 00000 001100,
        // Manchester with 1 = off/on; the first half bit (off) is not sent
        same("RC5 00/0C t0", IrProto.rc5(0, 0x0C, false), new int[]{
                889, 889, 1778, 889,
                889, 889, 889, 889, 889, 889, 889, 889, 889, 889, 889, 889,
                889, 1778, 889, 889, 1778, 889, 889, 90664});
        // the same key pressed again: toggle 1 — bits 11 1 00000 001100
        same("RC5 00/0C t1", IrProto.rc5(0, 0x0C, true), new int[]{
                889, 889, 889, 889, 1778, 889,
                889, 889, 889, 889, 889, 889, 889, 889, 889, 889,
                889, 1778, 889, 889, 1778, 889, 889, 90664});
        // extended RC5 (command 82 = Menu): the second start bit is 0 — bits 10 0 00000 010010
        same("RC5X 00/52", IrProto.rc5(0, 0x52, false), new int[]{
                1778, 889, 889, 889,                                         // 1 0 0: on+on, off, on, off
                889, 889, 889, 889, 889, 889, 889, 889, 889, 889,            // 00000
                889, 1778, 1778, 889, 889, 1778, 1778, 90664});              // 0 1 0 0 1 0

        // ---- RC6 mode 0: Philips TV power, address 0 command 0C, toggle 0
        same("RC6 00/0C t0", IrProto.rc6(0, 0x0C, false), new int[]{
                2664, 888,                                                   // leader 6 + 2
                444, 888,                                                    // start 1 (on/off) + off of mode bit 1
                444, 444, 444, 444, 444,                                     // mode 000 goes on
                888, 888,                                                    // toggle 0: off off, on on
                444, 444, 444, 444, 444, 444, 444, 444, 444, 444, 444, 444, 444, 444, 444, 444,   // address 00
                444, 444, 444, 444, 444, 444,                                // command 0000 11 00: three zeros,
                444, 888, 444, 444, 888, 444, 444, 444,                      // the 4th's "on" + 1's "on", 1, then 0 0
                83472});
        int[] rc6t = IrProto.rc6(0, 0x0C, true);
        same("RC6 toggle 1", Arrays.copyOf(rc6t, 11), new int[]{2664, 888, 444, 888, 444, 444, 444, 444, 1332, 1332, 444});
        check("RC6 frame is 240 units", sum(rc6t) == 240 * 444 && sum(IrProto.rc6(0, 0x0C, false)) == 240 * 444);

        // ---- Panasonic (Kaseikyo): power 40040100BCBD
        same("Panasonic 80/00/3D", IrProto.panasonic(0x80, 0x00, 0x3D),
                distance("01000000 00000100 00000001 00000000 10111100 10111101", 3456, 1728, 432, 432, 1296, true, 70816));

        // ---- RCA (TCL): power, address F command 54 — F2A0D5 with a long space for 1
        int[] rca = IrProto.rca(0x0F, 0x54);
        same("RCA F/54", rca, distance("1111 00101010 0000 11010101", 4000, 4000, 500, 1000, 2000, true, 8000));
        // "Right" (command EA) as recorded from a TCL remote
        near("RCA F/EA vs remote", IrProto.rca(0x0F, 0xEA), new int[]{
                4013, 3982, 515, 1984, 520, 1978, 515, 1983, 510, 1987, 517, 982, 520, 1978, 515, 983, 519, 1979,
                514, 983, 519, 1980, 514, 1985, 519, 1979, 514, 984, 518, 981, 511, 988, 514, 984, 518, 1980,
                513, 985, 517, 1981, 512, 986, 516, 1982, 511, 988, 514, 984, 518, 981, 511}, 60);

        // ---- Sharp: power, address 01 command 16; the second half inverts command + check bits
        int[] sharp = IrProto.sharp(0x01, 0x16);
        int[] h1 = distance("10000 01101000 1 0", 0, 0, 320, 680, 1680, true, 40000);
        int[] h2 = distance("10000 10010111 0 1", 0, 0, 320, 680, 1680, true, 40000);
        same("Sharp 01/16 first half", Arrays.copyOfRange(sharp, 0, 32), Arrays.copyOfRange(h1, 2, 34));
        same("Sharp 01/16 second half", Arrays.copyOfRange(sharp, 32, 64), Arrays.copyOfRange(h2, 2, 34));
        // the same key as recorded from a Sharp remote (its marks read 30-40 us long, the spaces short)
        near("Sharp 01/16 vs remote", Arrays.copyOf(sharp, 31), new int[]{
                352, 1747, 353, 694, 354, 694, 353, 694, 354, 694, 354, 693, 354, 1747, 354, 1745, 355, 693,
                355, 1746, 354, 693, 355, 691, 357, 691, 356, 1745, 355, 689, 356}, 80);

        // ---- Xiaomi (Mi TV): volume up, device 86 function 0E, check 8^6^0^E = 0 → 86 0E 0,
        // two bits per symbol: 2 0 1 2 0 0 3 2 0 0
        same("Xiaomi 86/0E", IrProto.xiaomi(0x86, 0x0E), symbols(2, 0, 1, 2, 0, 0, 3, 2, 0, 0));
        // power: device 3C function CC, check 3^C^C^C = F → 0 3 3 0 3 0 3 0 3 3
        int[] mi = IrProto.xiaomi(0x3C, 0xCC);
        same("Xiaomi 3C/CC", mi, symbols(0, 3, 3, 0, 3, 0, 3, 0, 3, 3));
        check("Xiaomi frame is 30 ms", sum(mi) == 30000);
        // volume up as recorded from a Mi TV remote
        near("Xiaomi 86/0E vs remote", Arrays.copyOf(IrProto.xiaomi(0x86, 0x0E), 23), new int[]{
                988, 605, 587, 1176, 588, 589, 586, 882, 587, 1178, 585, 588, 588, 589, 587, 1470, 587, 1175,
                589, 588, 587, 590, 586}, 30);

        // ---- the table: every set parses, has the keys a remote can't do without, and every
        // key it has becomes a well-formed pattern
        int sets = 0;
        for (String brand : IrProto.brands()) {
            for (int v = 1; v <= IrProto.variants(brand); v++) {
                IrProto.Set s = IrProto.set(brand, v);
                sets++;
                check(brand + " " + v + " label", s.label().equals(IrProto.variants(brand) > 1 ? brand + " " + v : brand));
                for (int k : new int[]{IrProto.POWER, IrProto.VOL_UP, IrProto.VOL_DOWN, IrProto.MUTE, IrProto.UP,
                        IrProto.DOWN, IrProto.LEFT, IrProto.RIGHT, IrProto.OK})
                    check(s.label() + " has key " + k, s.has(k));
                for (int k = 0; k < IrProto.KEYS; k++) {
                    IrProto.Signal g = IrProto.signal(s, k, false);
                    check(s.label() + " key " + k + " present = has", (g != null) == s.has(k));
                    if (g == null) continue;
                    check(s.label() + " key " + k + " carrier", g.hz >= 36000 && g.hz <= 40000);
                    check(s.label() + " key " + k + " sends", g.sends >= 1 && g.sends <= 3);
                    for (int[] p : new int[][]{g.first, g.again}) {
                        boolean ok = p.length % 2 == 0 && p.length <= 140;           // ends with silence
                        for (int us : p) ok &= us >= 250 && us <= 100000;
                        int t = sum(p);
                        check(s.label() + " key " + k + " pattern", ok && t >= 30000 && t <= 135000);
                    }
                }
            }
        }
        check("11 brands", IrProto.brands().size() == 11);
        check("19 code sets", sets == 19);
        // a few entries through the table, against the same published codes
        same("table: LG power", IrProto.signal(IrProto.set("LG", 1), IrProto.POWER, false).first, nec);
        same("table: LG held key", IrProto.signal(IrProto.set("LG", 1), IrProto.POWER, false).again, IrProto.necRepeat());
        same("table: Samsung power", IrProto.signal(IrProto.set("Samsung", 1), IrProto.POWER, false).first, IrProto.samsung(7, 2));
        same("table: Sony power", IrProto.signal(IrProto.set("Sony", 1), IrProto.POWER, false).first, IrProto.sony(12, 1, 0x15, 0));
        same("table: Sony back is 15-bit", IrProto.signal(IrProto.set("Sony", 1), IrProto.BACK, false).first, IrProto.sony(15, 0x97, 0x23, 0));
        check("table: Sony sends 3 frames", IrProto.signal(IrProto.set("Sony", 1), IrProto.POWER, false).sends == 3);
        same("table: Philips 1 power", IrProto.signal(IrProto.set("Philips", 1), IrProto.POWER, true).first, rc6t);
        same("table: Philips 2 power", IrProto.signal(IrProto.set("Philips", 2), IrProto.POWER, false).first, IrProto.rc5(0, 0x0C, false));
        same("table: Panasonic power", IrProto.signal(IrProto.set("Panasonic", 1), IrProto.POWER, false).first, IrProto.panasonic(0x80, 0, 0x3D));
        same("table: Panasonic home", IrProto.signal(IrProto.set("Panasonic", 1), IrProto.HOME, false).first, IrProto.panasonic(0x80, 0x09, 0x95));
        same("table: Xiaomi power", IrProto.signal(IrProto.set("Xiaomi", 1), IrProto.POWER, false).first, mi);
        same("table: TCL 1 power", IrProto.signal(IrProto.set("TCL", 1), IrProto.POWER, false).first, rca);
        same("table: Hisense 1 power", IrProto.signal(IrProto.set("Hisense", 1), IrProto.POWER, false).first, IrProto.nec(0xBF00, 0x0D));
        same("table: Sharp 1 power", IrProto.signal(IrProto.set("Sharp", 1), IrProto.POWER, false).first, sharp);
        same("table: Toshiba 1 power", IrProto.signal(IrProto.set("Toshiba", 1), IrProto.POWER, false).first, IrProto.nec(0x40, 0x12));
        same("table: Haier 1 power", IrProto.signal(IrProto.set("Haier", 1), IrProto.POWER, false).first, IrProto.nec(0x00, 0x10));
        check("table: Home falls back to Menu", IrProto.set("Toshiba", 1).code(IrProto.HOME) == 0x5B);
        check("table: no such set", IrProto.set("Sony", 2) == null && IrProto.set("Nobody", 1) == null);

        System.out.println(failures == 0 ? "IrCheck: all " + checks + " checks passed" : "IrCheck: " + failures + " of " + checks + " FAILED");
        if (failures != 0) System.exit(1);
    }

    // ------------------------------------------------------------ expected patterns, by hand

    /** Pulse distance, bits in the order they are sent: leader (0 = none), then per bit a mark and
     *  a short or long space, a closing mark, the silence after it. */
    private static int[] distance(String bits, int leadMark, int leadSpace, int mark, int zero, int one, boolean stop, int gap) {
        bits = bits.replace(" ", "");
        int[] p = new int[2 + bits.length() * 2 + 2];
        p[0] = leadMark; p[1] = leadSpace;
        for (int i = 0; i < bits.length(); i++) { p[2 + i * 2] = mark; p[3 + i * 2] = bits.charAt(i) == '1' ? one : zero; }
        p[p.length - 2] = mark; p[p.length - 1] = gap;
        return p;
    }

    /** Sony: 2400 + 600, per bit a 1200 or 600 mark and a 600 space; the last space runs into the gap. */
    private static int[] width(String bits, int gap) {
        bits = bits.replace(" ", "");
        int[] p = new int[2 + bits.length() * 2];
        p[0] = 2400; p[1] = 600;
        for (int i = 0; i < bits.length(); i++) { p[2 + i * 2] = bits.charAt(i) == '1' ? 1200 : 600; p[3 + i * 2] = 600; }
        p[p.length - 1] = gap;
        return p;
    }

    /** Xiaomi: 1000 + 588, per symbol a 588 mark and 588 / 882 / 1176 / 1470 of space, a closing
     *  mark, silence to 30 ms. */
    private static int[] symbols(int... sym) {
        int[] p = new int[2 + sym.length * 2 + 2];
        p[0] = 1000; p[1] = 588;
        int t = 1588;
        for (int i = 0; i < sym.length; i++) {
            p[2 + i * 2] = 588; p[3 + i * 2] = 588 + 294 * sym[i];
            t += 588 + p[3 + i * 2];
        }
        p[p.length - 2] = 588; p[p.length - 1] = 30000 - t - 588;
        return p;
    }

    private static int sum(int[] p) { int t = 0; for (int x : p) t += x; return t; }

    private static void same(String what, int[] got, int[] want) {
        check(what + "\n  got  " + Arrays.toString(got) + "\n  want " + Arrays.toString(want), Arrays.equals(got, want));
    }

    /** Every time within `us` of the recording (the recording's first frame, without its gap). */
    private static void near(String what, int[] got, int[] rec, int us) {
        boolean ok = got.length >= rec.length;
        for (int i = 0; ok && i < rec.length; i++) ok = Math.abs(got[i] - rec[i]) <= us;
        check(what + "\n  got  " + Arrays.toString(got) + "\n  rec  " + Arrays.toString(rec), ok);
    }

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) { failures++; System.out.println("FAIL " + what); }
    }
}
