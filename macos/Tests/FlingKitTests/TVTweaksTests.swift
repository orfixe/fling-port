// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Testing
import Foundation
@testable import FlingKit

/// Port: Optimise TV against a fake TV (desktop tests/test_tvtweaks.py does the same) — the
/// commands are checked, nothing talks to a real TV.
struct TVTweaksTests {
    static let json = """
    {"vendors":[{"id":"android","title":"Android TV / Google TV","props":"","markers":[]},
                {"id":"xiaomi","title":"Xiaomi","props":"xiaomi|redmi|\\\\bmitv|\\\\bmibox","markers":["com.mitv."]},
                {"id":"amazon","title":"Amazon Fire TV (Fire OS)","props":"\\\\bamazon\\\\b","markers":["com.amazon.tv.launcher"]}],
     "protected":["android","com.google.android.tvlauncher","com.android.vending"],
     "protectedPrefixes":["com.android.providers."],
     "tweaks":[
       {"pkg":"com.google.android.feedback","vendor":"android","risk":"safe","name":"Google Feedback","ru":"р","en":"e"},
       {"pkg":"com.mitv.ads.*","vendor":"xiaomi","risk":"safe","name":"Mi ads","ru":"р","en":"e"},
       {"pkg":"com.mitv.ads.special","vendor":"xiaomi","risk":"caution","name":"Mi special","ru":"р","en":"e"},
       {"pkg":"com.mitv.expert","vendor":"xiaomi","risk":"expert","name":"Mi expert","ru":"р","en":"e"},
       {"pkg":"com.google.android.tvlauncher","vendor":"android","risk":"expert","name":"Launcher","ru":"р","en":"e"},
       {"pkg":"com.example.home","vendor":"android","risk":"caution","name":"Home","ru":"р","en":"e"},
       {"pkg":"com.example.ime","vendor":"android","risk":"caution","name":"IME","ru":"р","en":"e"}]}
    """

    static var catalog: TVTweaks.Catalog { TVTweaks.Catalog.load(Data(json.utf8))! }

    /// A fake TV: answers the probe, the package lists and Home; records every command.
    final class FakeTV: @unchecked Sendable {
        var calls: [[String]] = []
        var disabled: Set<String> = ["com.google.android.feedback"]
        let installed = ["com.google.android.feedback", "com.mitv.ads.banner", "com.mitv.ads.special", "com.mitv.expert",
                         "com.google.android.tvlauncher", "com.example.home", "com.example.ime", "com.example.video"]
        var run: TVTweaks.Run {
            return { args, _ in
                self.calls.append(args)
                let cmd = args.dropFirst().joined(separator: " ")
                if args.count == 2, args[1].hasPrefix("echo maker=") {
                    return ProcessResult(exitCode: 0, stdout: "maker=Xiaomi\nbrand=Xiaomi\nmodel=MiTV-DEMO\ndevice=demo\nchars=tv\n"
                        + "android=14\nserial=ABC123\nosname=\nime=com.example.ime/.Ime\nwindow_animation_scale=\n"
                        + "transition_animation_scale=1.0\nanimator_duration_scale=null\n", stderr: "")
                }
                if cmd == "pm list packages" {
                    return ProcessResult(exitCode: 0, stdout: self.installed.map { "package:" + $0 }.joined(separator: "\r\n"), stderr: "")
                }
                if cmd == "pm list packages -d" {
                    return ProcessResult(exitCode: 0, stdout: self.disabled.map { "package:" + $0 }.joined(separator: "\n"), stderr: "")
                }
                if cmd.hasPrefix("cmd package query-activities") {
                    return ProcessResult(exitCode: 0, stdout: "com.example.home/.Home\ncom.google.android.tvlauncher/.MainActivity\n", stderr: "")
                }
                if cmd.hasPrefix("pm disable-user --user 0 ") {
                    let p = args.last!
                    self.disabled.insert(p)
                    return ProcessResult(exitCode: 0, stdout: "Package \(p) new state: disabled-user", stderr: "")
                }
                if cmd.hasPrefix("pm enable --user 0 ") {
                    let p = args.last!
                    self.disabled.remove(p)
                    return ProcessResult(exitCode: 0, stdout: "Package \(p) new state: enabled", stderr: "")
                }
                return ProcessResult(exitCode: 0, stdout: "", stderr: "")
            }
        }
    }

    @Test func catalogMatches() {
        let c = Self.catalog
        #expect(c.tweak(for: "com.mitv.ads.banner")?.name == "Mi ads")
        #expect(c.tweak(for: "com.mitv.ads.special")?.name == "Mi special")     // exact beats the family
        #expect(c.tweak(for: "com.mitv.ads.") == nil)
        #expect(c.tweak(for: "com.mitv.ads.banner", vendors: ["android"]) == nil)
        #expect(c.isProtected("com.android.providers.media"))
        #expect(c.isProtected("android"))
        #expect(!c.isProtected("com.example.video"))
    }

    @Test func parsing() {
        #expect(TVTweaks.parseKV("a=1\r\nb = two=2\nnoeq\n=x") == ["a": "1", "b": "two=2"])
        #expect(TVTweaks.parsePackages("package:com.a.b\npackage:bad\n  package:org.c.d \nfoo") == ["com.a.b", "org.c.d"])
        #expect(TVTweaks.parseHome("com.a.b/.Main\nnot a line\norg.c.d/org.c.d.Home$1\n") == ["com.a.b", "org.c.d"])
        #expect(TVTweaks.isPackage("com.example.tv") && !TVTweaks.isPackage("com.example;reboot"))
        #expect(TVTweaks.disableArgs("com.example;reboot") == nil)
        #expect(TVTweaks.disableArgs("com.a.b") == ["shell", "pm", "disable-user", "--user", "0", "com.a.b"])
        #expect(TVTweaks.enableArgs("com.a.b") == ["shell", "pm", "enable", "--user", "0", "com.a.b"])
        #expect(TVTweaks.animRestoreArgs("window_animation_scale", "null") == ["shell", "settings", "delete", "global", "window_animation_scale"])
        #expect(TVTweaks.animRestoreArgs("window_animation_scale", "1.0") == ["shell", "settings", "put", "global", "window_animation_scale", "1.0"])
        #expect(TVTweaks.animRestoreArgs("window_animation_scale", "1; reboot") == nil)
        #expect(TVTweaks.animRestoreArgs("other", "1") == nil)
    }

    @Test func keysAndVendors() {
        #expect(TVTweaks.tvKey(["maker": "Xiaomi", "model": "Mi TV / 4K", "serial": "ABC123"], ip: "192.0.2.5") == "Xiaomi|Mi_TV_4K|ABC123")
        #expect(TVTweaks.tvKey(["maker": "", "model": "X", "serial": "?"], ip: "192.0.2.5") == "_|X|192.0.2.5")   // as on the PC: "?" is cleaned to "_"
        let c = Self.catalog
        #expect(TVTweaks.matchVendors(["maker": "Xiaomi"], installed: [], catalog: c) == ["android", "xiaomi"])
        #expect(TVTweaks.matchVendors(["maker": "Demo"], installed: ["com.mitv.tvhome"], catalog: c) == ["android", "xiaomi"])
        #expect(TVTweaks.matchVendors(["maker": "Demo"], installed: [], catalog: c) == ["android"])
    }

    @Test func detectOffersOnlyWhatIsSafeToOffer() {
        let tv = FakeTV()
        let d = TVTweaks.detect(tv.run, ip: "192.0.2.5", catalog: Self.catalog)
        #expect(d.error.isEmpty)
        #expect(d.title == "MiTV-DEMO" || d.title == "Xiaomi MiTV-DEMO")
        #expect(d.vendors == ["android", "xiaomi"])
        #expect(d.key == "Xiaomi|MiTV-DEMO|ABC123")
        // Home apps and the keyboard in use are never offered, protected ones neither
        #expect(d.protected.isSuperset(of: ["com.example.home", "com.example.ime", "com.google.android.tvlauncher"]))
        #expect(d.offers.map(\.pkg) == ["com.google.android.feedback", "com.mitv.ads.banner", "com.mitv.ads.special", "com.mitv.expert"])
        #expect(d.offer("com.google.android.feedback")?.disabled == true)
        #expect(d.anim == ["window_animation_scale": "null", "transition_animation_scale": "1.0", "animator_duration_scale": "null"])
        #expect(!d.animFast)
    }

    @Test func disableAndRestore() {
        let tv = FakeTV()
        let c = Self.catalog
        let d = TVTweaks.detect(tv.run, ip: "192.0.2.5", catalog: c)
        #expect(TVTweaks.disable(tv.run, d, "com.mitv.ads.banner", catalog: c).ok)
        #expect(tv.calls.last == ["shell", "pm", "disable-user", "--user", "0", "com.mitv.ads.banner"])
        let n = tv.calls.count
        #expect(!TVTweaks.disable(tv.run, d, "com.example.video", catalog: c).ok)        // not offered
        #expect(!TVTweaks.disable(tv.run, d, "com.example.home", catalog: c).ok)         // Home
        #expect(TVTweaks.disable(tv.run, d, "com.google.android.feedback", catalog: c).msg == "already off")
        #expect(tv.calls.count == n)                                                     // nothing sent
        #expect(TVTweaks.enable(tv.run, "com.mitv.ads.banner").ok)
        #expect(!tv.disabled.contains("com.mitv.ads.banner"))
        let anim = TVTweaks.animApply(tv.run)
        let animOK = anim.allSatisfy { $0.ok }
        #expect(anim.count == 3 && animOK)
        let back = TVTweaks.animRestore(tv.run, saved: d.anim)
        let backOK = back.allSatisfy { $0.ok }
        #expect(back.count == 3 && backOK)
    }

    @Test func book() {
        let defaults = UserDefaults(suiteName: "tvtweaks-\(UUID().uuidString)")!
        let tv = FakeTV()
        let d = TVTweaks.detect(tv.run, ip: "192.0.2.5", catalog: Self.catalog)
        let b = TVTweaksBook(defaults: defaults)
        b.add(d, ["com.mitv.ads.banner", "bad;pkg"])
        b.saveAnim(d)
        #expect(b.packages(d.key) == ["com.mitv.ads.banner"])
        #expect(b.anim(d.key)["transition_animation_scale"] == "1.0")
        let again = TVTweaksBook(defaults: defaults)                   // kept across launches
        #expect(again.packages(d.key) == ["com.mitv.ads.banner"])
        again.drop(d.key, ["com.mitv.ads.banner"])
        again.clearAnim(d.key)
        #expect(again.records[d.key] == nil)
    }

    /// The shipped list decodes (when the test runs inside the repo).
    @Test func shippedListDecodes() throws {
        var dir = URL(fileURLWithPath: #filePath).deletingLastPathComponent()
        for _ in 0..<7 {
            let f = dir.appendingPathComponent("android/assets/tv-cleanup.json")
            if let data = try? Data(contentsOf: f) {
                let c = try #require(TVTweaks.Catalog.load(data))
                #expect(c.tweaks.count > 100)
                #expect(c.vendors.first?.id == "android")
                #expect(c.tweaks.allSatisfy { $0.pkg.hasSuffix(".*") || TVTweaks.isPackage($0.pkg) })
                return
            }
            dir = dir.deletingLastPathComponent()
        }
    }
}
