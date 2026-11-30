// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import java.util.ArrayList;
import java.util.List;

/** JVM self-check of the Roku / Philips JointSpace / Panasonic Viera protocol code
 *  (NetTvProto.java), no TV needed:
 *    cd android && javac -d build/check src/app/fling/WebOsProto.java src/app/fling/NetTvProto.java \
 *      test/NetTvCheck.java && java -ea -cp build/check app.fling.NetTvCheck
 *  The sample answers have the shape these TVs send; what Flingport sends is compared with the
 *  protocols' public descriptions. It checks the text only: what a real TV does with it is
 *  not checked here. */
public final class NetTvCheck {
    // one line CI reads (.github/workflows/tests.yml): name, checks run, failures
    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("CHECKS NetTvCheck " + NetTvCheck.checks + " " + NetTvCheck.failures)));
    }

    private static int failures, checks;

    public static void main(String[] a) {
        roku();
        philips();
        viera();
        System.out.println(failures == 0 ? "NetTvCheck: all " + checks + " checks passed" : "NetTvCheck: " + failures + " of " + checks + " FAILED");
        if (failures != 0) System.exit(1);
    }

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) { failures++; System.out.println("FAILED: " + what); }
    }

    private static void eq(String what, Object got, Object want) {
        check(what + " — got " + got + ", want " + want, want == null ? got == null : want.equals(got));
    }

    private static void roku() {
        eq("roku up", NetTvProto.rokuKey(19), "Up");
        eq("roku ok", NetTvProto.rokuKey(23), "Select");
        eq("roku back", NetTvProto.rokuKey(4), "Back");
        eq("roku home", NetTvProto.rokuKey(3), "Home");
        eq("roku vol+", NetTvProto.rokuKey(24), "VolumeUp");
        eq("roku mute", NetTvProto.rokuKey(164), "VolumeMute");
        eq("roku play/pause", NetTvProto.rokuKey(85), "Play");
        eq("roku rewind", NetTvProto.rokuKey(89), "Rev");
        eq("roku delete", NetTvProto.rokuKey(67), "Backspace");
        eq("roku unknown key", NetTvProto.rokuKey(9999), null);
        eq("roku power is not a plain key", NetTvProto.rokuKey(26), null);
        eq("roku key path", NetTvProto.rokuKeyPath("Home"), "/keypress/Home");
        eq("roku letter", NetTvProto.rokuLit('a'), "/keypress/Lit_a");
        eq("roku cyrillic letter", NetTvProto.rokuLit(0x0436), "/keypress/Lit_%D0%B6");
        eq("roku space", NetTvProto.rokuLit(' '), "/keypress/Lit_%20");
        eq("roku emoji", NetTvProto.rokuLit(0x1F600), "/keypress/Lit_%F0%9F%98%80");

        String info = "<?xml version=\"1.0\" encoding=\"UTF-8\" ?>\n<device-info>\n<udn>x</udn>\n<vendor-name>TCL</vendor-name>\n"
                + "<model-name>55S425</model-name>\n<friendly-device-name>55&quot; TCL Roku TV</friendly-device-name>\n"
                + "<friendly-model-name>TCL•55S425</friendly-model-name>\n<user-device-name>Living &amp; Room</user-device-name>\n"
                + "<wifi-mac>aa:bb:cc:dd:ee:ff</wifi-mac>\n<ethernet-mac>11:22:33:44:55:66</ethernet-mac>\n"
                + "<supports-ethernet>true</supports-ethernet>\n<is-tv>true</is-tv>\n<power-mode>PowerOn</power-mode>\n</device-info>";
        String[] i = NetTvProto.rokuInfo(info);
        check("roku info", i != null);
        eq("roku name", i[0], "Living & Room");
        eq("roku model", i[1], "TCL•55S425");
        eq("roku mac (cable)", i[2], "11:22:33:44:55:66");
        eq("roku is a tv", i[3], "1");
        eq("roku power", i[4], "PowerOn");
        String[] box = NetTvProto.rokuInfo("<device-info><model-name>Roku Express</model-name><vendor-name>Roku</vendor-name>"
                + "<wifi-mac>aa:bb:cc:00:11:22</wifi-mac><supports-ethernet>false</supports-ethernet></device-info>");
        eq("roku box name", box[0], "Roku");
        eq("roku box model", box[1], "Roku Roku Express");
        eq("roku box mac (wifi)", box[2], "aa:bb:cc:00:11:22");
        eq("roku box is no tv", box[3], "");
        eq("not a roku", NetTvProto.rokuInfo("<html>router</html>"), null);

        String appsXml = "<apps>\n<app id=\"12\" type=\"appl\" version=\"4.2\">Netflix</app>\n"
                + "<app id=\"837\" subtype=\"rsga\" type=\"appl\" version=\"2.1\">YouTube</app>\n"
                + "<app id=\"tvinput.hdmi1\" type=\"tvin\" version=\"1.0.0\">HDMI 1</app>\n"
                + "<app id=\"13\" type=\"appl\" version=\"1\">Prime Video</app>\n"
                + "<app id=\"12\" type=\"appl\" version=\"4.2\">Netflix again</app>\n<app id=\"x y\" type=\"appl\">Bad id</app>\n"
                + "<app id=\"2285\" type=\"appl\" version=\"1\">Tom &amp; Jerry</app>\n</apps>";
        List<String[]> apps = NetTvProto.rokuApps(appsXml);
        eq("roku apps count", apps.size(), 5);
        eq("roku app name", apps.get(0)[0], "Netflix");
        eq("roku app id", apps.get(1)[1], "837");
        eq("roku input", apps.get(2)[1], "tvinput.hdmi1");
        eq("roku app entity", apps.get(4)[0], "Tom & Jerry");
        eq("roku no apps", NetTvProto.rokuApps("nothing").size(), 0);

        eq("roku launch a tile", NetTvProto.rokuLaunch("13", apps), "/launch/13");
        eq("roku launch youtube video", NetTvProto.rokuLaunch("https://www.youtube.com/watch?v=dQw4w9WgXcQ", apps),
                "/launch/837?contentId=dQw4w9WgXcQ&mediaType=live");
        eq("roku launch youtube app", NetTvProto.rokuLaunch("vnd.youtube.launch://", apps), "/launch/837");
        eq("roku launch netflix link", NetTvProto.rokuLaunch("netflix://", apps), "/launch/12");
        eq("roku launch prime", NetTvProto.rokuLaunch("https://app.primevideo.com", apps), "/launch/13");
        eq("roku app the TV lacks", NetTvProto.rokuLaunch("spotify://", apps), null);
        eq("roku web page", NetTvProto.rokuLaunch("https://example.com/page", apps), null);
        eq("roku youtube before the list is read", NetTvProto.rokuLaunch("https://youtu.be/dQw4w9WgXcQ", new ArrayList<>()),
                "/launch/837?contentId=dQw4w9WgXcQ&mediaType=live");
        eq("roku id before the list is read", NetTvProto.rokuLaunch("2285", new ArrayList<>()), "/launch/2285");
        eq("roku empty link", NetTvProto.rokuLaunch("  ", apps), null);

        eq("roku play video", NetTvProto.rokuPlay("http://192.168.1.5:8080/a b.mp4", "My film", "video/mp4"),
                "/input/15985?t=v&u=http%3A%2F%2F192.168.1.5%3A8080%2Fa%20b.mp4&videoName=My%20film&videoFormat=mp4");
        check("roku play hls", NetTvProto.rokuPlay("http://x/live.m3u8", null, "application/vnd.apple.mpegurl").endsWith("&videoFormat=hls"));
        check("roku play music", NetTvProto.rokuPlay("http://x/s.mp3", "Song", "audio/mpeg").startsWith("/input/15985?t=a&u=")
                && NetTvProto.rokuPlay("http://x/s.mp3", "Song", "audio/mpeg").endsWith("&songname=Song&songformat=mp3"));
        check("roku play photo", NetTvProto.rokuPlay("http://x/p.jpg", null, "image/jpeg").startsWith("/input/15985?t=p&u=http%3A%2F%2Fx%2Fp.jpg"));
    }

    private static void philips() {
        eq("philips up", NetTvProto.philipsKey(19), "CursorUp");
        eq("philips ok", NetTvProto.philipsKey(23), "Confirm");
        eq("philips power", NetTvProto.philipsKey(26), "Standby");
        eq("philips mute", NetTvProto.philipsKey(164), "Mute");
        eq("philips ch+", NetTvProto.philipsKey(166), "ChannelStepUp");
        eq("philips digit", NetTvProto.philipsKey(7 + 5), "Digit5");
        eq("philips red", NetTvProto.philipsKey(183), "RedColour");
        eq("philips unknown", NetTvProto.philipsKey(9999), null);
        eq("philips key body", NetTvProto.philipsKeyBody("VolumeUp"), "{\"key\":\"VolumeUp\"}");
        check("philips key body is JSON", WebOsProto.Json.parse(NetTvProto.philipsKeyBody("Home")) != null);

        String[] s = NetTvProto.philipsSystem("{\"menulanguage\":\"Dutch\",\"name\":\"Philips TV\",\"country\":\"Netherlands\","
                + "\"serialnumber\":\"x\",\"softwareversion\":\"QF2EU-0.150.73.0\",\"model\":\"55PFL6007T/12\"}");
        check("philips system v1", s != null);
        eq("philips name", s[0], "Philips TV");
        eq("philips model", s[1], "55PFL6007T/12");
        eq("philips api 1 by default", s[2], "1");
        String[] s5 = NetTvProto.philipsSystem("{\"name\":\"Bedroom\",\"model\":\"43PUS6101\",\"api_version\":{\"Major\":5,\"Minor\":0,\"Patch\":0}}");
        eq("philips api 5", s5[2], "5");
        eq("philips not json", NetTvProto.philipsSystem("<html>"), null);
        eq("philips other json", NetTvProto.philipsSystem("{\"status\":\"ok\"}"), null);
        eq("philips json array", NetTvProto.philipsSystem("[1,2]"), null);

        int[] v = NetTvProto.philipsVolume("{\"muted\":false,\"current\":18,\"min\":0,\"max\":60}");
        eq("philips volume %", v[0], 30);
        eq("philips not muted", v[1], 0);
        eq("philips max", v[3], 60);
        eq("philips muted", NetTvProto.philipsVolume("{\"muted\":true,\"current\":60,\"min\":0,\"max\":60}")[1], 1);
        eq("philips volume missing", NetTvProto.philipsVolume("{}")[0], -1);
        eq("philips set 50% of 60", NetTvProto.philipsVolumeBody(50, 0, 60), "{\"muted\":false,\"current\":30}");
        eq("philips set clamps", NetTvProto.philipsVolumeBody(250, 0, 60), "{\"muted\":false,\"current\":60}");
        List<String> macs = NetTvProto.philipsMacs("[{\"wake-on-lan\":\"Enabled\",\"type\":\"Wifi\",\"mac\":\"AA:BB:CC:DD:EE:01\"},"
                + "{\"wake-on-lan\":\"Enabled\",\"type\":\"Ethernet\",\"mac\":\"AA:BB:CC:DD:EE:02\"},{\"type\":\"x\",\"mac\":\"bad\"}]");
        eq("philips macs", macs.size(), 2);
        eq("philips cable first", macs.get(0), "aa:bb:cc:dd:ee:02");
        eq("philips no macs", NetTvProto.philipsMacs("{}").size(), 0);
    }

    private static void viera() {
        eq("viera vol+", NetTvProto.vieraKey(24), "NRC_VOLUP-ONOFF");
        eq("viera ok", NetTvProto.vieraKey(23), "NRC_ENTER-ONOFF");
        eq("viera back", NetTvProto.vieraKey(4), "NRC_RETURN-ONOFF");
        eq("viera power", NetTvProto.vieraKey(26), "NRC_POWER-ONOFF");
        eq("viera digit", NetTvProto.vieraKey(7), "NRC_D0-ONOFF");
        eq("viera unknown", NetTvProto.vieraKey(9999), null);
        String[] k = NetTvProto.vieraSendKey("NRC_MUTE-ONOFF");
        eq("viera soap action", k[0], "\"urn:panasonic-com:service:p00NetworkControl:1#X_SendKey\"");
        check("viera soap body", k[1].contains("<u:X_SendKey xmlns:u=\"urn:panasonic-com:service:p00NetworkControl:1\">"
                + "<X_KeyEvent>NRC_MUTE-ONOFF</X_KeyEvent></u:X_SendKey>") && k[1].startsWith("<?xml") && k[1].endsWith("</s:Body></s:Envelope>"));
        String[] g = NetTvProto.getVolume();
        eq("get volume action", g[0], "\"urn:schemas-upnp-org:service:RenderingControl:1#GetVolume\"");
        check("get volume body", g[1].contains("<InstanceID>0</InstanceID><Channel>Master</Channel>"));
        check("set volume body", NetTvProto.setVolume(140)[1].contains("<DesiredVolume>100</DesiredVolume>"));
        eq("volume answer", NetTvProto.volumeOf("<s:Envelope><s:Body><u:GetVolumeResponse><CurrentVolume>23</CurrentVolume></u:GetVolumeResponse></s:Body></s:Envelope>"), 23);
        eq("volume answer missing", NetTvProto.volumeOf("<s:Fault/>"), -1);
        String[] u = NetTvProto.avSetUri("http://192.168.1.5:8080/f.mp4?a=1&b=2", "Tom & <Jerry>", "video/mp4");
        eq("set uri action", u[0], "\"urn:schemas-upnp-org:service:AVTransport:1#SetAVTransportURI\"");
        check("set uri escapes the link", u[1].contains("<CurrentURI>http://192.168.1.5:8080/f.mp4?a=1&amp;b=2</CurrentURI>"));
        check("set uri escapes the metadata twice", u[1].contains("&lt;dc:title&gt;Tom &amp;amp; &amp;lt;Jerry&amp;gt;&lt;/dc:title&gt;")
                && !u[1].contains("<DIDL-Lite"));
        check("set uri music class", NetTvProto.avSetUri("http://x/a.mp3", "a", "audio/mpeg")[1].contains("object.item.audioItem.musicTrack"));
        check("play body", NetTvProto.avPlay()[1].contains("<Speed>1</Speed>"));
        String[] i = NetTvProto.vieraInfo("<root><device><friendlyName>Viera ST60</friendlyName><manufacturer>Panasonic</manufacturer>"
                + "<modelName>Panasonic VIErA</modelName><modelNumber>TX-P50ST60E</modelNumber>"
                + "<serviceType>urn:panasonic-com:service:p00NetworkControl:1</serviceType></device></root>");
        eq("viera name", i[0], "Viera ST60");
        eq("viera model", i[1], "TX-P50ST60E");
        eq("not a viera", NetTvProto.vieraInfo("<root><device><manufacturer>Other</manufacturer></device></root>"), null);
    }
}
