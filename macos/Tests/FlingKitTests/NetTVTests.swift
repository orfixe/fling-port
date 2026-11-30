// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Testing
import Foundation
@testable import FlingKit

/// Port: the LG / Roku / Philips / Panasonic requests (NetTVProto), against the same answers as
/// android/test/NetTvCheck.java and WebOsCheck.java — no TV needed.
struct NetTVTests {

    // MARK: Roku

    @Test func rokuKeys() {
        #expect(NetTVProto.rokuKey(19) == "Up")
        #expect(NetTVProto.rokuKey(23) == "Select")
        #expect(NetTVProto.rokuKey(164) == "VolumeMute")
        #expect(NetTVProto.rokuKey(85) == "Play")
        #expect(NetTVProto.rokuKey(26) == nil)            // power goes another way
        #expect(NetTVProto.rokuKey(9999) == nil)
        #expect(NetTVProto.rokuKeyPath("Home") == "/keypress/Home")
        #expect(NetTVProto.rokuLit("a") == "/keypress/Lit_a")
        #expect(NetTVProto.rokuLit("ж") == "/keypress/Lit_%D0%B6")
        #expect(NetTVProto.rokuLit(" ") == "/keypress/Lit_%20")
        #expect(NetTVProto.rokuLit("😀") == "/keypress/Lit_%F0%9F%98%80")
    }

    @Test func rokuInfo() throws {
        let info = "<?xml version=\"1.0\" encoding=\"UTF-8\" ?>\n<device-info>\n<udn>x</udn>\n<vendor-name>TCL</vendor-name>\n"
            + "<model-name>55S425</model-name>\n<friendly-device-name>55&quot; TCL Roku TV</friendly-device-name>\n"
            + "<friendly-model-name>TCL•55S425</friendly-model-name>\n<user-device-name>Living &amp; Room</user-device-name>\n"
            + "<wifi-mac>aa:bb:cc:dd:ee:ff</wifi-mac>\n<ethernet-mac>11:22:33:44:55:66</ethernet-mac>\n"
            + "<supports-ethernet>true</supports-ethernet>\n<is-tv>true</is-tv>\n<power-mode>PowerOn</power-mode>\n</device-info>"
        let i = try #require(NetTVProto.rokuInfo(info))
        #expect(i.name == "Living & Room")
        #expect(i.model == "TCL•55S425")
        #expect(i.mac == "11:22:33:44:55:66")
        #expect(i.isTV)
        let box = try #require(NetTVProto.rokuInfo("<device-info><model-name>Roku Express</model-name><vendor-name>Roku</vendor-name>"
            + "<wifi-mac>aa:bb:cc:00:11:22</wifi-mac><supports-ethernet>false</supports-ethernet></device-info>"))
        #expect(box.name == "Roku" && box.model == "Roku Roku Express" && box.mac == "aa:bb:cc:00:11:22" && !box.isTV)
        #expect(NetTVProto.rokuInfo("<html>router</html>") == nil)
    }

    @Test func rokuApps() {
        let xml = "<apps>\n<app id=\"12\" type=\"appl\" version=\"4.2\">Netflix</app>\n"
            + "<app id=\"837\" subtype=\"rsga\" type=\"appl\" version=\"2.1\">YouTube</app>\n"
            + "<app id=\"tvinput.hdmi1\" type=\"tvin\" version=\"1.0.0\">HDMI 1</app>\n"
            + "<app id=\"13\" type=\"appl\" version=\"1\">Prime Video</app>\n"
            + "<app id=\"12\" type=\"appl\" version=\"4.2\">Netflix again</app>\n<app id=\"x y\" type=\"appl\">Bad id</app>\n"
            + "<app id=\"2285\" type=\"appl\" version=\"1\">Tom &amp; Jerry</app>\n</apps>"
        let apps = NetTVProto.rokuApps(xml)
        #expect(apps.count == 5)
        #expect(apps[0].name == "Netflix" && apps[1].id == "837" && apps[2].id == "tvinput.hdmi1" && apps[4].name == "Tom & Jerry")
        #expect(NetTVProto.rokuLaunch("13", apps: apps) == "/launch/13")
        #expect(NetTVProto.rokuLaunch("https://www.youtube.com/watch?v=dQw4w9WgXcQ", apps: apps)
                == "/launch/837?contentId=dQw4w9WgXcQ&mediaType=live")
        #expect(NetTVProto.rokuLaunch("netflix://", apps: apps) == "/launch/12")
        #expect(NetTVProto.rokuLaunch("https://app.primevideo.com", apps: apps) == "/launch/13")
        #expect(NetTVProto.rokuLaunch("spotify://", apps: apps) == nil)
        #expect(NetTVProto.rokuLaunch("https://example.com/page", apps: apps) == nil)
        #expect(NetTVProto.rokuLaunch("2285", apps: []) == "/launch/2285")
        #expect(NetTVProto.rokuLaunch("  ", apps: apps) == nil)
    }

    @Test func rokuPlay() {
        #expect(NetTVProto.rokuPlay(url: "http://192.0.2.5:8080/a b.mp4", title: "My film", mime: "video/mp4")
                == "/input/15985?t=v&u=http%3A%2F%2F192.0.2.5%3A8080%2Fa%20b.mp4&videoName=My%20film&videoFormat=mp4")
        #expect(NetTVProto.rokuPlay(url: "http://x/live.m3u8", title: "", mime: "application/vnd.apple.mpegurl").hasSuffix("&videoFormat=hls"))
        #expect(NetTVProto.rokuPlay(url: "http://x/s.mp3", title: "Song", mime: "audio/mpeg").hasPrefix("/input/15985?t=a&u="))
        #expect(NetTVProto.rokuPlay(url: "http://x/p.jpg", title: "", mime: "image/jpeg").hasPrefix("/input/15985?t=p&u=http%3A%2F%2Fx%2Fp.jpg"))
    }

    // MARK: Philips

    @Test func philips() throws {
        #expect(NetTVProto.philipsKey(19) == "CursorUp")
        #expect(NetTVProto.philipsKey(26) == "Standby")
        #expect(NetTVProto.philipsKey(7 + 5) == "Digit5")
        #expect(NetTVProto.philipsKey(9999) == nil)
        #expect(NetTVProto.philipsKeyBody("VolumeUp") == "{\"key\":\"VolumeUp\"}")
        let s = try #require(NetTVProto.philipsSystem("{\"menulanguage\":\"Dutch\",\"name\":\"Philips TV\",\"softwareversion\":\"x\",\"model\":\"55PFL6007T/12\"}"))
        #expect(s.0 == "Philips TV" && s.1 == "55PFL6007T/12" && s.2 == 1)
        #expect(NetTVProto.philipsSystem("{\"name\":\"Bedroom\",\"model\":\"43PUS6101\",\"api_version\":{\"Major\":5,\"Minor\":0}}")?.2 == 5)
        #expect(NetTVProto.philipsSystem("<html>") == nil)
        #expect(NetTVProto.philipsSystem("{\"status\":\"ok\"}") == nil)
        #expect(NetTVProto.philipsSystem("[1,2]") == nil)
        let v = try #require(NetTVProto.philipsVolume("{\"muted\":false,\"current\":18,\"min\":0,\"max\":60}"))
        #expect(v.level == 30 && !v.muted && v.max == 60)
        #expect(NetTVProto.philipsVolume("{}") == nil)
        #expect(NetTVProto.philipsVolumeBody(50, min: 0, max: 60) == "{\"muted\":false,\"current\":30}")
        #expect(NetTVProto.philipsVolumeBody(250, min: 0, max: 60) == "{\"muted\":false,\"current\":60}")
        let macs = NetTVProto.philipsMACs("[{\"type\":\"Wifi\",\"mac\":\"AA:BB:CC:DD:EE:01\"},{\"type\":\"Ethernet\",\"mac\":\"AA:BB:CC:DD:EE:02\"},{\"type\":\"x\",\"mac\":\"bad\"}]")
        #expect(macs == ["aa:bb:cc:dd:ee:02", "aa:bb:cc:dd:ee:01"])
    }

    // MARK: Viera

    @Test func viera() throws {
        #expect(NetTVProto.vieraKey(24) == "NRC_VOLUP-ONOFF")
        #expect(NetTVProto.vieraKey(7) == "NRC_D0-ONOFF")
        #expect(NetTVProto.vieraKey(9999) == nil)
        let k = NetTVProto.vieraSendKey("NRC_MUTE-ONOFF")
        #expect(k.0 == "\"urn:panasonic-com:service:p00NetworkControl:1#X_SendKey\"")
        #expect(k.1.contains("<u:X_SendKey xmlns:u=\"urn:panasonic-com:service:p00NetworkControl:1\"><X_KeyEvent>NRC_MUTE-ONOFF</X_KeyEvent></u:X_SendKey>"))
        #expect(NetTVProto.setVolume(140).1.contains("<DesiredVolume>100</DesiredVolume>"))
        #expect(NetTVProto.volumeOf("<s:Envelope><s:Body><u:GetVolumeResponse><CurrentVolume>23</CurrentVolume></u:GetVolumeResponse></s:Body></s:Envelope>") == 23)
        #expect(NetTVProto.volumeOf("<s:Fault/>") == nil)
        let u = NetTVProto.avSetURI(url: "http://192.0.2.5:8080/f.mp4?a=1&b=2", title: "Tom & <Jerry>", mime: "video/mp4")
        #expect(u.1.contains("<CurrentURI>http://192.0.2.5:8080/f.mp4?a=1&amp;b=2</CurrentURI>"))
        #expect(u.1.contains("&lt;dc:title&gt;Tom &amp;amp; &amp;lt;Jerry&amp;gt;&lt;/dc:title&gt;") && !u.1.contains("<DIDL-Lite"))
        let i = try #require(NetTVProto.vieraInfo("<root><device><friendlyName>Viera ST60</friendlyName><manufacturer>Panasonic</manufacturer>"
            + "<modelName>Panasonic VIErA</modelName><modelNumber>TX-P50ST60E</modelNumber></device></root>"))
        #expect(i.0 == "Viera ST60" && i.1 == "TX-P50ST60E")
        #expect(NetTVProto.vieraInfo("<root><device><manufacturer>Other</manufacturer></device></root>") == nil)
    }

    // MARK: LG webOS

    @Test func webosRegister() throws {
        let m = try #require(NetTVProto.json(NetTVProto.webosRegister(id: "reg", clientKey: nil)) as? [String: Any])
        #expect(m["type"] as? String == "register" && m["id"] as? String == "reg")
        let p = try #require(m["payload"] as? [String: Any])
        #expect(p["pairingType"] as? String == "PROMPT" && p["client-key"] == nil)
        let perms = (p["manifest"] as? [String: Any])?["permissions"] as? [String]
        #expect(perms?.contains("CONTROL_POWER") == true && perms?.count == NetTVProto.permissions.count)
        let k = try #require(NetTVProto.json(NetTVProto.webosRegister(id: "reg", clientKey: "0123abcd")) as? [String: Any])
        #expect((k["payload"] as? [String: Any])?["client-key"] as? String == "0123abcd")
    }

    @Test func webosMessages() throws {
        let ask = try #require(NetTVProto.webosParse("{\"type\":\"response\",\"id\":\"reg\",\"payload\":{\"pairingType\":\"PROMPT\",\"returnValue\":true}}"))
        #expect(NetTVProto.webosPrompting(ask) && !NetTVProto.webosDenied(ask))
        let ok = try #require(NetTVProto.webosParse("{\"type\":\"registered\",\"id\":\"reg\",\"payload\":{\"client-key\":\"a7f2c9d04e\"}}"))
        #expect(NetTVProto.webosClientKey(ok) == "a7f2c9d04e" && !NetTVProto.webosPrompting(ok))
        let no = try #require(NetTVProto.webosParse("{\"type\":\"error\",\"id\":\"reg\",\"error\":\"403 User denied access\",\"payload\":{}}"))
        #expect(NetTVProto.webosDenied(no))
        let v1 = try #require(NetTVProto.webosParse("{\"type\":\"response\",\"id\":\"vol\",\"payload\":{\"volume\":12,\"muted\":false}}"))
        #expect(NetTVProto.webosVolume(v1)?.0 == 12 && NetTVProto.webosVolume(v1)?.1 == false)
        let v2 = try #require(NetTVProto.webosParse("{\"type\":\"response\",\"id\":\"vol\",\"payload\":{\"volumeStatus\":{\"volume\":7,\"muteStatus\":true}}}"))
        #expect(NetTVProto.webosVolume(v2)?.0 == 7 && NetTVProto.webosVolume(v2)?.1 == true)
        #expect(NetTVProto.webosParse("not json") == nil)
        #expect(NetTVProto.webosParse("[1]") == nil)
    }

    @Test func webosButtonsAndSocket() {
        #expect(NetTVProto.webosButton(for: 19) == "UP")
        #expect(NetTVProto.webosButton(for: 4) == "BACK")
        #expect(NetTVProto.webosButton(for: 7 + 3) == "3")
        #expect(NetTVProto.webosButton(for: 26) == nil && NetTVProto.webosButton(for: 85) == nil)
        #expect(NetTVProto.webosButton("HOME") == "type:button\nname:HOME\n\n")
        let s = NetTVProto.webosSocket("wss://192.0.2.20:3001/resources/abc/netinput.pointer.sock")
        #expect(s?.tls == true && s?.port == 3001 && s?.path == "/resources/abc/netinput.pointer.sock")
        #expect(NetTVProto.webosSocket("ws://192.0.2.20/x")?.port == 80)
        #expect(NetTVProto.webosSocket("http://192.0.2.20/x") == nil)
        #expect(NetTVProto.webosSocket("wss://192.0.2.20:99999/x") == nil)
        #expect(NetTVProto.webosSocket(nil) == nil)
    }

    @Test func webosAppsAndLaunch() throws {
        let m = try #require(NetTVProto.webosParse("""
            {"type":"response","id":"apps","payload":{"launchPoints":[
              {"id":"netflix","title":"Netflix","icon":"http://192.0.2.20:3000/netflix.png"},
              {"id":"youtube.leanback.v4","title":"YouTube","largeIcon":"https://192.0.2.20/yt.png"},
              {"id":"bad id","title":"Bad"},{"id":"com.webos.app.browser","title":"Web Browser","icon":"file:///x.png"},
              {"id":"netflix","title":"Netflix again"}]}}
            """))
        let apps = NetTVProto.webosLaunchPoints(m)
        #expect(apps.map(\.id) == ["netflix", "youtube.leanback.v4", "com.webos.app.browser"])
        #expect(apps[2].icon == "")
        let yt = try #require(NetTVProto.webosLaunch("https://youtu.be/dQw4w9WgXcQ", apps: apps))
        #expect(yt.0 == NetTVProto.uriLaunch && yt.1["id"] as? String == "youtube.leanback.v4"
                && yt.1["contentId"] as? String == "v=dQw4w9WgXcQ")
        #expect(NetTVProto.webosLaunch("netflix", apps: apps)?.1["id"] as? String == "netflix")
        #expect(NetTVProto.webosLaunch("https://example.com", apps: apps)?.0 == NetTVProto.uriOpen)
        #expect(NetTVProto.webosLaunch("org.xbmc.kodi", apps: apps) == nil)
        #expect(NetTVProto.webosLaunch("  ", apps: apps) == nil)
    }

    @Test func webosDescribeAndMACs() throws {
        let xml = "<root><device><friendlyName>[LG] webOS TV OLED55C1</friendlyName><manufacturer>LG Electronics</manufacturer>"
            + "<modelNumber>OLED55C1</modelNumber><UDN>uuid:1234-abcd</UDN></device></root>"
        let d = try #require(NetTVProto.webosDescribe(xml, saidWebOS: false))
        #expect(d.0 == "[LG] webOS TV OLED55C1" && d.1 == "OLED55C1" && d.2 == "1234-abcd")
        #expect(NetTVProto.webosDescribe("<root><device><manufacturer>Samsung Electronics</manufacturer></device></root>", saidWebOS: false) == nil)
        #expect(NetTVProto.saysWebOS("HTTP/1.1 200 OK\r\nST: urn:lge-com:service:webos-second-screen:1\r\n"))
        let m = try #require(NetTVProto.webosParse("{\"type\":\"response\",\"id\":\"net\",\"payload\":{\"wiredInfo\":{\"macAddress\":\"AA-BB-CC-DD-EE-01\"},\"wifiInfo\":{\"macAddress\":\"aa:bb:cc:dd:ee:02\"}}}"))
        #expect(NetTVProto.webosMACs(m) == ["aa:bb:cc:dd:ee:01", "aa:bb:cc:dd:ee:02"])
        #expect(NetTVProto.mac("00:00:00:00:00:00") == nil && NetTVProto.mac("a8:23:fe") == nil)
    }
}
