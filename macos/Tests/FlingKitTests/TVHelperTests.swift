// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Testing
import Foundation
@testable import FlingKit

/// Port: Fling Agent's control link and the TV app-icon reader, against the agent's own lines
/// (android/tvagent/Link.java) and the helper's output (android/tvtool/Icons.java) — no TV needed.
struct TVHelperTests {

    // MARK: agent

    @Test func installedCode() {
        #expect(TVAgent.installedCode("    versionCode=7 minSdk=21 targetSdk=35\n") == 7)
        #expect(TVAgent.installedCode("versionCode=12") == 12)
        #expect(TVAgent.installedCode("") == 0)
        #expect(TVAgent.installedCode("Unable to find package: app.fling.tv") == 0)
    }

    @Test func grants() {
        let c = TVAgent.grantCommands(sdk: 34)
        #expect(c.first == "pm grant app.fling.tv android.permission.WRITE_SECURE_SETTINGS")
        #expect(c.contains("appops set app.fling.tv SYSTEM_ALERT_WINDOW allow"))
        #expect(c.contains("cmd notification allow_listener app.fling.tv/app.fling.tv.MediaListener"))
        #expect(c.contains("pm grant app.fling.tv android.permission.POST_NOTIFICATIONS"))
        #expect(c.last == "am start-foreground-service -n app.fling.tv/.AgentService")
        let old = TVAgent.grantCommands(sdk: 23)
        #expect(!old.contains { $0.contains("POST_NOTIFICATIONS") || $0.contains("allow_listener") })
        #expect(old.last == "am startservice -n app.fling.tv/.AgentService")
    }

    @Test func requestLines() {
        #expect(TVAgent.requestLine(id: 3, op: "dim", args: ["level": 40]) == #"{"id":3,"level":40,"op":"dim"}"# + "\n")
        #expect(TVAgent.requestLine(id: 1, op: "ping") == #"{"id":1,"op":"ping"}"# + "\n")
        #expect(TVAgent.requestLine(id: 2, op: "launch", args: ["pkg": "com.example.tv"])
                == #"{"id":2,"op":"launch","pkg":"com.example.tv"}"# + "\n")
    }

    @Test func hello() throws {
        let h = try #require(TVAgent.hello(#"{"ev":"hello","proto":1,"code":7,"version":"0.10.0","features":["ping","launch","dim"],"perm":{"overlay":true,"media":false}}"#))
        #expect(h.code == 7)
        #expect(h.has("dim") && h.has("launch") && !h.has("sub"))
        #expect(h.perm["overlay"] == true && h.perm["media"] == false)
        #expect(TVAgent.hello(#"{"ev":"fg","pkg":"x.y"}"#) == nil)
        #expect(TVAgent.hello(#"{"ev":"hello","proto":0}"#) == nil)
        #expect(TVAgent.hello("not json") == nil)
        #expect(TVAgent.hello("") == nil)
    }

    @Test func replies() throws {
        let ok = try #require(TVAgent.reply(#"{"id":4,"ok":true,"dim":40,"max":80}"#))
        #expect(ok.id == 4 && ok.ok && ok.err == nil)
        #expect((ok.body["dim"] as? NSNumber)?.intValue == 40)
        let bad = try #require(TVAgent.reply(#"{"id":5,"ok":false,"err":"overlay"}"#))
        #expect(!bad.ok && bad.err == "overlay")
        #expect(TVAgent.reply(#"{"ev":"volume","level":5}"#) == nil)      // an event, not a reply
    }

    @Test func healthRows() {
        let body: [String: Any] = ["rows": [["disk_free", "348 MB"], ["problem", "disk_low\t348 MB"],
                                            ["fixed", "wifi_sleeps"], ["broken"], [1, 2]]]
        let h = TVAgent.health(body)
        #expect(h.values == ["disk_free": "348 MB"])
        #expect(h.problems.count == 1 && h.problems[0].code == "disk_low" && h.problems[0].detail == "348 MB")
        #expect(h.fixed == ["wifi_sleeps"])
    }

    @Test func linkWords() {
        #expect(TVAgentLink.word(.closed) == "closed")
        #expect(TVAgentLink.word(.timeout) == "timeout")
        #expect(TVAgentLink.word(.agent("missing")) == "missing")
    }

    // MARK: icons

    static let png = Data([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3])

    @Test func packages() {
        #expect(TVIcons.isPackage("com.example.tv"))
        #expect(TVIcons.isPackage("org.videolan.vlc"))
        #expect(!TVIcons.isPackage("vlc"))
        #expect(!TVIcons.isPackage("com.example;rm -rf /"))
        #expect(!TVIcons.isPackage("1com.example"))
        #expect(!TVIcons.isPackage("com..example"))
    }

    @Test func parseOutput() {
        let b64 = Self.png.base64EncodedString()
        let out = "com.example.video\tDemo Video\t\(b64)\r\n"
            + "com.example.music\t\t\(b64)\n"                   // no label: still an icon
            + "com.example.empty\tEmpty\t\n"                    // no icon
            + "bad package\tX\t\(b64)\n"
            + "com.example.text\tText\t\(Data("hello".utf8).base64EncodedString())\n"   // not a PNG
            + "garbage line\n"
        let all = TVIcons.parse(out)
        #expect(all.map(\.package) == ["com.example.video", "com.example.music"])
        #expect(all[0].label == "Demo Video" && all[0].png == Self.png)
        #expect(all[1].label.isEmpty)
        #expect(TVIcons.parse(out, only: ["com.example.music"]).map(\.package) == ["com.example.music"])
    }

    @Test func iconStore() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("tvicons-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: dir) }
        let store = TVIconStore(folder: dir)
        #expect(store.missing(["com.example.video", "com.example.video", "bad"]) == ["com.example.video"])
        let saved = store.save([TVIcons.Entry(package: "com.example.video", label: "Demo Video", png: Self.png)])
        #expect(saved == ["com.example.video"])
        #expect(store.label("com.example.video") == "Demo Video")
        #expect(store.iconURL("com.example.video") != nil)
        #expect(store.missing(["com.example.video"]).isEmpty)
        // a new store reads the names back from disk
        #expect(TVIconStore(folder: dir).label("com.example.video") == "Demo Video")
    }

    @MainActor @Test func consentIsRemembered() {
        let d = UserDefaults(suiteName: "tvhelper-\(UUID().uuidString)")!
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("tvhelper-\(UUID().uuidString)")
        let h = TVHelper(adb: ADBController(locate: { nil }), defaults: d, icons: TVIconStore(folder: dir), resource: { _, _ in nil })
        #expect(h.consent == nil)
        h.setConsent(false)
        #expect(TVHelper(adb: ADBController(locate: { nil }), defaults: d, icons: TVIconStore(folder: dir),
                         resource: { _, _ in nil }).consent == .no)
    }
}
