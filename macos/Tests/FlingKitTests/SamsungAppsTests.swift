// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Testing
import Foundation
@testable import FlingKit

/// Port: a Samsung TV's own apps as tiles (desktop/tests/test_samsung_apps.py). The tile link
/// keeps the app's id as the TV gave it, and opening the tile sends exactly that id.
/// Runs against the local simulator in SamsungSimulators.swift, never a real TV.
@MainActor
@Suite(.serialized)
struct SamsungAppsTests {

    private func until(_ timeout: TimeInterval = 5, _ cond: () -> Bool) async -> Bool {
        let end = Date().addingTimeInterval(timeout)
        while Date() < end {
            if cond() { return true }
            try? await Task.sleep(for: .milliseconds(20))
        }
        return cond()
    }

    private func withDefaults<T>(_ body: (UserDefaults) async throws -> T) async rethrows -> T {
        let name = "fling.samsung.apps.tests.\(UUID().uuidString)"
        let d = UserDefaults(suiteName: name)!
        defer { d.removePersistentDomain(forName: name) }
        return try await body(d)
    }

    private func makeHub(_ sim: FakeSamsungRemoteServer, _ d: UserDefaults,
                     waitAfterOpen: Duration = .seconds(4)) -> SamsungHub {
        SamsungHub(remote: SamsungRemote(tokens: MemorySamsungTokens(), tlsPort: 1, plainPort: Int(sim.port),
                                         waitAfterOpen: waitAfterOpen),
                   defaults: d, discover: { .init(tvs: [], dlna: [:]) }, probe: { _ in nil })
    }

    private let tv = SamsungTV(ip: "127.0.0.1", name: "Sim", model: "Q", mac: "aa:bb:cc:dd:ee:01")

    private func asked(_ sim: FakeSamsungRemoteServer) -> Int {
        sim.received.get().filter { $0.contains("ed.installedApp.get") }.count
    }

    private func launches(_ sim: FakeSamsungRemoteServer) -> [[String: String]] {
        sim.received.get().compactMap { text in
            let obj = (try? JSONSerialization.jsonObject(with: Data(text.utf8))) as? [String: Any]
            let params = obj?["params"] as? [String: Any]
            guard params?["event"] as? String == "ed.apps.launch" else { return nil }
            return params?["data"] as? [String: String]
        }
    }

    // MARK: - the tile link

    @Test func linkRoundTrip() {
        for (id, type) in [("111299001912", 2), ("org.tizen.browser", 4), ("3201907018807", 2), ("vYmY3ACVaa.emby", 2)] {
            #expect(TizenLink(TizenLink(id: id, type: type).link) == TizenLink(id: id, type: type))
        }
        #expect(TizenLink(id: "org.tizen.browser", type: 4).link == "tizen:org.tizen.browser:4")
    }

    @Test func typeDefaultsTo2() {
        #expect(TizenLink("tizen:111299001912") == TizenLink(id: "111299001912", type: 2))
        #expect(TizenLink("tizen:111299001912:x") == TizenLink(id: "111299001912", type: 2))
        #expect(TizenLink(id: "111299001912", type: 0).link == "tizen:111299001912:2")
        #expect(TizenLink(id: "111299001912").link == "tizen:111299001912:2")
    }

    @Test func otherLinksAreNotTizen() {
        let bad = ["", "netflix://", "https://example.com", "market://launch?id=org.videolan.vlc", "tizen:",
                   "tizen:a b:2", "tizen:" + String(repeating: "x", count: 121) + ":2", "tizen:id;rm:2",
                   "tizen:a:b:2", "tizen:прил:2"]
        for link in bad { #expect(TizenLink(link) == nil, "\(link)") }
        #expect(TizenLink("tizen:" + String(repeating: "x", count: 120) + ":2") != nil)
    }

    // MARK: - tiles are kept as before

    @Test func savedTilesStayReadable() async throws {
        try await withDefaults { d in
            let old = #"[{"name":"VLC","link":"market://launch?id=org.videolan.vlc","package":"org.videolan.vlc"}]"#
            d.set(Data(old.utf8), forKey: "favApps.Sim")
            let vlc = FavoriteApp(name: "VLC", link: "market://launch?id=org.videolan.vlc", package: "org.videolan.vlc")
            #expect(FavoriteApps.load(tv: "Sim", from: d) == [vlc])

            let emby = FavoriteApp(name: "emby", link: "tizen:vYmY3ACVaa.emby:2", package: "")
            let both = try #require(FavoriteApps.adding(emby, to: [vlc]))
            FavoriteApps.save(both, tv: "Sim", to: d)
            #expect(FavoriteApps.load(tv: "Sim", from: d) == [vlc, emby])
            #expect(FavoriteApps.adding(emby, to: both) == nil)
        }
    }

    // MARK: - the hub

    @Test func theTVsAppsByName() async throws {
        let sim = try FakeSamsungRemoteServer(mode: .allow(token: nil))
        defer { sim.stop() }
        sim.apps.mutate {
            $0 = [["appId": "111299001912", "name": "YouTube", "app_type": 2],
                  ["appId": "vYmY3ACVaa.emby", "name": "emby", "app_type": 2],
                  ["appId": "org.tizen.browser", "name": "Internet", "app_type": 4],
                  ["appId": "bad id", "name": "Broken", "app_type": 2]]
        }
        await withDefaults { d in
            let hub = makeHub(sim, d)
            var changes = 0
            hub.onChange = { changes += 1 }
            hub.remote.connect(tv)
            let got = await until { hub.remote.apps.count == 4 }
            #expect(got, "state: \(hub.remote.state)")
            let before = changes
            #expect(before > 0)
            let apps = hub.tvApps()
            #expect(apps.map(\.name) == ["emby", "Internet", "YouTube"])
            #expect(apps.map(\.link) == ["tizen:vYmY3ACVaa.emby:2", "tizen:org.tizen.browser:4", "tizen:111299001912:2"])
            #expect(apps.allSatisfy { $0.package.isEmpty })
            #expect(asked(sim) == 1)
            hub.remote.close()
        }
    }

    @Test func noListYetAsksTheTVAgainOnlyWhenReady() async throws {
        let sim = try FakeSamsungRemoteServer(mode: .silent)
        defer { sim.stop() }
        sim.apps.mutate { $0 = [] }
        try await withDefaults { d in
            let hub = makeHub(sim, d, waitAfterOpen: .milliseconds(300))
            #expect(hub.tvApps().isEmpty)
            hub.remote.connect(tv)
            let waiting = await until { hub.remote.state == .waiting }
            #expect(waiting, "state: \(hub.remote.state)")
            #expect(hub.tvApps().isEmpty)
            try await Task.sleep(for: .milliseconds(300))
            #expect(asked(sim) == 0)

            sim.allowAll(token: "t")
            let ready = await until { hub.remote.state == .ready }
            #expect(ready)
            let first = await until { asked(sim) == 1 }         // the remote's own request at connect
            #expect(first)
            #expect(hub.tvApps().isEmpty)
            let again = await until { asked(sim) == 2 }
            #expect(again)
            #expect(hub.tvApps().isEmpty)                       // not on every redraw
            try await Task.sleep(for: .milliseconds(300))
            #expect(asked(sim) == 2)
            hub.remote.close()
        }
    }

    @Test func aTileOpensThatVeryApp() async throws {
        let sim = try FakeSamsungRemoteServer(mode: .allow(token: nil))
        defer { sim.stop() }
        sim.apps.mutate {
            $0 = [["appId": "vYmY3ACVaa.emby", "name": "emby", "app_type": 2],
                  ["appId": "org.tizen.browser", "name": "Internet", "app_type": 4]]
        }
        try await withDefaults { d in
            let hub = makeHub(sim, d)
            hub.remote.connect(tv)
            let got = await until { hub.remote.apps.count == 2 }
            #expect(got, "state: \(hub.remote.state)")

            var tile = try #require(hub.tvApps().first { $0.name == "emby" })
            tile.name = "My films"                              // renamed: the id still opens it
            hub.launch(tile.tvApp)
            hub.launch(TVApp(name: "Internet", link: "tizen:org.tizen.browser:4", package: ""))
            hub.launch(TVApp(name: "Gone", link: "tizen:3201504001965:2", package: ""))
            let sent = await until { launches(sim).count == 3 }
            #expect(sent)
            let l = launches(sim)
            #expect(l.map { $0["appId"] } == ["vYmY3ACVaa.emby", "org.tizen.browser", "3201504001965"])
            #expect(l.map { $0["action_type"] } == ["DEEP_LINK", "NATIVE_LAUNCH", "DEEP_LINK"])
            hub.remote.close()
        }
    }

    @Test func knownAppsStillOpenByName() async throws {
        let sim = try FakeSamsungRemoteServer(mode: .allow(token: nil))
        defer { sim.stop() }
        try await withDefaults { d in
            let hub = makeHub(sim, d)
            var said: [String?] = []
            hub.onMessage = { said.append($0) }
            hub.remote.connect(tv)
            let got = await until { hub.remote.apps.contains { $0.name == "Tubi" } }
            #expect(got, "state: \(hub.remote.state)")

            let netflix = try #require(TVApp.catalog.first { $0.name == "Netflix" })
            hub.launch(netflix)                                 // a known id
            hub.launch(TVApp(name: "Tubi", link: "", package: ""))   // by its name in the TV's list
            let sent = await until { launches(sim).count == 2 }
            #expect(sent)
            #expect(launches(sim).map { $0["appId"] } == ["3201907018807", "3201504001965"])

            hub.launch(TVApp(name: "Nowhere", link: "https://example.com", package: ""))
            #expect(said.last == .some(SamsungText.unknownApp))
            hub.remote.close()
        }
    }
}
