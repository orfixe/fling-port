// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import java.net.URL;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The text side of TvAudio (the TV behind a box), with no Android in it — so
 *  android/test/TvAudioCheck.java checks it on a plain JVM.
 *
 *  The box's CEC names its TV's maker by an IEEE OUI (the CEC "vendor id"); that picks the
 *  TV's own network remote for the volume. A maker with no remote of its own in Flingport gets the
 *  plain UPnP MediaRenderer RenderingControl (Sony Bravia and most DLNA TVs): its control URL
 *  comes from the device description an SSDP search points to. */
final class TvAudioProto {
    private TvAudioProto() {}

    static final int SAMSUNG = 0x0000F0, LG = 0x00E091, SONY = 0x080046, PHILIPS = 0x00903E,
            PANASONIC = 0x008045, SHARP = 0x08001F;

    /** Android key codes (as Atv's), here so this file needs no Android. */
    static final int VOL_UP = 24, VOL_DOWN = 25, MUTE = 164;

    private static final Pattern TV_LINE = Pattern.compile("logical_address: 0x00 .*?vendor_id: (\\d+)");

    /** The TV's CEC vendor id from `dumpsys hdmi_control` (logical address 0), or null. */
    static Integer tvVendor(String dumpsys) {
        if (dumpsys == null) return null;
        for (String line : dumpsys.split("\n")) {
            Matcher m = TV_LINE.matcher(line);
            if (m.find()) try { return Integer.parseInt(m.group(1)); } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    /** What a box's `dumpsys hdmi_control` says about its HDMI-CEC bus (as desktop/fling_tvaudio.py
     *  and fling_cec.py read it). Only the lines of CEC_GREP are needed. */
    static final class Cec {
        /** The device's own CEC type: 4 a box (playback), 0 a TV; -1 not said. */
        int type = -1;
        /** A TV at address 0: its vendor id (null: it gave none) and the name it gives itself ("" none). */
        boolean tv;
        Integer tvVendor;
        String tvName = "";
        /** An AV receiver / soundbar at address 5, its name and vendor, and whether the sound
         *  goes through it (mSystemAudioActivated). */
        boolean avr, avrActive;
        String avrName = "";
        Integer avrVendor;
        /** The box passes its volume keys on over HDMI-CEC (then its own level stays fixed at the
         *  top): true, false, or null when it doesn't say. */
        Boolean forwards;
    }

    /** The `dumpsys hdmi_control` lines Cec needs (read-only on the box). */
    static final String CEC_GREP = "dumpsys hdmi_control | grep -E 'logical_address|mSystemAudioActivated|volume_control_enabled|"
            + "mHdmiCecVolumeControlEnabled|hdmi_cec_enabled|mHdmiControlEnabled|getCecLocalDeviceTypes|mIsCecAvailable'";

    private static final Pattern NAME = Pattern.compile("display_name: (.*?)(?:\\s+\\w+: |$)");
    private static final Pattern VENDOR = Pattern.compile("vendor_id: (0x[0-9a-fA-F]+|\\d+)");
    private static final Pattern TYPE = Pattern.compile("getCecLocalDeviceTypes: (\\d+)"), DTYPE = Pattern.compile("mDeviceType: (\\d+)"),
            SAM = Pattern.compile("mSystemAudioActivated: (\\w+)"),
            VOL = Pattern.compile("volume_control_enabled \\(int\\): (\\d)"), VOL_OLD = Pattern.compile("mHdmiCecVolumeControlEnabled[:=] ?(\\w+)"),
            ON = Pattern.compile("hdmi_cec_enabled \\(int\\): (\\d)"), ON_OLD = Pattern.compile("mHdmiControlEnabled[:=] ?(\\w+)");

    static Cec cec(String dumpsys) {
        Cec c = new Cec();
        if (dumpsys == null) return c;
        Boolean vol = null, on = null;
        for (String line : dumpsys.split("\r?\n")) {
            Matcher m;
            if ((m = TYPE.matcher(line)).find()) c.type = Integer.parseInt(m.group(1));
            else if (c.type < 0 && (m = DTYPE.matcher(line)).find()) c.type = Integer.parseInt(m.group(1));
            if (line.contains("logical_address: 0x00 ")) {
                c.tv = true;
                if (c.tvVendor == null) c.tvVendor = vendorOf(line);
                if (c.tvName.isEmpty()) c.tvName = nameOf(line);
            } else if (line.contains("logical_address: 0x05 ")) {
                c.avr = true;
                c.avrVendor = vendorOf(line);
                c.avrName = nameOf(line);
            }
            if ((m = SAM.matcher(line)).find()) c.avrActive = m.group(1).equalsIgnoreCase("true");
            // Android 12+: "volume_control_enabled (int): 1 (default: 1)"; older: mHdmiCecVolumeControlEnabled
            if ((m = VOL.matcher(line)).find()) vol = m.group(1).equals("1");
            else if (vol == null && (m = VOL_OLD.matcher(line)).find()) vol = isOn(m.group(1));
            if ((m = ON.matcher(line)).find()) on = m.group(1).equals("1");
            else if (on == null && (m = ON_OLD.matcher(line)).find()) on = isOn(m.group(1));
            if (line.contains("mIsCecAvailable: false")) on = false;
        }
        c.avrActive &= c.avr;
        // the setting stays "1" with HDMI-CEC itself off: nothing is passed on then
        c.forwards = Boolean.FALSE.equals(on) ? Boolean.FALSE : vol;
        return c;
    }

    private static boolean isOn(String v) { return v.equals("1") || v.equalsIgnoreCase("true"); }

    private static Integer vendorOf(String line) {
        Matcher m = VENDOR.matcher(line);
        if (!m.find()) return null;
        String v = m.group(1);
        try {
            int n = v.toLowerCase(Locale.ROOT).startsWith("0x") ? Integer.parseInt(v.substring(2), 16) : Integer.parseInt(v);
            return n > 0 && n < 0xFFFFFF ? n : null;              // 0 / 0xFFFFFF: it gave none
        } catch (NumberFormatException e) { return null; }
    }

    /** The name a device gives itself over CEC (its OSD name), cleaned; "" none. */
    private static String nameOf(String line) {
        Matcher m = NAME.matcher(line);
        if (!m.find()) return "";
        String s = m.group(1).replaceAll("[^\\p{L}\\p{N} .+()\\-]", "").trim();
        return s.length() > 40 ? s.substring(0, 40) : s;
    }

    /** A CEC name that says only what the device is ("TV", "AVR"): no name to show. */
    static boolean plainName(String n) {
        return n == null || n.trim().isEmpty() || n.trim().matches("(?i)(tv|avr|audio( system)?|soundbar|receiver|hdmi)");
    }

    /** A receiver's or soundbar's maker (its CEC vendor id, libCEC's list) as a word its UPnP
     *  description names, or null. */
    static String avrBrand(Integer vendor) {
        if (vendor == null) return null;
        switch (vendor) {
            case 0x00A0DE: return "yamaha";
            case 0x0005CD: return "denon";
            case 0x000678: return "marantz";
            case 0x0009B0: return "onkyo";
            case 0x00E036: return "pioneer";
            case 0x9C645E: case 0x001950: return "harman";
            default: return kind(vendor);
        }
    }

    /** A maker of receivers only: its brand alone picks the receiver among the renderers. */
    static boolean audioOnly(String brand) {
        return brand != null && brand.matches("yamaha|denon|marantz|onkyo|pioneer|harman");
    }

    /** A renderer (its manufacturer, name, model) is the receiver that calls itself `osd` over CEC,
     *  of maker `brand`: the maker, and for a maker of TVs too (a TV is a renderer as well) the
     *  CEC name inside its name or model. */
    static boolean isAvr(String brand, String osd, String... texts) {
        if (!ofBrand(brand, texts)) return false;
        if (audioOnly(brand)) return true;
        if (plainName(osd)) return false;
        String o = osd.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
        if (o.length() < 3) return false;
        for (String t : texts) if (t != null && t.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "").contains(o)) return true;
        return false;
    }

    /** The maker as a short word ("samsung", "lg", …), or null: a maker Flingport has no way to. */
    static String kind(int vendor) {
        switch (vendor) {
            case SAMSUNG: return "samsung";
            case LG: return "lg";
            case SONY: return "sony";
            case PHILIPS: return "philips";
            case PANASONIC: return "panasonic";
            case SHARP: return "sharp";
            default: return null;
        }
    }

    /** A device's name / model / manufacturer says it is this maker's ("LG" only as a word). */
    static boolean ofBrand(String kind, String... texts) {
        if (kind == null) return false;
        for (String t : texts) {
            if (t == null) continue;
            String s = " " + t.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ") + " ";
            if (kind.equals("lg") ? s.contains(" lg ") : s.contains(kind)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------ UPnP RenderingControl

    /** The LOCATION header of an SSDP answer, or null. */
    static String location(String ssdpReply) {
        if (ssdpReply == null) return null;
        for (String line : ssdpReply.split("\r?\n")) {
            int c = line.indexOf(':');
            if (c > 0 && line.substring(0, c).trim().equalsIgnoreCase("location")) {
                String v = line.substring(c + 1).trim();
                return v.startsWith("http://") ? v : null;
            }
        }
        return null;
    }

    /** {manufacturer, friendlyName, the RenderingControl control URL, modelName} from a device description
     *  fetched from `location`; null when it has no RenderingControl. */
    static String[] renderer(String xml, String location) {
        if (xml == null) return null;
        Matcher m = Pattern.compile("<service>(.*?)</service>", Pattern.DOTALL).matcher(xml);
        String ctl = null;
        while (m.find()) {
            String s = m.group(1);
            if (!WebOsProto.xml(s, "serviceType").contains(":service:RenderingControl:")) continue;
            ctl = WebOsProto.xml(s, "controlURL");
            break;
        }
        if (ctl == null || ctl.isEmpty()) return null;
        try {
            String base = WebOsProto.xml(xml, "URLBase");
            URL u = new URL(new URL(base.startsWith("http://") ? base : location), ctl);
            if (!"http".equals(u.getProtocol())) return null;
            return new String[]{WebOsProto.xml(xml, "manufacturer"), WebOsProto.xml(xml, "friendlyName"), u.toString(),
                    WebOsProto.xml(xml, "modelName")};
        } catch (Exception e) {
            return null;
        }
    }

    static String[] getMute() { return NetTvProto.soap(NetTvProto.UPNP_RC, "GetMute", "InstanceID", "0", "Channel", "Master"); }

    static String[] setMute(boolean on) {
        return NetTvProto.soap(NetTvProto.UPNP_RC, "SetMute", "InstanceID", "0", "Channel", "Master", "DesiredMute", on ? "1" : "0");
    }

    /** The mute from a GetMute answer: 1, 0, or -1 when it doesn't say. */
    static int muteOf(String xml) {
        String v = WebOsProto.xml(xml, "CurrentMute");
        return v.equals("1") || v.equalsIgnoreCase("true") ? 1 : v.equals("0") || v.equalsIgnoreCase("false") ? 0 : -1;
    }

    // ------------------------------------------------------------ keys

    /** Only the volume keys go to the TV behind a box: the name of `code` there, or null. */
    static String rokuVolumeKey(int code) {
        return code == VOL_UP || code == VOL_DOWN || code == MUTE ? NetTvProto.rokuKey(code) : null;
    }

    static String philipsVolumeKey(int code) {
        return code == VOL_UP || code == VOL_DOWN || code == MUTE ? NetTvProto.philipsKey(code) : null;
    }

    static String vieraVolumeKey(int code) {
        return code == VOL_UP || code == VOL_DOWN || code == MUTE ? NetTvProto.vieraKey(code) : null;
    }

    /** A volume key as a level (a TV with no keys: plain UPnP): one step, within 0–100. */
    static int stepped(int level, int code) {
        if (level < 0) return -1;
        return Math.max(0, Math.min(100, level + (code == VOL_UP ? 1 : code == VOL_DOWN ? -1 : 0)));
    }
}
