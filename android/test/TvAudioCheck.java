// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

/** JVM self-check of the TV-behind-a-box text code (TvAudioProto.java), no TV needed:
 *    cd android && javac -d build/check src/app/fling/WebOsProto.java src/app/fling/NetTvProto.java \
 *      src/app/fling/TvAudioProto.java test/TvAudioCheck.java && java -ea -cp build/check app.fling.TvAudioCheck
 *  The CEC vendor table, the dumpsys line, finding a renderer's RenderingControl, and what
 *  each maker's volume request looks like. What a real TV does with it is not checked here. */
public final class TvAudioCheck {
    // one line CI reads (.github/workflows/tests.yml): name, checks run, failures
    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("CHECKS TvAudioCheck " + TvAudioCheck.checks + " " + TvAudioCheck.failures)));
    }

    private static int failures, checks;

    public static void main(String[] a) {
        vendors();
        dumpsys();
        upnp();
        requests();
        System.out.println(failures == 0 ? "TvAudioCheck: all " + checks + " checks passed" : "TvAudioCheck: " + failures + " of " + checks + " FAILED");
        if (failures != 0) System.exit(1);
    }

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) { failures++; System.out.println("FAILED: " + what); }
    }

    private static void eq(String what, Object got, Object want) {
        check(what + " — got " + got + ", want " + want, want == null ? got == null : want.equals(got));
    }

    private static void vendors() {
        eq("samsung", TvAudioProto.kind(0x0000F0), "samsung");
        eq("samsung decimal", TvAudioProto.kind(240), "samsung");
        eq("lg", TvAudioProto.kind(0x00E091), "lg");
        eq("sony", TvAudioProto.kind(0x080046), "sony");
        eq("philips", TvAudioProto.kind(0x00903E), "philips");
        eq("panasonic", TvAudioProto.kind(0x008045), "panasonic");
        eq("sharp", TvAudioProto.kind(0x08001F), "sharp");
        eq("unknown", TvAudioProto.kind(0x123456), null);
        eq("none", TvAudioProto.kind(-1), null);
        eq("zero", TvAudioProto.kind(0), null);
        check("lg word", TvAudioProto.ofBrand("lg", "[LG] webOS TV OLED55C1"));
        check("lg electronics", TvAudioProto.ofBrand("lg", "LG Electronics."));
        check("lg not inside a word", !TvAudioProto.ofBrand("lg", "Bulgaria Lightning TV"));
        check("sony", TvAudioProto.ofBrand("sony", "Sony Corporation", ""));
        check("philips roku", TvAudioProto.ofBrand("philips", "Living room", "Philips•Roku TV"));
        check("not sharp", !TvAudioProto.ofBrand("sharp", "TCL•Roku TV", "Roku 7105X"));
        check("null texts", !TvAudioProto.ofBrand("sony", null, null));
        check("no kind", !TvAudioProto.ofBrand(null, "Sony"));
    }

    private static void dumpsys() {
        String d = "HdmiControlService:\n mHdmiCecVolumeControl: 1\n"
                + "  CEC: logical_address: 0x04 device_type: 4 cec_version: 5 vendor_id: 3075 display_name: Mi Box\n"
                + "  CEC: logical_address: 0x00 device_type: 0 cec_version: 5 vendor_id: 240 display_name: TV\n";
        eq("tv vendor", TvAudioProto.tvVendor(d), 240);
        eq("lg tv", TvAudioProto.tvVendor("logical_address: 0x00 device_type: 0 vendor_id: 57489 x"), 0x00E091);
        eq("no tv", TvAudioProto.tvVendor("logical_address: 0x04 vendor_id: 240"), null);
        eq("null", TvAudioProto.tvVendor(null), null);
        String mibox = "    mDeviceInfo: CEC: logical_address: 0x04 device_type: 4 cec_version: 5 vendor_id: 1877008 display_name: Mi TV Stick 4K power_status: 0 physical_address: 0x1000 port_id: 0\n"
                + "    CEC: logical_address: 0x00 device_type: 0 cec_version: 5 vendor_id: 240 display_name: TV power_status: 0 physical_address: 0x0000 port_id: -1\n";
        eq("a real box on a Samsung", TvAudioProto.kind(TvAudioProto.tvVendor(mibox)), "samsung");
    }

    private static void upnp() {
        String reply = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nLocation: http://192.168.1.20:52323/dmr.xml\r\n"
                + "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n";
        eq("location", TvAudioProto.location(reply), "http://192.168.1.20:52323/dmr.xml");
        eq("no location", TvAudioProto.location("HTTP/1.1 200 OK\r\nST: x\r\n\r\n"), null);
        eq("https location refused", TvAudioProto.location("LOCATION: https://x/y\r\n"), null);
        String sony = "<?xml version=\"1.0\"?><root xmlns=\"urn:schemas-upnp-org:device-1-0\"><device>"
                + "<deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>"
                + "<friendlyName>BRAVIA KD-55X85J</friendlyName><manufacturer>Sony Corporation</manufacturer>"
                + "<serviceList><service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>"
                + "<controlURL>/upnp/control/AVTransport</controlURL></service>"
                + "<service>\n<serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>\n"
                + "<serviceId>urn:upnp-org:serviceId:RenderingControl</serviceId>"
                + "<controlURL>/upnp/control/RenderingControl</controlURL></service></serviceList></device></root>";
        String[] r = TvAudioProto.renderer(sony, "http://192.168.1.20:52323/dmr.xml");
        check("sony renderer", r != null);
        if (r != null) {
            eq("sony maker", r[0], "Sony Corporation");
            eq("sony name", r[1], "BRAVIA KD-55X85J");
            eq("sony control", r[2], "http://192.168.1.20:52323/upnp/control/RenderingControl");
        }
        String rel = sony.replace("/upnp/control/RenderingControl<", "rc/control<").replace("<device>", "<URLBase>http://192.168.1.20:8080/</URLBase><device>");
        String[] r2 = TvAudioProto.renderer(rel, "http://192.168.1.20:52323/dmr.xml");
        eq("url base", r2 == null ? null : r2[2], "http://192.168.1.20:8080/rc/control");
        eq("no rendering control", TvAudioProto.renderer(sony.replace("RenderingControl:1", "ConnectionManager:1"), "http://h/"), null);
        eq("not xml", TvAudioProto.renderer(null, "http://h/"), null);
    }

    private static void requests() {
        String[] gm = TvAudioProto.getMute();
        eq("getmute action", gm[0], "\"urn:schemas-upnp-org:service:RenderingControl:1#GetMute\"");
        check("getmute body", gm[1].contains("<u:GetMute xmlns:u=\"urn:schemas-upnp-org:service:RenderingControl:1\"><InstanceID>0</InstanceID><Channel>Master</Channel></u:GetMute>"));
        check("setmute on", TvAudioProto.setMute(true)[1].contains("<DesiredMute>1</DesiredMute>"));
        check("setmute off", TvAudioProto.setMute(false)[1].contains("<DesiredMute>0</DesiredMute>"));
        eq("mute 1", TvAudioProto.muteOf("<s:Body><u:GetMuteResponse><CurrentMute>1</CurrentMute></u:GetMuteResponse>"), 1);
        eq("mute false", TvAudioProto.muteOf("<CurrentMute>false</CurrentMute>"), 0);
        eq("mute none", TvAudioProto.muteOf("<x/>"), -1);
        check("setvolume", NetTvProto.setVolume(23)[1].contains("<Channel>Master</Channel><DesiredVolume>23</DesiredVolume>"));
        check("setvolume capped", NetTvProto.setVolume(140)[1].contains("<DesiredVolume>100</DesiredVolume>"));
        eq("getvolume answer", NetTvProto.volumeOf("<u:GetVolumeResponse><CurrentVolume>17</CurrentVolume></u:GetVolumeResponse>"), 17);

        eq("roku up", TvAudioProto.rokuVolumeKey(24), "VolumeUp");
        eq("roku down", TvAudioProto.rokuVolumeKey(25), "VolumeDown");
        eq("roku mute", TvAudioProto.rokuVolumeKey(164), "VolumeMute");
        eq("roku no home", TvAudioProto.rokuVolumeKey(3), null);
        eq("roku no ok", TvAudioProto.rokuVolumeKey(23), null);
        eq("roku path", NetTvProto.rokuKeyPath(TvAudioProto.rokuVolumeKey(24)), "/keypress/VolumeUp");
        eq("philips up", TvAudioProto.philipsVolumeKey(24), "VolumeUp");
        eq("philips mute", TvAudioProto.philipsVolumeKey(164), "Mute");
        eq("philips no power", TvAudioProto.philipsVolumeKey(26), null);
        eq("viera down", TvAudioProto.vieraVolumeKey(25), "NRC_VOLDOWN-ONOFF");
        eq("viera mute", TvAudioProto.vieraVolumeKey(164), "NRC_MUTE-ONOFF");
        eq("viera no power", TvAudioProto.vieraVolumeKey(26), null);
        check("viera key body", NetTvProto.vieraSendKey("NRC_VOLUP-ONOFF")[1].contains("<X_KeyEvent>NRC_VOLUP-ONOFF</X_KeyEvent>"));

        int[] pv = NetTvProto.philipsVolume("{\"muted\":true,\"current\":30,\"min\":0,\"max\":60}");
        eq("philips level", pv[0], 50);
        eq("philips muted", pv[1], 1);
        eq("philips body", NetTvProto.philipsVolumeBody(50, 0, 60), "{\"muted\":false,\"current\":30}");

        eq("step up", TvAudioProto.stepped(10, 24), 11);
        eq("step down", TvAudioProto.stepped(10, 25), 9);
        eq("step floor", TvAudioProto.stepped(0, 25), 0);
        eq("step cap", TvAudioProto.stepped(100, 24), 100);
        eq("step unknown", TvAudioProto.stepped(-1, 24), -1);
    }
}
