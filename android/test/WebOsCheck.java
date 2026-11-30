// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** JVM self-check of the LG webOS protocol code (WebOsProto.java), no TV needed:
 *    cd android && javac -d build/check src/app/fling/WebOsProto.java test/WebOsCheck.java \
 *      && java -ea -cp build/check app.fling.WebOsCheck
 *  The sample messages have the shape webOS TVs send over SSAP (registration, volume in both
 *  of its forms, launch points, network info) and over SSDP / UPnP; what Flingport sends is read
 *  back with the same JSON reader and compared field by field. It checks the text only: what
 *  a real TV does with it is not checked here. */
public final class WebOsCheck {
    // one line CI reads (.github/workflows/tests.yml): name, checks run, failures
    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("CHECKS WebOsCheck " + WebOsCheck.checks + " " + WebOsCheck.failures)));
    }

    private static int failures, checks;

    public static void main(String[] a) throws Exception {
        json();
        register();
        requests();
        pointer();
        replies();
        apps();
        finding();
        small();
        System.out.println(failures == 0 ? "WebOsCheck: all passed" : "WebOsCheck: " + failures + " FAILED");
        if (failures != 0) System.exit(1);
    }

    private static Map<String, Object> obj(String json) { return WebOsProto.Json.obj(WebOsProto.Json.parse(json)); }

    private static void json() {
        Map<String, Object> m = obj(" {\"a\" : 1, \"b\":[true,false,null,-2.5,\"x\\n\\u0416\\\"\\/\"], \"c\":{\"d\":{}} , \"e\":[] } ");
        check("json number", Long.valueOf(1).equals(m.get("a")));
        List<?> b = (List<?>) m.get("b");
        check("json array", b.size() == 5 && Boolean.TRUE.equals(b.get(0)) && b.get(2) == null && Double.valueOf(-2.5).equals(b.get(3)));
        check("json escapes", "x\nЖ\"/".equals(b.get(4)));
        check("json nested", obj(WebOsProto.Json.str(m)).equals(m));
        check("json round trip of text", "\"a\\\"b\\\\c\\n\\u0001Ж\"".equals(WebOsProto.Json.str("a\"b\\c\n\u0001Ж")));
        for (String bad : new String[]{"", "{", "{\"a\":}", "[1,]", "{\"a\":1}x", "\"abc", "nul", "{\"a\" 1}", "{a:1}", "[1 2]", "\"\\u12\""})
            check("json refuses " + bad, WebOsProto.Json.parse(bad) == null);
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 5000; i++) deep.append('[');
        check("json refuses a bomb", WebOsProto.Json.parse(deep.toString()) == null);
        check("json null text", WebOsProto.Json.parse(null) == null);
    }

    private static void register() {
        Map<String, Object> m = obj(WebOsProto.register("reg", null));
        Map<String, Object> p = WebOsProto.Json.obj(m.get("payload"));
        check("register type", "register".equals(m.get("type")) && "reg".equals(m.get("id")));
        check("register asks with a prompt", "PROMPT".equals(p.get("pairingType")) && Boolean.FALSE.equals(p.get("forcePairing")));
        check("register without a key", !p.containsKey("client-key"));
        Map<String, Object> man = WebOsProto.Json.obj(p.get("manifest"));
        List<?> perms = (List<?>) man.get("permissions");
        check("manifest", Long.valueOf(1).equals(man.get("manifestVersion")) && perms.size() == WebOsProto.PERMISSIONS.length);
        for (String need : new String[]{"LAUNCH", "CONTROL_AUDIO", "CONTROL_POWER", "CONTROL_INPUT_TEXT",
                "CONTROL_MOUSE_AND_KEYBOARD", "READ_INSTALLED_APPS", "READ_NETWORK_STATE"})
            check("permission " + need, perms.contains(need));
        p = WebOsProto.Json.obj(obj(WebOsProto.register("reg", "0123abcd")).get("payload"));
        check("register with the key", "0123abcd".equals(p.get("client-key")));
        check("register with an empty key", !WebOsProto.Json.obj(obj(WebOsProto.register("reg", "")).get("payload")).containsKey("client-key"));
    }

    private static void requests() {
        same("request", WebOsProto.request("c1", WebOsProto.URI_OFF, null),
                "{\"type\":\"request\",\"id\":\"c1\",\"uri\":\"ssap://system/turnOff\"}");
        same("request with payload", WebOsProto.request("c2", WebOsProto.URI_SET_VOLUME, WebOsProto.map("volume", 17)),
                "{\"type\":\"request\",\"id\":\"c2\",\"uri\":\"ssap://audio/setVolume\",\"payload\":{\"volume\":17}}");
        same("subscribe", WebOsProto.subscribe("vol", WebOsProto.URI_VOLUME),
                "{\"type\":\"subscribe\",\"id\":\"vol\",\"uri\":\"ssap://audio/getVolume\"}");
        same("text", WebOsProto.request("c3", WebOsProto.URI_TEXT, WebOsProto.map("text", "Привет \"мир\"\n", "replace", 0)),
                "{\"type\":\"request\",\"id\":\"c3\",\"uri\":\"ssap://com.webos.service.ime/insertText\","
                        + "\"payload\":{\"text\":\"Привет \\\"мир\\\"\\n\",\"replace\":0}}");
        same("delete", WebOsProto.request("c4", WebOsProto.URI_DELETE, WebOsProto.map("count", 1)),
                "{\"type\":\"request\",\"id\":\"c4\",\"uri\":\"ssap://com.webos.service.ime/deleteCharacters\",\"payload\":{\"count\":1}}");
        same("hello", WebOsProto.hello("hello"), "{\"type\":\"hello\",\"id\":\"hello\"}");
        check("uris", WebOsProto.URI_POINTER.equals("ssap://com.webos.service.networkinput/getPointerInputSocket")
                && WebOsProto.URI_APPS.equals("ssap://com.webos.applicationManager/listLaunchPoints")
                && WebOsProto.URI_ENTER.equals("ssap://com.webos.service.ime/sendEnterKey")
                && WebOsProto.URI_LAUNCH.equals("ssap://system.launcher/launch")
                && WebOsProto.URI_OPEN.equals("ssap://system.launcher/open"));
    }

    private static void pointer() {
        same("button", WebOsProto.button("UP"), "type:button\nname:UP\n\n");
        same("move", WebOsProto.move(3, -4, false), "type:move\ndx:3\ndy:-4\ndown:0\n\n");
        same("drag", WebOsProto.move(0, 1, true), "type:move\ndx:0\ndy:1\ndown:1\n\n");
        same("click", WebOsProto.click(), "type:click\n\n");
        same("scroll", WebOsProto.scroll(0, -10), "type:scroll\ndx:0\ndy:-10\n\n");
        // Android key codes (android.view.KeyEvent) → the TV's buttons
        int[] codes = {19, 20, 21, 22, 23, 4, 3, 82, 24, 25, 164, 166, 167, 126, 127, 86, 89, 90, 7, 16};
        String[] names = {"UP", "DOWN", "LEFT", "RIGHT", "ENTER", "BACK", "HOME", "MENU", "VOLUMEUP", "VOLUMEDOWN", "MUTE",
                "CHANNELUP", "CHANNELDOWN", "PLAY", "PAUSE", "STOP", "REWIND", "FASTFORWARD", "0", "9"};
        for (int i = 0; i < codes.length; i++) check("key " + codes[i], names[i].equals(WebOsProto.buttonFor(codes[i])));
        check("power, play/pause, Enter and Delete are not buttons", WebOsProto.buttonFor(26) == null
                && WebOsProto.buttonFor(85) == null && WebOsProto.buttonFor(66) == null && WebOsProto.buttonFor(67) == null);
        check("unknown key", WebOsProto.buttonFor(9999) == null && WebOsProto.buttonFor(-1) == null);
        same("socket wss", String.join(" ", WebOsProto.socket("wss://192.168.1.20:3001/resources/3c2f6a/netinput.pointer.sock")),
                "wss 3001 /resources/3c2f6a/netinput.pointer.sock");
        same("socket ws", String.join(" ", WebOsProto.socket("ws://192.168.1.20:3000/resources/ab/netinput.pointer.sock")),
                "ws 3000 /resources/ab/netinput.pointer.sock");
        for (String bad : new String[]{null, "", "http://192.168.1.20:3000/x", "wss://192.168.1.20:99999/x", "wss://h:3001/a b", "wss:///x"})
            check("socket refuses " + bad, WebOsProto.socket(bad) == null);
    }

    private static void replies() {
        WebOsProto.Msg m = WebOsProto.parse("{\"type\":\"response\",\"id\":\"reg\",\"payload\":{\"pairingType\":\"PROMPT\",\"returnValue\":true}}");
        check("the TV asks", m != null && WebOsProto.prompting(m) && !WebOsProto.denied(m) && WebOsProto.clientKey(m).isEmpty());
        m = WebOsProto.parse("{\"type\":\"registered\",\"id\":\"reg\",\"payload\":{\"client-key\":\"a7f2c9d04e\"}}");
        check("registered", m != null && m.type.equals("registered") && m.id.equals("reg") && "a7f2c9d04e".equals(WebOsProto.clientKey(m)) && !WebOsProto.prompting(m));
        m = WebOsProto.parse("{\"type\":\"error\",\"id\":\"reg\",\"error\":\"403 User denied access\",\"payload\":{}}");
        check("denied", m != null && WebOsProto.denied(m) && !WebOsProto.prompting(m));
        m = WebOsProto.parse("{\"type\":\"error\",\"id\":\"reg\",\"error\":\"409 timeout\"}");
        check("timed out is not denied", m != null && !WebOsProto.denied(m) && m.payload.isEmpty());
        m = WebOsProto.parse("{\"type\":\"response\",\"id\":\"ptr\",\"payload\":{\"returnValue\":true,"
                + "\"socketPath\":\"wss://192.168.1.20:3001/resources/3c2f6a/netinput.pointer.sock\"}}");
        check("pointer socket", m != null && WebOsProto.socket(WebOsProto.Json.str(m.payload, "socketPath")) != null);
        // volume: older sets, newer sets, muted, nonsense
        int[] v = WebOsProto.volume(WebOsProto.parse("{\"type\":\"response\",\"id\":\"vol\",\"payload\":{\"returnValue\":true,\"scenario\":\"mastervolume_tv_speaker\",\"volume\":12,\"muted\":false}}"));
        check("volume, older", v[0] == 12 && v[1] == 0);
        v = WebOsProto.volume(WebOsProto.parse("{\"type\":\"response\",\"id\":\"vol\",\"payload\":{\"returnValue\":true,\"callerId\":\"secondscreen.client\","
                + "\"volumeStatus\":{\"activeStatus\":true,\"adjustVolume\":true,\"maxVolume\":100,\"muteStatus\":true,\"volume\":7,\"mode\":\"normal\",\"soundOutput\":\"tv_speaker\"}}}"));
        check("volume, newer, muted", v[0] == 7 && v[1] == 1);
        v = WebOsProto.volume(WebOsProto.parse("{\"type\":\"response\",\"id\":\"vol\",\"payload\":{\"returnValue\":false}}"));
        check("volume unknown", v[0] == -1);
        v = WebOsProto.volume(WebOsProto.parse("{\"type\":\"response\",\"id\":\"vol\",\"payload\":{\"volume\":250,\"mute\":true}}"));
        check("volume capped", v[0] == 100 && v[1] == 1);
        check("volume of nothing", WebOsProto.volume(null)[0] == -1);
        // network cards
        m = WebOsProto.parse("{\"type\":\"response\",\"id\":\"net\",\"payload\":{\"returnValue\":true,"
                + "\"wiredInfo\":{\"macAddress\":\"A8:23:FE:01:02:03\"},\"wifiInfo\":{\"macAddress\":\"a8-23-fe-0a-0b-0c\"}}}");
        same("macs", String.join(" ", WebOsProto.macs(m)), "a8:23:fe:01:02:03 a8:23:fe:0a:0b:0c");
        m = WebOsProto.parse("{\"type\":\"response\",\"id\":\"sw\",\"payload\":{\"returnValue\":true,\"product_name\":\"webOSTV 6.0\",\"device_id\":\"a8:23:fe:01:02:03\"}}");
        same("mac from software info", String.join(" ", WebOsProto.macs(m)), "a8:23:fe:01:02:03");
        m = WebOsProto.parse("{\"type\":\"response\",\"id\":\"net\",\"payload\":{\"wiredInfo\":{\"macAddress\":\"00:00:00:00:00:00\"},\"device_id\":\"not a mac at all\"}}");
        check("no mac", WebOsProto.macs(m).isEmpty() && WebOsProto.macs(null).isEmpty());
        // not messages
        for (String bad : new String[]{"", "hello", "[]", "{}", "{\"id\":\"x\"}", "{\"type\":5,\"payload\":7}".replace("5", "\"\""), null})
            check("not a message: " + bad, WebOsProto.parse(bad) == null);
        m = WebOsProto.parse("{\"type\":\"response\",\"id\":7,\"payload\":\"oops\"}");
        check("odd fields don't break it", m != null && m.id.equals("7") && m.payload.isEmpty() && WebOsProto.launchPoints(m).isEmpty());
    }

    private static void apps() {
        WebOsProto.Msg m = WebOsProto.parse("{\"type\":\"response\",\"id\":\"apps\",\"payload\":{\"returnValue\":true,\"subscribed\":false,\"launchPoints\":["
                + "{\"id\":\"com.webos.app.livetv\",\"title\":\"Live TV\",\"icon\":\"http://192.168.1.20:3000/resources/aa11/livetv.png\",\"launchPointId\":\"com.webos.app.livetv_default\",\"removable\":false},"
                + "{\"id\":\"youtube.leanback.v4\",\"title\":\"YouTube\",\"icon\":\"https://192.168.1.20:3001/resources/bb22/icon.png\",\"largeIcon\":\"\"},"
                + "{\"id\":\"netflix\",\"title\":\" Netflix \",\"largeIcon\":\"http://192.168.1.20:3000/resources/cc33/large.png\"},"
                + "{\"id\":\"com.disney.disneyplus-prod\",\"title\":\"Disney+\",\"icon\":\"/usr/palm/applications/x/icon.png\"},"
                + "{\"id\":\"netflix\",\"title\":\"Netflix again\"},"
                + "{\"id\":\"\",\"title\":\"no id\"},{\"id\":\"bad id/../x\",\"title\":\"bad\"},{\"id\":\"untitled\",\"title\":\"\"},\"junk\",7]}}");
        List<String[]> l = WebOsProto.launchPoints(m);
        check("launch points", l.size() == 4);
        same("launch point 1", String.join("|", l.get(0)), "Live TV|com.webos.app.livetv|http://192.168.1.20:3000/resources/aa11/livetv.png");
        same("launch point 2", String.join("|", l.get(1)), "YouTube|youtube.leanback.v4|https://192.168.1.20:3001/resources/bb22/icon.png");
        same("launch point 3", String.join("|", l.get(2)), "Netflix|netflix|http://192.168.1.20:3000/resources/cc33/large.png");
        same("launch point 4: an icon that is no URL", String.join("|", l.get(3)), "Disney+|com.disney.disneyplus-prod|");
        check("no launch points", WebOsProto.launchPoints(null).isEmpty()
                && WebOsProto.launchPoints(WebOsProto.parse("{\"type\":\"response\",\"payload\":{\"launchPoints\":{}}}")).isEmpty());

        same("a tile of the TV", launch("com.webos.app.livetv", l), "ssap://system.launcher/launch {\"id\":\"com.webos.app.livetv\"}");
        same("YouTube video", launch("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=5", l),
                "ssap://system.launcher/launch {\"id\":\"youtube.leanback.v4\",\"contentId\":\"v=dQw4w9WgXcQ\","
                        + "\"params\":{\"contentTarget\":\"https://www.youtube.com/tv?v=dQw4w9WgXcQ\"}}");
        same("YouTube short link", launch("https://youtu.be/dQw4w9WgXcQ", new ArrayList<>()),
                "ssap://system.launcher/launch {\"id\":\"youtube.leanback.v4\",\"contentId\":\"v=dQw4w9WgXcQ\","
                        + "\"params\":{\"contentTarget\":\"https://www.youtube.com/tv?v=dQw4w9WgXcQ\"}}");
        same("YouTube, the app", launch("vnd.youtube.launch://", l), "ssap://system.launcher/launch {\"id\":\"youtube.leanback.v4\"}");
        List<String[]> other = new ArrayList<>();
        other.add(new String[]{"YouTube", "youtube.leanback.v5", ""});
        other.add(new String[]{"Disney+", "com.disney.disneyplus-next", ""});
        same("YouTube under another id", launch("vnd.youtube.launch://", other), "ssap://system.launcher/launch {\"id\":\"youtube.leanback.v5\"}");
        same("Disney+ under another id", launch("https://www.disneyplus.com", other), "ssap://system.launcher/launch {\"id\":\"com.disney.disneyplus-next\"}");
        same("Netflix", launch("netflix://", l), "ssap://system.launcher/launch {\"id\":\"netflix\"}");
        same("Prime Video", launch("https://app.primevideo.com", l), "ssap://system.launcher/launch {\"id\":\"amazon\"}");
        same("a web page", launch("https://example.org/a?b=1", l), "ssap://system.launcher/open {\"target\":\"https://example.org/a?b=1\"}");
        same("an id before the list is read", launch("com.webos.app.browser", new ArrayList<>()), "ssap://system.launcher/launch {\"id\":\"com.webos.app.browser\"}");
        same("a file in the TV's player", WebOsProto.Json.str(WebOsProto.media("http://192.168.1.5:8080/a.mp4", "Clip", null)),
                "{\"target\":\"http://192.168.1.5:8080/a.mp4\",\"title\":\"Clip\",\"description\":\"\",\"mimeType\":\"video/mp4\",\"iconSrc\":\"\",\"loop\":false}");
        check("media uri", WebOsProto.URI_MEDIA.equals("ssap://media.viewer/open"));
        check("an app this TV doesn't have", WebOsProto.launch("org.xbmc.kodi", l) == null);
        check("nothing to open", WebOsProto.launch(null, l) == null && WebOsProto.launch("  ", l) == null && WebOsProto.launch("market://launch?id=x", l) == null);
    }

    private static String launch(String link, List<String[]> apps) {
        Object[] r = WebOsProto.launch(link, apps);
        return r == null ? "null" : r[0] + " " + WebOsProto.Json.str(r[1]);
    }

    private static void finding() {
        String search = WebOsProto.search(WebOsProto.ST_WEBOS);
        check("M-SEARCH", search.startsWith("M-SEARCH * HTTP/1.1\r\n") && search.endsWith("\r\n\r\n")
                && search.contains("\r\nST: urn:lge-com:service:webos-second-screen:1\r\n") && search.contains("MAN: \"ssdp:discover\""));
        String lg = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nEXT:\r\nLocation: http://192.168.1.20:1754/\r\n"
                + "SERVER: WebOS/4.1.0 UPnP/1.0\r\nST: urn:lge-com:service:webos-second-screen:1\r\n"
                + "USN: uuid:1a2b3c4d-0000-1111-2222-333344445555::urn:lge-com:service:webos-second-screen:1\r\n\r\n";
        same("LOCATION, any case", WebOsProto.header(lg, "LOCATION"), "http://192.168.1.20:1754/");
        check("empty and missing headers", "".equals(WebOsProto.header(lg, "ext")) && WebOsProto.header(lg, "X-None") == null && WebOsProto.header(null, "ST") == null);
        check("says webOS", WebOsProto.saysWebOs(lg));
        String other = "HTTP/1.1 200 OK\r\nLOCATION: http://192.168.1.30:9197/dmr\r\nSERVER: SHP, UPnP/1.0, Samsung UPnP SDK/1.0\r\n"
                + "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n";
        check("another maker's renderer doesn't", !WebOsProto.saysWebOs(other) && !WebOsProto.saysWebOs(null));
        String xml = "<?xml version=\"1.0\"?><root xmlns=\"urn:schemas-upnp-org:device-1-0\"><device>"
                + "<deviceType>urn:schemas-upnp-org:device:Basic:1</deviceType><friendlyName>[LG] webOS TV OLED55C1 &amp; Co</friendlyName>"
                + "<manufacturer>LG Electronics</manufacturer><modelName>LG Smart TV</modelName><modelNumber>OLED55C14LB</modelNumber>"
                + "<UDN>uuid:1a2b3c4d-0000-1111-2222-333344445555</UDN></device></root>";
        same("description", String.join("|", WebOsProto.describe(xml, false)), "[LG] webOS TV OLED55C1 & Co|OLED55C14LB|1a2b3c4d-0000-1111-2222-333344445555");
        String samsung = "<root><device><friendlyName>[TV] Samsung Q80</friendlyName><manufacturer>Samsung Electronics</manufacturer>"
                + "<modelName>UE55</modelName><UDN>uuid:9</UDN></device></root>";
        check("another maker's TV is refused", WebOsProto.describe(samsung, false) == null && WebOsProto.describe("", false) == null && WebOsProto.describe(null, false) == null);
        same("a bare description of a TV that said webOS", String.join("|", WebOsProto.describe("<root/>", true)), "LG webOS TV||");
        same("model name when there is no number", WebOsProto.describe("<d><manufacturer>LGE</manufacturer><modelName>55UJ6300</modelName></d>", false)[1], "55UJ6300");
    }

    private static void small() throws Exception {
        byte[] plain = "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: 4\r\n\r\nPNG!trailing".getBytes(StandardCharsets.ISO_8859_1);
        same("http body by length", new String(WebOsProto.httpBody(plain), StandardCharsets.ISO_8859_1), "PNG!");
        byte[] close = "HTTP/1.0 200 OK\r\nServer: x\r\n\r\nto the end".getBytes(StandardCharsets.ISO_8859_1);
        same("http body to the end", new String(WebOsProto.httpBody(close), StandardCharsets.ISO_8859_1), "to the end");
        byte[] chunked = "HTTP/1.1 200 OK\r\ntransfer-encoding: Chunked\r\n\r\n4;x=1\r\nWiki\r\n5\r\npedia\r\n0\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1);
        same("http body in chunks", new String(WebOsProto.httpBody(chunked), StandardCharsets.ISO_8859_1), "Wikipedia");
        for (String bad : new String[]{"HTTP/1.1 404 Not Found\r\n\r\nno", "garbage", "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nab",
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\nzz\r\nab\r\n0\r\n\r\n", "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n4\r\nab"}) {
            boolean threw = false;
            try { WebOsProto.httpBody(bad.getBytes(StandardCharsets.ISO_8859_1)); } catch (java.io.IOException e) { threw = true; }
            check("http refuses: " + bad.split("\r\n")[0] + " / " + bad.length(), threw);
        }
        byte[] wol = WebOsProto.magic("a8:23:fe:01:02:03");
        check("wake packet size", wol != null && wol.length == 102);
        boolean ok = wol != null;
        for (int i = 0; ok && i < 6; i++) ok = (wol[i] & 0xff) == 0xff;
        int[] mac = {0xa8, 0x23, 0xfe, 0x01, 0x02, 0x03};
        for (int r = 0; ok && r < 16; r++) for (int i = 0; i < 6; i++) ok &= (wol[6 + r * 6 + i] & 0xff) == mac[i];
        check("wake packet", ok);
        check("wake refuses a bad MAC", WebOsProto.magic("a8:23:fe") == null && WebOsProto.magic(null) == null && WebOsProto.magic("") == null);
    }

    private static void same(String name, String got, String want) {
        checks++;
        if (want.equals(got)) return;
        failures++;
        System.out.println("FAIL " + name + "\n  got:  " + got + "\n  want: " + want);
    }

    private static void check(String name, boolean ok) {
        checks++;
        if (ok) return;
        failures++;
        System.out.println("FAIL " + name);
    }
}
