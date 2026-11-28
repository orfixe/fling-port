// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Unofficial port of Fling by Damion Rashford and Tatiana - see CREDITS.md and NOTICE
package app.fling.tv;

import java.io.DataInputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Fling's gamepad on the TV, run by Fling over ADB:
 *    exec:CLASSPATH=/data/local/tmp/fling-pad.dex app_process / app.fling.tv.Pad
 *
 *  It plugs a USB game controller into the TV through /dev/uhid (the shell may) that the
 *  kernel's own driver for it (hid-playstation) takes over — so games get a real pad with
 *  force feedback. stdin: 15-byte states from the phone (GamepadView's format); stdout:
 *  2-byte rumble (strong, weak 0..255) whenever a game changes it. stdin closed: unplugged.
 *  Idle costs nothing: one thread blocks on stdin, one on /dev/uhid. */
public final class Pad {
    // struct uhid_event (linux/uhid.h): u32 type + the biggest member
    private static final int EV = 4380;
    private static final int DESTROY = 1, START = 2, STOP = 3, OPEN = 4, CLOSE = 5, OUTPUT = 6,
            GET_REPORT = 9, GET_REPORT_REPLY = 10, CREATE2 = 11, INPUT2 = 12, SET_REPORT = 13, SET_REPORT_REPLY = 14;
    private static final int BUS_USB = 0x03, VENDOR = 0x054C, PRODUCT = 0x0CE6;

    /** Vendor-defined reports with the controller's ids and sizes (the driver reads the bytes
     *  itself): input 0x01 (64), output 0x02 (63), features 0x05 (41), 0x09 (20), 0x20 (64). */
    private static final byte[] DESC = {
            0x05, 0x01, 0x09, 0x05, (byte) 0xA1, 0x01,
            (byte) 0x85, 0x01, 0x06, 0x00, (byte) 0xFF, 0x09, 0x20, 0x15, 0x00, 0x26, (byte) 0xFF, 0x00,
            0x75, 0x08, (byte) 0x95, 0x3F, (byte) 0x81, 0x02,
            (byte) 0x85, 0x02, 0x09, 0x21, (byte) 0x95, 0x3E, (byte) 0x91, 0x02,
            (byte) 0x85, 0x05, 0x09, 0x22, (byte) 0x95, 0x28, (byte) 0xB1, 0x02,
            (byte) 0x85, 0x09, 0x09, 0x23, (byte) 0x95, 0x13, (byte) 0xB1, 0x02,
            (byte) 0x85, 0x20, 0x09, 0x24, (byte) 0x95, 0x3F, (byte) 0xB1, 0x02,
            (byte) 0xC0};

    private static FileOutputStream uhid;
    private static final Object wlock = new Object();
    private static int seq;

    public static void main(String[] args) throws Exception {
        uhid = new FileOutputStream("/dev/uhid");
        FileInputStream uin = new FileInputStream("/dev/uhid");
        OutputStream out = System.out;
        create();
        Thread events = new Thread(() -> {
            byte[] ev = new byte[EV];
            int lastStrong = -1, lastWeak = -1;
            try {
                while (uin.read(ev) > 0) {
                    ByteBuffer b = ByteBuffer.wrap(ev).order(ByteOrder.LITTLE_ENDIAN);
                    int type = b.getInt(0);
                    if (type == GET_REPORT) {
                        int id = b.getInt(4), rnum = ev[8] & 0xFF;
                        reply(id, rnum);
                    } else if (type == SET_REPORT) {
                        ByteBuffer r = ev(SET_REPORT_REPLY);
                        r.putInt(4, b.getInt(4)).putShort(8, (short) 0);
                        write(r);
                    } else if (type == OUTPUT) {
                        // output report 0x02: [1] valid flags 0, [3] right (weak) motor, [4] left (strong)
                        int size = b.getShort(4 + 4096) & 0xFFFF;
                        if (size >= 5 && ev[4] == 0x02 && (ev[5] & 0x03) != 0) {
                            int weak = ev[4 + 3] & 0xFF, strong = ev[4 + 4] & 0xFF;
                            if (strong != lastStrong || weak != lastWeak) {
                                lastStrong = strong; lastWeak = weak;
                                synchronized (out) { out.write(new byte[]{(byte) strong, (byte) weak}); out.flush(); }
                            }
                        }
                    }
                }
            } catch (IOException ignored) {}
        }, "uhid");
        events.setDaemon(true);
        events.start();

        DataInputStream in = new DataInputStream(System.in);
        byte[] s = new byte[15];
        input(neutral());
        try {
            while (true) { in.readFully(s); input(s); }
        } catch (IOException eof) {
            // the phone left: release everything, unplug
        }
        input(neutral());
        write(ev(DESTROY));
        System.exit(0);
    }

    private static byte[] neutral() {
        byte[] b = new byte[15];
        b[1] = b[3] = b[5] = b[7] = (byte) 0x80;
        return b;
    }

    private static ByteBuffer ev(int type) {
        return ByteBuffer.allocate(EV).order(ByteOrder.LITTLE_ENDIAN).putInt(0, type);
    }

    private static void write(ByteBuffer b) throws IOException {
        synchronized (wlock) { uhid.write(b.array()); }
    }

    private static void create() throws IOException {
        ByteBuffer b = ev(CREATE2);
        byte[] name = "Fling Gamepad".getBytes("UTF-8");
        b.position(4); b.put(name);                         // name[128]
        b.position(4 + 128); b.put("fling".getBytes("UTF-8"));           // phys[64]
        b.position(4 + 128 + 64); b.put("00:00:00:00:00:00".getBytes("UTF-8"));   // uniq[64]
        int o = 4 + 128 + 64 + 64;
        b.putShort(o, (short) DESC.length).putShort(o + 2, (short) BUS_USB)
                .putInt(o + 4, VENDOR).putInt(o + 8, PRODUCT).putInt(o + 12, 0x0100).putInt(o + 16, 0);
        b.position(o + 20); b.put(DESC);
        write(b);
    }

    /** Feature reports the driver asks for while it sets the pad up. Real-looking values: the
     *  driver divides by calibration ranges, so none of them may be zero. */
    private static void reply(int id, int rnum) throws IOException {
        byte[] d;
        if (rnum == 0x05) {                                  // calibration, 41 bytes
            ByteBuffer c = ByteBuffer.allocate(41).order(ByteOrder.LITTLE_ENDIAN);
            c.put(0, (byte) 0x05);
            short[] v = {0, 0, 0,                            // gyro pitch / yaw / roll bias
                    8800, -8800, 8800, -8800, 8800, -8800,   // pitch, yaw, roll: plus, minus
                    540, 540,                                // speed plus, minus
                    8192, -8192, 8192, -8192, 8192, -8192};  // accel x, y, z: plus, minus
            for (int i = 0; i < v.length; i++) c.putShort(1 + 2 * i, v[i]);
            d = c.array();
        } else if (rnum == 0x09) {                           // pairing info: the pad's MAC
            d = new byte[20];
            d[0] = 0x09;
            byte[] mac = {0x4C, 0x46, 0x6E, 0x69, 0x6C, 0x46};
            System.arraycopy(mac, 0, d, 1, 6);
        } else if (rnum == 0x20) {                           // firmware info
            d = new byte[64];
            d[0] = 0x20;
            ByteBuffer f = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN);
            f.putInt(24, 0x00000300);                        // hardware version
            f.putInt(28, 0x01000000);                        // firmware version
        } else {
            ByteBuffer r = ev(GET_REPORT_REPLY);
            r.putInt(4, id).putShort(8, (short) 5).putShort(10, (short) 0);   // EIO: no such report
            write(r);
            return;
        }
        ByteBuffer r = ev(GET_REPORT_REPLY);
        r.putInt(4, id).putShort(8, (short) 0).putShort(10, (short) d.length);
        r.position(12); r.put(d);
        write(r);
    }

    // GamepadView's bits
    private static final int A = 0x0001, B = 0x0002, X = 0x0008, Y = 0x0010, LB = 0x0040, RB = 0x0080,
            BACK = 0x0400, START_B = 0x0800, GUIDE = 0x1000, LS = 0x2000, RS = 0x4000;

    /** GamepadView's 15-byte state → the controller's 64-byte USB input report 0x01. */
    private static void input(byte[] s) throws IOException {
        ByteBuffer in = ByteBuffer.wrap(s).order(ByteOrder.LITTLE_ENDIAN);
        int lx = in.getShort(0) & 0xFFFF, ly = in.getShort(2) & 0xFFFF, rx = in.getShort(4) & 0xFFFF, ry = in.getShort(6) & 0xFFFF;
        int lt = in.getShort(8) & 0xFFFF, rt = in.getShort(10) & 0xFFFF, bt = in.getShort(12) & 0xFFFF, hat = s[14] & 0xFF;
        byte[] r = new byte[64];
        r[0] = 0x01;
        r[1] = (byte) (lx >> 8); r[2] = (byte) (ly >> 8); r[3] = (byte) (rx >> 8); r[4] = (byte) (ry >> 8);
        r[5] = (byte) Math.min(255, lt >> 7); r[6] = (byte) Math.min(255, rt >> 7);
        r[7] = (byte) seq++;
        int b0 = hat == 0 ? 8 : (hat - 1) & 7;                // hat: 0 up … 7 up-left, 8 none
        if ((bt & X) != 0) b0 |= 0x10;                        // square
        if ((bt & A) != 0) b0 |= 0x20;                        // cross
        if ((bt & B) != 0) b0 |= 0x40;                        // circle
        if ((bt & Y) != 0) b0 |= 0x80;                        // triangle
        int b1 = 0;
        if ((bt & LB) != 0) b1 |= 0x01;
        if ((bt & RB) != 0) b1 |= 0x02;
        if (lt > 16000) b1 |= 0x04;
        if (rt > 16000) b1 |= 0x08;
        if ((bt & BACK) != 0) b1 |= 0x10;                     // create
        if ((bt & START_B) != 0) b1 |= 0x20;                  // options
        if ((bt & LS) != 0) b1 |= 0x40;
        if ((bt & RS) != 0) b1 |= 0x80;
        int b2 = (bt & GUIDE) != 0 ? 0x01 : 0;                // PS
        r[8] = (byte) b0; r[9] = (byte) b1; r[10] = (byte) b2;
        r[33] = (byte) 0x80; r[37] = (byte) 0x80;             // both touch points: not touching
        ByteBuffer e = ev(INPUT2);
        e.putShort(4, (short) r.length);
        e.position(6); e.put(r);
        write(e);
    }
}
