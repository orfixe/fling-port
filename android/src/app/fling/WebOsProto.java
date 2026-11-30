// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The text side of LG webOS's network remote (SSAP), with no Android in it — so
 *  android/test/WebOsCheck.java checks it on a plain JVM (there is no LG TV to try it on).
 *
 *  SSAP is JSON over a WebSocket (wss://TV:3001, older sets ws://TV:3000):
 *    → {"type":"register","id":…,"payload":{"pairingType":"PROMPT","client-key":…,"manifest":{…}}}
 *    ← {"type":"response",…,"payload":{"pairingType":"PROMPT"}}      the TV asks on its screen
 *    ← {"type":"registered",…,"payload":{"client-key":"…"}}          allowed; the key skips the question next time
 *    → {"type":"request","id":…,"uri":"ssap://…","payload":{…}}      ← {"type":"response"|"error",…}
 *  Remote keys go over a second WebSocket the TV names (getPointerInputSocket), as lines:
 *    type:button\nname:UP\n\n */
final class WebOsProto {
    private WebOsProto() {}

    static final String URI_POINTER = "ssap://com.webos.service.networkinput/getPointerInputSocket";
    static final String URI_VOLUME = "ssap://audio/getVolume";
    static final String URI_SET_VOLUME = "ssap://audio/setVolume";
    static final String URI_OFF = "ssap://system/turnOff";
    static final String URI_APPS = "ssap://com.webos.applicationManager/listLaunchPoints";
    static final String URI_LAUNCH = "ssap://system.launcher/launch";
    static final String URI_OPEN = "ssap://system.launcher/open";
    static final String URI_MEDIA = "ssap://media.viewer/open";
    static final String URI_TEXT = "ssap://com.webos.service.ime/insertText";
    static final String URI_DELETE = "ssap://com.webos.service.ime/deleteCharacters";
    static final String URI_ENTER = "ssap://com.webos.service.ime/sendEnterKey";
    static final String URI_NET = "ssap://com.webos.service.connectionmanager/getinfo";
    static final String URI_SW = "ssap://com.webos.service.update/getCurrentSWInformation";
    static final String URI_SYSTEM = "ssap://system/getSystemInfo";

    /** What Flingport asks the TV to allow (the TV shows one question for all of it). */
    static final String[] PERMISSIONS = {
            "LAUNCH", "LAUNCH_WEBAPP", "APP_TO_APP", "CONTROL_AUDIO", "CONTROL_DISPLAY", "CONTROL_POWER",
            "CONTROL_INPUT_JOYSTICK", "CONTROL_INPUT_MEDIA_PLAYBACK", "CONTROL_INPUT_MEDIA_RECORDING",
            "CONTROL_INPUT_TEXT", "CONTROL_INPUT_TV", "CONTROL_MOUSE_AND_KEYBOARD", "READ_CURRENT_CHANNEL",
            "READ_INPUT_DEVICE_LIST", "READ_INSTALLED_APPS", "READ_NETWORK_STATE", "READ_RUNNING_APPS",
            "READ_TV_CHANNEL_LIST", "WRITE_NOTIFICATION_TOAST"};

    // ------------------------------------------------------------ messages out

    static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    /** The first message: with the key the TV gave before it answers at once, without it it asks. */
    static String register(String id, String clientKey) {
        Map<String, Object> p = map("forcePairing", false, "pairingType", "PROMPT",
                "manifest", map("manifestVersion", 1, "permissions", Arrays.asList((Object[]) PERMISSIONS)));
        if (clientKey != null && !clientKey.isEmpty()) p.put("client-key", clientKey);
        return Json.str(map("type", "register", "id", id, "payload", p));
    }

    static String request(String id, String uri, Map<String, Object> payload) { return call("request", id, uri, payload); }

    /** As request, and the TV answers again on every change. */
    static String subscribe(String id, String uri) { return call("subscribe", id, uri, null); }

    private static String call(String type, String id, String uri, Map<String, Object> payload) {
        Map<String, Object> m = map("type", type, "id", id, "uri", uri);
        if (payload != null && !payload.isEmpty()) m.put("payload", payload);
        return Json.str(m);
    }

    /** Asks who is there; a webOS TV answers without asking the person anything. */
    static String hello(String id) { return Json.str(map("type", "hello", "id", id)); }

    static String button(String name) { return "type:button\nname:" + name + "\n\n"; }
    static String move(int dx, int dy, boolean drag) { return "type:move\ndx:" + dx + "\ndy:" + dy + "\ndown:" + (drag ? 1 : 0) + "\n\n"; }
    static String click() { return "type:click\n\n"; }
    static String scroll(int dx, int dy) { return "type:scroll\ndx:" + dx + "\ndy:" + dy + "\n\n"; }

    /** Android key code → the TV's button name; null when the TV has no such button (or it isn't
     *  a button: power, Enter and Delete of the keyboard, play/pause are sent another way). */
    static String buttonFor(int code) {
        switch (code) {
            case 19: return "UP";
            case 20: return "DOWN";
            case 21: return "LEFT";
            case 22: return "RIGHT";
            case 23: return "ENTER";                       // DPAD_CENTER: OK
            case 4: return "BACK";
            case 3: return "HOME";
            case 82: case 176: return "MENU";              // MENU, SETTINGS
            case 111: return "EXIT";                       // ESCAPE
            case 24: return "VOLUMEUP";
            case 25: return "VOLUMEDOWN";
            case 164: return "MUTE";
            case 166: return "CHANNELUP";
            case 167: return "CHANNELDOWN";
            case 126: return "PLAY";
            case 127: return "PAUSE";
            case 86: return "STOP";
            case 89: case 88: return "REWIND";             // REWIND, PREVIOUS
            case 90: case 87: return "FASTFORWARD";        // FAST_FORWARD, NEXT
            case 165: return "INFO";
            case 172: return "GUIDE";
            case 175: return "CC";
            case 178: return "INPUT_HUB";                  // TV_INPUT
            case 84: return "SEARCH";
            case 183: return "RED";
            case 184: return "GREEN";
            case 185: return "YELLOW";
            case 186: return "BLUE";
            default:
                if (code >= 7 && code <= 16) return String.valueOf(code - 7);   // digits
                return null;
        }
    }

    // ------------------------------------------------------------ messages in

    static final class Msg {
        String type = "", id = "", error = "";
        Map<String, Object> payload = new LinkedHashMap<>();
    }

    /** One message from the TV; null when it isn't one. */
    static Msg parse(String text) {
        Object o = Json.parse(text);
        if (!(o instanceof Map)) return null;
        Map<String, Object> m = Json.obj(o);
        Msg r = new Msg();
        r.type = Json.str(m, "type");
        r.id = Json.str(m, "id");
        r.error = Json.str(m, "error");
        r.payload = Json.obj(m.get("payload"));
        return r.type.isEmpty() ? null : r;
    }

    /** The key from "registered" (kept per TV: with it the TV doesn't ask again), or "". */
    static String clientKey(Msg m) { return m == null ? "" : Json.str(m.payload, "client-key"); }

    /** The answer to register that means "look at the TV: it asks". */
    static boolean prompting(Msg m) { return m != null && m.type.equals("response") && !Json.str(m.payload, "pairingType").isEmpty(); }

    /** The TV said no (403), as opposed to not answering or another error. */
    static boolean denied(Msg m) { return m != null && m.type.equals("error") && m.error.trim().startsWith("403"); }

    /** {level 0–100 or -1, muted 1/0} from getVolume, in either of the two shapes TVs send. */
    static int[] volume(Msg m) {
        if (m == null) return new int[]{-1, 0};
        Map<String, Object> p = m.payload, vs = Json.obj(p.get("volumeStatus"));
        long v = vs.isEmpty() ? Json.num(p, "volume", -1) : Json.num(vs, "volume", -1);
        boolean mute = vs.isEmpty() ? Json.bool(p, "muted") || Json.bool(p, "mute") : Json.bool(vs, "muteStatus");
        return new int[]{v < 0 ? -1 : (int) Math.min(100, v), mute ? 1 : 0};
    }

    /** The TV's home-screen apps from listLaunchPoints: {title, id, icon URL or ""}, in the TV's order. */
    static List<String[]> launchPoints(Msg m) {
        List<String[]> out = new ArrayList<>();
        if (m == null || !(m.payload.get("launchPoints") instanceof List)) return out;
        for (Object o : (List<?>) m.payload.get("launchPoints")) {
            Map<String, Object> a = Json.obj(o);
            String id = Json.str(a, "id"), title = Json.str(a, "title").trim();
            if (id.isEmpty() || title.isEmpty() || !id.matches("[A-Za-z0-9][\\w.\\-]{0,120}")) continue;
            boolean dup = false;
            for (String[] x : out) if (x[1].equals(id)) dup = true;
            if (dup) continue;
            String icon = Json.str(a, "icon");
            if (icon.isEmpty()) icon = Json.str(a, "largeIcon");
            out.add(new String[]{title, id, icon.matches("(?i)https?://.+") ? icon : ""});
            if (out.size() >= 200) break;
        }
        return out;
    }

    /** The TV's network card addresses (for Wake-on-LAN), lower case with colons; the cable first. */
    static List<String> macs(Msg m) {
        List<String> out = new ArrayList<>();
        if (m == null) return out;
        for (String s : new String[]{Json.str(Json.obj(m.payload.get("wiredInfo")), "macAddress"),
                Json.str(Json.obj(m.payload.get("wifiInfo")), "macAddress"), Json.str(m.payload, "device_id")}) {
            String hex = s.replaceAll("[^0-9a-fA-F]", "").toLowerCase(Locale.ROOT);
            if (hex.length() != 12 || !s.matches("[0-9a-fA-F:\\-. ]+") || hex.equals("000000000000")) continue;
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 12; i += 2) b.append(i == 0 ? "" : ":").append(hex, i, i + 2);
            if (!out.contains(b.toString())) out.add(b.toString());
        }
        return out;
    }

    /** {"wss"|"ws", port, path} of the socket the TV named for remote keys; null when it is no such address. */
    static String[] socket(String socketPath) {
        if (socketPath == null) return null;
        Matcher m = Pattern.compile("^(wss?)://(?:\\[[^\\]/]+\\]|[^/:\\s]+)(?::(\\d{1,5}))?(/[\\x21-\\x7e]*)?$").matcher(socketPath.trim());
        if (!m.matches()) return null;
        boolean tls = m.group(1).equals("wss");
        int port = m.group(2) == null ? (tls ? 443 : 80) : Integer.parseInt(m.group(2));
        if (port < 1 || port > 65535) return null;
        return new String[]{m.group(1), String.valueOf(port), m.group(3) == null ? "/" : m.group(3)};
    }

    // ------------------------------------------------------------ apps and links

    /** Well-known apps: a word in the link → a word in the TV's app id, and the usual id. */
    private static final String[][] APPS = {
            {"netflix", "netflix", "netflix"},
            {"primevideo", "amazon", "amazon"},
            {"amazon", "amazon", "amazon"},
            {"disney", "disney", "com.disney.disneyplus-prod"},
            {"spotify", "spotify", "spotify-beehive"},
            {"plex", "plex", "cdp-30"},
    };
    static final String YOUTUBE = "youtube.leanback.v4";

    /** What Atv.launch gets (a tile's id or link, a shared web page) → {uri, payload}; null when
     *  the TV has no such app. `apps`: the TV's own list (launchPoints), may be empty. */
    static Object[] launch(String link, List<String[]> apps) {
        if (link == null || link.trim().isEmpty()) return null;
        link = link.trim();
        for (String[] a : apps) if (a[1].equals(link)) return new Object[]{URI_LAUNCH, map("id", link)};
        String s = link.toLowerCase(Locale.ROOT);
        boolean web = s.startsWith("http://") || s.startsWith("https://");
        if (s.contains("youtube") || s.contains("youtu.be")) {
            Matcher yt = Pattern.compile("(?:v=|youtu\\.be/|shorts/|embed/|live/)([A-Za-z0-9_-]{6,})").matcher(link);
            Map<String, Object> p = map("id", idWith("youtube", YOUTUBE, apps));
            if (yt.find()) {                                // this video, not just the app
                p.put("contentId", "v=" + yt.group(1));
                p.put("params", map("contentTarget", "https://www.youtube.com/tv?v=" + yt.group(1)));
            }
            return new Object[]{URI_LAUNCH, p};
        }
        for (String[] k : APPS) if (s.contains(k[0])) return new Object[]{URI_LAUNCH, map("id", idWith(k[1], k[2], apps))};
        if (web) return new Object[]{URI_OPEN, map("target", link)};   // the TV's browser
        if (apps.isEmpty() && link.matches("[A-Za-z0-9][\\w.\\-]{0,120}")) return new Object[]{URI_LAUNCH, map("id", link)};   // the list isn't read yet
        return null;
    }

    /** The TV's own id of the app with this word in it (ids differ between years), else the usual one. */
    private static String idWith(String word, String usual, List<String[]> apps) {
        for (String[] a : apps) if (a[1].equals(usual)) return usual;
        for (String[] a : apps) if (a[1].toLowerCase(Locale.ROOT).contains(word)) return a[1];
        return usual;
    }

    /** A file or a stream by its URL, in the TV's own player. */
    static Map<String, Object> media(String url, String title, String mime) {
        String m = mime == null || mime.isEmpty() ? "video/mp4" : mime;
        return map("target", url, "title", title == null ? "" : title, "description", "", "mimeType", m, "iconSrc", "", "loop", false);
    }

    // ------------------------------------------------------------ finding TVs (SSDP, UPnP description)

    static final String ST_WEBOS = "urn:lge-com:service:webos-second-screen:1";
    static final String ST_RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1";

    static String search(String st) {
        return "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: " + st + "\r\n\r\n";
    }

    /** A header of an SSDP answer (any letter case), or null. */
    static String header(String response, String name) {
        if (response == null) return null;
        for (String line : response.split("\r?\n")) {
            int c = line.indexOf(':');
            if (c > 0 && line.substring(0, c).trim().equalsIgnoreCase(name)) return line.substring(c + 1).trim();
        }
        return null;
    }

    /** The SSDP answer itself says it is a webOS TV (then its description needn't say "LG"). */
    static boolean saysWebOs(String response) {
        String s = response == null ? "" : response.toLowerCase(Locale.ROOT);
        return s.contains("webos") || s.contains("urn:lge-com:");
    }

    /** The text of the first <tag> in a UPnP device description, or "". */
    static String xml(String xml, String tag) {
        if (xml == null) return "";
        Matcher m = Pattern.compile("<" + Pattern.quote(tag) + "(?:\\s[^>]*)?>([^<]*)</" + Pattern.quote(tag) + ">").matcher(xml);
        return m.find() ? m.group(1).trim().replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'") : "";
    }

    /** {name, model, uuid} from the TV's UPnP description; null when it isn't LG's (unless the
     *  SSDP answer already said webOS). */
    static String[] describe(String xml, boolean saidWebOs) {
        String maker = xml(xml, "manufacturer").toLowerCase(Locale.ROOT);
        boolean lg = maker.startsWith("lg") || maker.contains("lg electronics") || maker.contains("lge");
        if (!lg && !saidWebOs) return null;
        String name = xml(xml, "friendlyName"), model = xml(xml, "modelNumber");
        if (model.isEmpty()) model = xml(xml, "modelName");
        String uuid = xml(xml, "UDN").replaceFirst("^uuid:", "");
        return new String[]{name.isEmpty() ? "LG webOS TV" : name, model, uuid};
    }

    // ------------------------------------------------------------ small things

    /** The body of a whole HTTP/1.x answer read to the end ("Connection: close"); status 200 only. */
    static byte[] httpBody(byte[] raw) throws IOException {
        int end = -1;
        for (int i = 0; i + 3 < raw.length; i++)
            if (raw[i] == '\r' && raw[i + 1] == '\n' && raw[i + 2] == '\r' && raw[i + 3] == '\n') { end = i; break; }
        if (end < 0) throw new IOException("no HTTP header");
        String head = new String(raw, 0, end, StandardCharsets.ISO_8859_1);
        String status = head.split("\r\n", 2)[0];
        if (!status.matches("HTTP/1\\.[01] 200( .*)?")) throw new IOException(status);
        int at = end + 4;
        String te = header(head, "Transfer-Encoding");
        if (te == null || !te.toLowerCase(Locale.ROOT).contains("chunked")) {
            int len = raw.length - at;
            String cl = header(head, "Content-Length");
            if (cl != null && cl.matches("\\d{1,9}")) len = Math.min(len, Integer.parseInt(cl));
            return Arrays.copyOfRange(raw, at, at + len);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (true) {
            int nl = at;
            while (nl + 1 < raw.length && !(raw[nl] == '\r' && raw[nl + 1] == '\n')) nl++;
            if (nl + 1 >= raw.length) throw new IOException("chunk cut short");
            String size = new String(raw, at, nl - at, StandardCharsets.ISO_8859_1).split(";")[0].trim();
            if (!size.matches("[0-9a-fA-F]{1,7}")) throw new IOException("bad chunk");
            int n = Integer.parseInt(size, 16);
            at = nl + 2;
            if (n == 0) return out.toByteArray();
            if (at + n > raw.length) throw new IOException("chunk cut short");
            out.write(raw, at, n);
            at += n + 2;
        }
    }

    /** The Wake-on-LAN packet for this MAC; null when it isn't one. */
    static byte[] magic(String mac) {
        String hex = mac == null ? "" : mac.replaceAll("[^0-9a-fA-F]", "");
        if (hex.length() != 12) return null;
        byte[] p = new byte[6 + 16 * 6];
        for (int i = 0; i < 6; i++) p[i] = (byte) 0xff;
        for (int r = 0; r < 16; r++)
            for (int i = 0; i < 6; i++) p[6 + r * 6 + i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        return p;
    }

    // ------------------------------------------------------------ JSON

    /** JSON, as much as SSAP needs: objects are Maps, arrays Lists, numbers Long or Double.
     *  (Android's org.json isn't there on a plain JVM, and this code is checked on one.) */
    static final class Json {
        private Json() {}

        /** The value, or null when the text isn't JSON (never throws). */
        static Object parse(String s) {
            if (s == null) return null;
            try {
                Reader r = new Reader(s);
                Object v = r.value(0);
                r.space();
                return r.i == s.length() ? v : null;
            } catch (RuntimeException e) {
                return null;
            }
        }

        @SuppressWarnings("unchecked")
        static Map<String, Object> obj(Object o) { return o instanceof Map ? (Map<String, Object>) o : new LinkedHashMap<>(); }

        static String str(Map<String, Object> m, String k) {
            Object v = m.get(k);
            return v instanceof String ? (String) v : v instanceof Number || v instanceof Boolean ? String.valueOf(v) : "";
        }

        static long num(Map<String, Object> m, String k, long def) {
            Object v = m.get(k);
            if (v instanceof Number) return ((Number) v).longValue();
            if (v instanceof String && ((String) v).matches("-?\\d{1,18}")) return Long.parseLong((String) v);
            return def;
        }

        static boolean bool(Map<String, Object> m, String k) {
            Object v = m.get(k);
            return Boolean.TRUE.equals(v) || "true".equals(v) || v instanceof Number && ((Number) v).longValue() != 0;
        }

        static String str(Object o) {
            StringBuilder b = new StringBuilder();
            write(b, o);
            return b.toString();
        }

        private static void write(StringBuilder b, Object o) {
            if (o instanceof Map) {
                b.append('{');
                boolean first = true;
                for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) {
                    if (!first) b.append(',');
                    first = false;
                    quote(b, String.valueOf(e.getKey()));
                    b.append(':');
                    write(b, e.getValue());
                }
                b.append('}');
            } else if (o instanceof List) {
                b.append('[');
                boolean first = true;
                for (Object x : (List<?>) o) {
                    if (!first) b.append(',');
                    first = false;
                    write(b, x);
                }
                b.append(']');
            } else if (o instanceof String) quote(b, (String) o);
            else if (o instanceof Number || o instanceof Boolean) b.append(o);
            else if (o == null) b.append("null");
            else quote(b, o.toString());
        }

        private static void quote(StringBuilder b, String s) {
            b.append('"');
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '"' || c == '\\') b.append('\\').append(c);
                else if (c == '\n') b.append("\\n");
                else if (c == '\r') b.append("\\r");
                else if (c == '\t') b.append("\\t");
                else if (c < 0x20 || c == 0x2028 || c == 0x2029) b.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                else b.append(c);
            }
            b.append('"');
        }

        private static final class Reader {
            final String s;
            int i;

            Reader(String s) { this.s = s; }

            void space() { while (i < s.length() && " \t\r\n".indexOf(s.charAt(i)) >= 0) i++; }

            Object value(int depth) {
                if (depth > 40) throw new IllegalArgumentException("too deep");
                space();
                char c = s.charAt(i);
                if (c == '{') {
                    i++;
                    Map<String, Object> m = new LinkedHashMap<>();
                    space();
                    if (s.charAt(i) == '}') { i++; return m; }
                    while (true) {
                        space();
                        String k = string();
                        space();
                        if (s.charAt(i++) != ':') throw new IllegalArgumentException(":");
                        m.put(k, value(depth + 1));
                        space();
                        char d = s.charAt(i++);
                        if (d == '}') return m;
                        if (d != ',') throw new IllegalArgumentException(",");
                    }
                }
                if (c == '[') {
                    i++;
                    List<Object> l = new ArrayList<>();
                    space();
                    if (s.charAt(i) == ']') { i++; return l; }
                    while (true) {
                        l.add(value(depth + 1));
                        space();
                        char d = s.charAt(i++);
                        if (d == ']') return l;
                        if (d != ',') throw new IllegalArgumentException(",");
                    }
                }
                if (c == '"') return string();
                if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
                if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
                if (s.startsWith("null", i)) { i += 4; return null; }
                int from = i;
                while (i < s.length() && "+-.eE0123456789".indexOf(s.charAt(i)) >= 0) i++;
                String n = s.substring(from, i);
                if (n.matches("-?\\d{1,18}")) return Long.parseLong(n);
                return Double.parseDouble(n);                // not a number: NumberFormatException
            }

            String string() {
                if (s.charAt(i++) != '"') throw new IllegalArgumentException("\"");
                StringBuilder b = new StringBuilder();
                while (true) {
                    char c = s.charAt(i++);
                    if (c == '"') return b.toString();
                    if (c != '\\') { b.append(c); continue; }
                    char e = s.charAt(i++);
                    switch (e) {
                        case 'n': b.append('\n'); break;
                        case 't': b.append('\t'); break;
                        case 'r': b.append('\r'); break;
                        case 'b': b.append('\b'); break;
                        case 'f': b.append('\f'); break;
                        case 'u': b.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); i += 4; break;
                        default: b.append(e);              // \" \\ \/
                    }
                }
            }
        }
    }
}
