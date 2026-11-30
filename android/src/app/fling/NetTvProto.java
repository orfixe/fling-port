// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The text side of three more TV systems' network remotes, with no Android in it — so
 *  android/test/NetTvCheck.java checks it on a plain JVM (there are no such TVs to try it on).
 *
 *  Roku (TCL, Hisense, Sharp, Philips… "Roku TV", and Roku boxes): the External Control
 *  Protocol, plain HTTP on port 8060.
 *    POST /keypress/Home · POST /keypress/Lit_%D0%B6 (a character) · GET /query/apps ·
 *    POST /launch/12 · GET /query/device-info · GET /query/icon/12
 *  Philips TVs without Android TV: JointSpace, JSON over HTTP on port 1925.
 *    GET /system → {"api_version":{"Major":5}, "name":…, "model":…}; then under /5/:
 *    POST input/key {"key":"VolumeUp"} · GET / POST audio/volume {"muted":false,"current":18,"min":0,"max":60}
 *  Panasonic Viera: UPnP SOAP on port 55000.
 *    POST /nrc/control_0  X_SendKey <X_KeyEvent>NRC_VOLUP-ONOFF</X_KeyEvent>
 *    POST /dmr/control_0  RenderingControl GetVolume / SetVolume, AVTransport SetAVTransportURI / Play */
final class NetTvProto {
    private NetTvProto() {}

    static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            return "";
        }
    }

    static String esc(String s) {
        return (s == null ? "" : s).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /** The first quoted value of this attribute-less tag, entities undone; "" when absent. */
    static String xml(String xml, String tag) { return WebOsProto.xml(xml, tag); }

    private static String digit(int code) { return code >= 7 && code <= 16 ? String.valueOf(code - 7) : null; }

    // ------------------------------------------------------------ Roku

    static final int ROKU_PORT = 8060;
    static final String ROKU_ST = "roku:ecp";
    /** "Play on Roku": the player every Roku has for a file or a stream by its URL. */
    static final String ROKU_PLAYER = "15985";

    /** Android key code → the Roku key; null when it has none. Power is not here: see Roku.key. */
    static String rokuKey(int code) {
        switch (code) {
            case 19: return "Up";
            case 20: return "Down";
            case 21: return "Left";
            case 22: return "Right";
            case 23: return "Select";                      // DPAD_CENTER: OK
            case 66: return "Enter";                       // the keyboard's Enter
            case 67: return "Backspace";
            case 4: return "Back";
            case 3: return "Home";
            case 24: return "VolumeUp";
            case 25: return "VolumeDown";
            case 164: return "VolumeMute";
            case 85: case 126: case 127: return "Play";    // one key: play / pause
            case 89: case 88: return "Rev";
            case 90: case 87: return "Fwd";
            case 165: case 82: case 176: return "Info";    // the * key: options
            case 166: return "ChannelUp";
            case 167: return "ChannelDown";
            case 84: return "Search";
            default: return null;
        }
    }

    static String rokuKeyPath(String key) { return "/keypress/" + key; }

    /** One typed character as a key press. */
    static String rokuLit(int codePoint) { return "/keypress/Lit_" + enc(new String(Character.toChars(codePoint))); }

    /** {name, model, mac, "1" for a TV (not a box), power mode} from /query/device-info; null when it isn't one. */
    static String[] rokuInfo(String xml) {
        if (xml == null || !xml.contains("<device-info")) return null;
        String name = xml(xml, "user-device-name");
        if (name.isEmpty()) name = xml(xml, "friendly-device-name");
        if (name.isEmpty()) name = xml(xml, "default-device-name");
        String model = xml(xml, "friendly-model-name");
        if (model.isEmpty()) model = (xml(xml, "vendor-name") + " " + xml(xml, "model-name")).trim();
        String mac = xml(xml, "ethernet-mac");
        if (mac.isEmpty() || !"true".equals(xml(xml, "supports-ethernet"))) {
            String wifi = xml(xml, "wifi-mac");
            if (!wifi.isEmpty()) mac = wifi;
        }
        return new String[]{name.isEmpty() ? "Roku" : name, model, mac,
                "true".equals(xml(xml, "is-tv")) ? "1" : "", xml(xml, "power-mode")};
    }

    /** The apps from /query/apps: {name, id}, in the TV's order (its inputs, "tvinput.hdmi1", too). */
    static List<String[]> rokuApps(String xml) {
        List<String[]> out = new ArrayList<>();
        if (xml == null) return out;
        Matcher m = Pattern.compile("<app\\s+([^>]*)>([^<]*)</app>").matcher(xml);
        while (m.find() && out.size() < 300) {
            Matcher id = Pattern.compile("\\bid=\"([A-Za-z0-9][\\w.\\-]{0,60})\"").matcher(m.group(1));
            String name = m.group(2).trim().replace("&amp;", "&").replace("&apos;", "'").replace("&quot;", "\"")
                    .replace("&lt;", "<").replace("&gt;", ">");
            if (!id.find() || name.isEmpty()) continue;
            boolean dup = false;
            for (String[] x : out) if (x[1].equals(id.group(1))) dup = true;
            if (!dup) out.add(new String[]{name, id.group(1)});
        }
        return out;
    }

    private static String rokuAppId(String word, String usual, List<String[]> apps) {
        for (String[] a : apps) if (a[0].toLowerCase(Locale.ROOT).replace(" ", "").contains(word)) return a[1];
        return apps.isEmpty() ? usual : null;             // the list is read and has none: not on this TV
    }

    /** What Atv.launch gets (a tile's id, an app's link, a shared page) → the path to POST;
     *  null when the TV has no such app (it has no browser for plain pages). */
    static String rokuLaunch(String link, List<String[]> apps) {
        if (link == null || link.trim().isEmpty()) return null;
        link = link.trim();
        for (String[] a : apps) if (a[1].equals(link)) return "/launch/" + link;
        String s = link.toLowerCase(Locale.ROOT);
        if (s.contains("youtube") || s.contains("youtu.be")) {
            String id = rokuAppId("youtube", "837", apps);
            if (id == null) return null;
            Matcher yt = Pattern.compile("(?:v=|youtu\\.be/|shorts/|embed/|live/)([A-Za-z0-9_-]{6,})").matcher(link);
            return "/launch/" + id + (yt.find() ? "?contentId=" + yt.group(1) + "&mediaType=live" : "");
        }
        String[][] known = {{"netflix", "12"}, {"primevideo", "13"}, {"amazon", "13"}, {"disney", "291097"},
                {"spotify", "22297"}, {"plex", "13535"}, {"tubi", "41468"}};
        for (String[] k : known)
            if (s.contains(k[0])) {
                String id = rokuAppId(k[0].equals("primevideo") || k[0].equals("amazon") ? "prime" : k[0], k[1], apps);
                return id == null ? null : "/launch/" + id;
            }
        if (apps.isEmpty() && link.matches("[A-Za-z0-9][\\w.\\-]{0,60}") && !s.contains("://")) return "/launch/" + link;
        return null;
    }

    /** A file or a stream by its URL in "Play on Roku": video, music or a photo. */
    static String rokuPlay(String url, String title, String mime) {
        String m = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
        String name = enc(title == null ? "" : title);
        if (m.startsWith("image/")) return "/input/" + ROKU_PLAYER + "?t=p&u=" + enc(url) + "&tr=crossfade";
        if (m.startsWith("audio/"))
            return "/input/" + ROKU_PLAYER + "?t=a&u=" + enc(url) + "&songname=" + name + "&songformat="
                    + (m.contains("mp4") || m.contains("aac") || m.contains("m4a") ? "m4a" : m.contains("flac") ? "flac" : "mp3");
        String fmt = m.contains("mpegurl") || url.toLowerCase(Locale.ROOT).contains(".m3u8") ? "hls"
                : m.contains("matroska") ? "mkv" : m.contains("dash") ? "dash" : "mp4";
        return "/input/" + ROKU_PLAYER + "?t=v&u=" + enc(url) + "&videoName=" + name + "&videoFormat=" + fmt;
    }

    // ------------------------------------------------------------ Philips (JointSpace)

    static final int PHILIPS_PORT = 1925;

    static String philipsKey(int code) {
        switch (code) {
            case 19: return "CursorUp";
            case 20: return "CursorDown";
            case 21: return "CursorLeft";
            case 22: return "CursorRight";
            case 23: case 66: return "Confirm";
            case 4: return "Back";
            case 3: return "Home";
            case 24: return "VolumeUp";
            case 25: return "VolumeDown";
            case 164: return "Mute";
            case 26: return "Standby";
            case 85: return "PlayPause";
            case 126: return "Play";
            case 127: return "Pause";
            case 86: return "Stop";
            case 89: return "Rewind";
            case 90: return "FastForward";
            case 87: return "Next";
            case 88: return "Previous";
            case 165: return "Info";
            case 166: return "ChannelStepUp";
            case 167: return "ChannelStepDown";
            case 175: return "Subtitle";
            case 178: return "Source";
            case 82: case 176: return "Options";
            case 84: return "Find";
            case 183: return "RedColour";
            case 184: return "GreenColour";
            case 185: return "YellowColour";
            case 186: return "BlueColour";
            default: return digit(code) == null ? null : "Digit" + digit(code);
        }
    }

    static String philipsKeyBody(String key) { return "{\"key\":\"" + key + "\"}"; }

    /** {name, model, API version} from GET /system; null when it isn't a JointSpace answer. */
    static String[] philipsSystem(String json) {
        Object o = WebOsProto.Json.parse(json);
        if (!(o instanceof Map)) return null;
        Map<String, Object> m = WebOsProto.Json.obj(o);
        if (!m.containsKey("api_version") && !m.containsKey("menulanguage") && !m.containsKey("softwareversion")
                && !(m.containsKey("name") && m.containsKey("model"))) return null;
        long major = WebOsProto.Json.num(WebOsProto.Json.obj(m.get("api_version")), "Major", 1);
        String name = WebOsProto.Json.str(m, "name").trim();
        return new String[]{name.isEmpty() ? "Philips TV" : name, WebOsProto.Json.str(m, "model").trim(),
                String.valueOf(major < 1 || major > 9 ? 1 : major)};
    }

    /** {level 0–100 or -1, muted 1/0, the TV's own minimum, maximum} from GET audio/volume. */
    static int[] philipsVolume(String json) {
        Map<String, Object> m = WebOsProto.Json.obj(WebOsProto.Json.parse(json));
        long cur = WebOsProto.Json.num(m, "current", -1), min = WebOsProto.Json.num(m, "min", 0), max = WebOsProto.Json.num(m, "max", 60);
        if (cur < 0 || max <= min) return new int[]{-1, 0, 0, 60};
        int pct = (int) Math.round((Math.min(max, Math.max(min, cur)) - min) * 100.0 / (max - min));
        return new int[]{pct, WebOsProto.Json.bool(m, "muted") ? 1 : 0, (int) min, (int) max};
    }

    /** The body that sets 0–100 on a TV whose own scale is min…max. */
    static String philipsVolumeBody(int pct, int min, int max) {
        int v = min + (int) Math.round(Math.max(0, Math.min(100, pct)) * (max - min) / 100.0);
        return "{\"muted\":false,\"current\":" + v + "}";
    }

    /** The network cards' addresses from GET network/devices (for Wake-on-LAN); the cable first. */
    static List<String> philipsMacs(String json) {
        List<String> wired = new ArrayList<>(), other = new ArrayList<>();
        Object o = WebOsProto.Json.parse(json);
        if (o instanceof List)
            for (Object x : (List<?>) o) {
                Map<String, Object> d = WebOsProto.Json.obj(x);
                String mac = WebOsProto.Json.str(d, "mac");
                if (WebOsProto.magic(mac) == null) continue;
                (WebOsProto.Json.str(d, "type").toLowerCase(Locale.ROOT).contains("eth") ? wired : other).add(mac.toLowerCase(Locale.ROOT));
            }
        wired.addAll(other);
        return wired;
    }

    // ------------------------------------------------------------ Panasonic Viera

    static final int VIERA_PORT = 55000;
    static final String VIERA_NRC = "urn:panasonic-com:service:p00NetworkControl:1";
    static final String UPNP_RC = "urn:schemas-upnp-org:service:RenderingControl:1";
    static final String UPNP_AVT = "urn:schemas-upnp-org:service:AVTransport:1";
    static final String VIERA_NRC_PATH = "/nrc/control_0", VIERA_DMR_PATH = "/dmr/control_0", VIERA_DESC = "/nrc/ddd.xml";

    static String vieraKey(int code) {
        String k;
        switch (code) {
            case 19: k = "UP"; break;
            case 20: k = "DOWN"; break;
            case 21: k = "LEFT"; break;
            case 22: k = "RIGHT"; break;
            case 23: case 66: k = "ENTER"; break;
            case 4: k = "RETURN"; break;
            case 3: k = "HOME"; break;
            case 24: k = "VOLUP"; break;
            case 25: k = "VOLDOWN"; break;
            case 164: k = "MUTE"; break;
            case 26: k = "POWER"; break;
            case 126: case 85: k = "PLAY"; break;
            case 127: k = "PAUSE"; break;
            case 86: k = "STOP"; break;
            case 89: k = "REW"; break;
            case 90: k = "FF"; break;
            case 87: k = "SKIP_NEXT"; break;
            case 88: k = "SKIP_PREV"; break;
            case 165: k = "INFO"; break;
            case 166: k = "CH_UP"; break;
            case 167: k = "CH_DOWN"; break;
            case 172: k = "EPG"; break;
            case 175: k = "STTL"; break;
            case 178: k = "CHG_INPUT"; break;
            case 82: case 176: k = "MENU"; break;
            case 111: k = "CANCEL"; break;
            case 183: k = "RED"; break;
            case 184: k = "GREEN"; break;
            case 185: k = "YELLOW"; break;
            case 186: k = "BLUE"; break;
            default:
                if (digit(code) == null) return null;
                k = "D" + digit(code);
        }
        return "NRC_" + k + "-ONOFF";
    }

    /** A UPnP SOAP call: {the SOAPACTION header's value, the body}. `args`: name, value, name, value… */
    static String[] soap(String service, String action, String... args) {
        StringBuilder b = new StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
                + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>"
                + "<u:" + action + " xmlns:u=\"" + service + "\">");
        for (int i = 0; i + 1 < args.length; i += 2) b.append('<').append(args[i]).append('>').append(esc(args[i + 1])).append("</").append(args[i]).append('>');
        b.append("</u:").append(action).append("></s:Body></s:Envelope>");
        return new String[]{"\"" + service + "#" + action + "\"", b.toString()};
    }

    static String[] vieraSendKey(String key) { return soap(VIERA_NRC, "X_SendKey", "X_KeyEvent", key); }
    static String[] getVolume() { return soap(UPNP_RC, "GetVolume", "InstanceID", "0", "Channel", "Master"); }
    static String[] setVolume(int level) {
        return soap(UPNP_RC, "SetVolume", "InstanceID", "0", "Channel", "Master", "DesiredVolume", String.valueOf(Math.max(0, Math.min(100, level))));
    }
    static String[] avPlay() { return soap(UPNP_AVT, "Play", "InstanceID", "0", "Speed", "1"); }

    /** Hands the TV's player a file or a stream by its URL (then avPlay starts it). */
    static String[] avSetUri(String url, String title, String mime) {
        String m = mime == null || mime.isEmpty() ? "video/mp4" : mime;
        String cls = m.startsWith("audio/") ? "object.item.audioItem.musicTrack" : m.startsWith("image/") ? "object.item.imageItem.photo" : "object.item.videoItem";
        String didl = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
                + "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\"><item id=\"0\" parentID=\"-1\" restricted=\"1\">"
                + "<dc:title>" + esc(title == null || title.isEmpty() ? "Flingport" : title) + "</dc:title><upnp:class>" + cls + "</upnp:class>"
                + "<res protocolInfo=\"http-get:*:" + esc(m) + ":*\">" + esc(url) + "</res></item></DIDL-Lite>";
        return soap(UPNP_AVT, "SetAVTransportURI", "InstanceID", "0", "CurrentURI", url, "CurrentURIMetaData", didl);
    }

    /** The level from a GetVolume answer, or -1. */
    static int volumeOf(String xml) {
        String v = xml(xml, "CurrentVolume");
        return v.matches("\\d{1,3}") ? Math.min(100, Integer.parseInt(v)) : -1;
    }

    /** {name, model} from the TV's description (/nrc/ddd.xml); null when it isn't a Viera with this remote. */
    static String[] vieraInfo(String xml) {
        if (xml == null || !(xml.contains("p00NetworkControl") || xml(xml, "manufacturer").toLowerCase(Locale.ROOT).contains("panasonic"))) return null;
        String name = xml(xml, "friendlyName"), model = xml(xml, "modelNumber");
        if (model.isEmpty()) model = xml(xml, "modelName");
        return new String[]{name.isEmpty() ? "Panasonic Viera" : name, model};
    }
}
