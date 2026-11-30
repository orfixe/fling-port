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

    /** {manufacturer, friendlyName, the RenderingControl control URL} from a device description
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
            return new String[]{WebOsProto.xml(xml, "manufacturer"), WebOsProto.xml(xml, "friendlyName"), u.toString()};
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
