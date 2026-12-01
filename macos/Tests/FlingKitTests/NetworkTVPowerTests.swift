// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Testing
import Foundation
@testable import FlingKit

/// Port: the macOS side of desktop/tests/test_network_tv_power.py — "off" that never turns a
/// sleeping Samsung on, play / pause in turn on a Samsung and a Panasonic, an LG's key kept
/// under what stays when its address changes, the TV search by every network of the Mac.
/// Runs against the local simulator in SamsungSimulators.swift, never a real TV.
@MainActor
@Suite(.serialized)
struct NetworkTVPowerTests {

    private func until(_ timeout: TimeInterval = 5, _ cond: () -> Bool) async -> Bool {
        let end = Date().addingTimeInterval(timeout)
        while Date() < end {
            if cond() { return true }
            try? await Task.sleep(for: .milliseconds(20))
        }
        return cond()
    }

    private func withDefaults<T>(_ body: (UserDefaults) async throws -> T) async rethrows -> T {
        let name = "fling.network.tv.power.tests.\(UUID().uuidString)"
        let d = UserDefaults(suiteName: name)!
        defer { d.removePersistentDomain(forName: name) }
        return try await body(d)
    }

    private let tv = SamsungTV(ip: "127.0.0.1", name: "Sim", model: "Q", mac: "aa:bb:cc:dd:ee:01")

    private func makeHub(_ sim: FakeSamsungRemoteServer, _ d: UserDefaults,
                         probe: @escaping (String) async -> SamsungTV? = { _ in nil }) -> SamsungHub {
        SamsungHub(remote: SamsungRemote(tokens: MemorySamsungTokens(), tlsPort: 1, plainPort: Int(sim.port)),
                   defaults: d, discover: { .init(tvs: [], dlna: [:]) }, probe: probe)
    }

    /// The remote keys the simulated TV got, in order.
    private func keys(_ sim: FakeSamsungRemoteServer) -> [String] {
        sim.received.get().compactMap { text in
            let obj = (try? JSONSerialization.jsonObject(with: Data(text.utf8))) as? [String: Any]
            return (obj?["params"] as? [String: Any])?["DataOfCmd"] as? String
        }.filter { $0.hasPrefix("KEY_") }
    }

    // MARK: - Samsung: play / pause

    @Test func samsungPlayPauseTakesTurns() async throws {
        let sim = try FakeSamsungRemoteServer(mode: .allow(token: nil))
        defer { sim.stop() }
        try await withDefaults { d in
            let hub = makeHub(sim, d)
            hub.remote.connect(tv)
            let ready = await until { hub.ready }
            #expect(ready, "state: \(hub.remote.state)")

            hub.key(85); hub.key(85); hub.key(85)
            var got = await until { keys(sim).count == 3 }
            #expect(got)
            #expect(keys(sim) == ["KEY_PAUSE", "KEY_PLAY", "KEY_PAUSE"])

            // an app was opened: something new plays, the next press pauses again
            hub.launch(TVApp(name: "Tubi", link: "tizen:3201504001965:2", package: ""))
            hub.key(85)
            got = await until { keys(sim).count == 4 }
            #expect(got)
            #expect(keys(sim).last == "KEY_PAUSE")

            // the discrete keys stay what they were
            hub.key(126); hub.key(127)
            got = await until { keys(sim).count == 6 }
            #expect(got)
            #expect(Array(keys(sim).suffix(2)) == ["KEY_PLAY", "KEY_PAUSE"])
            hub.remote.close()
        }
    }

    @Test func samsungPlayPauseNotCountedWhenTheKeyDidNotGo() async throws {
        let sim = try FakeSamsungRemoteServer(mode: .allow(token: nil))
        defer { sim.stop() }
        try await withDefaults { d in
            let hub = makeHub(sim, d)
            hub.key(85)                                   // no remote yet: nothing was sent
            hub.remote.connect(tv)
            let ready = await until { hub.ready }
            #expect(ready)
            hub.key(85)
            let got = await until { keys(sim).count == 1 }
            #expect(got)
            #expect(keys(sim) == ["KEY_PAUSE"])
            hub.remote.close()
        }
    }

    // MARK: - Samsung: off

    @Test func samsungOffSendsPowerToATVThatIsOn() async throws {
        let sim = try FakeSamsungRemoteServer(mode: .allow(token: nil))
        defer { sim.stop() }
        let on = SamsungTV(ip: tv.ip, name: tv.name, model: tv.model, mac: tv.mac, isOn: true)
        try await withDefaults { d in
            let hub = makeHub(sim, d, probe: { _ in on })
            hub.remote.connect(tv)
            let ready = await until { hub.ready }
            #expect(ready)
            await hub.powerOff()
            let got = await until { keys(sim) == ["KEY_POWER"] }
            #expect(got, "keys: \(keys(sim))")
            hub.remote.close()
        }
    }

    @Test func samsungOffLeavesASleepingTVAlone() async throws {
        let sim = try FakeSamsungRemoteServer(mode: .allow(token: nil))
        defer { sim.stop() }
        let standby = SamsungTV(ip: tv.ip, name: tv.name, model: tv.model, mac: tv.mac, isOn: false)
        try await withDefaults { d in
            let hub = makeHub(sim, d, probe: { _ in standby })
            hub.remote.connect(tv)
            let ready = await until { hub.ready }
            #expect(ready)
            await hub.powerOff()                          // the power key would turn it on
            hub.key(19)                                   // a marker: everything before it has arrived
            let got = await until { keys(sim).contains("KEY_UP") }
            #expect(got)
            #expect(keys(sim) == ["KEY_UP"])
            hub.remote.close()
        }
    }

    @Test func samsungOffSendsNothingOnAGuess() async throws {
        let sim = try FakeSamsungRemoteServer(mode: .allow(token: nil))
        defer { sim.stop() }
        try await withDefaults { d in
            let hub = makeHub(sim, d)                     // /api/v2/ doesn't answer: off or away
            await hub.powerOff()                          // no TV chosen at all
            hub.remote.connect(tv)
            let ready = await until { hub.ready }
            #expect(ready)
            await hub.powerOff()
            hub.key(19)                                   // a marker: everything before it has arrived
            let got = await until { keys(sim).contains("KEY_UP") }
            #expect(got)
            #expect(keys(sim) == ["KEY_UP"])
            hub.remote.close()
        }
    }

    @Test func samsungOffTwiceAtOnceSendsOneKey() async throws {
        let sim = try FakeSamsungRemoteServer(mode: .allow(token: nil))
        defer { sim.stop() }
        let on = SamsungTV(ip: tv.ip, name: tv.name, model: tv.model, mac: tv.mac, isOn: true)
        let asked = Locked<Int>(0)
        try await withDefaults { d in
            let hub = makeHub(sim, d, probe: { _ in
                asked.mutate { $0 += 1 }
                try? await Task.sleep(for: .milliseconds(200))
                return on
            })
            hub.remote.connect(tv)
            let ready = await until { hub.ready }
            #expect(ready)
            async let first: Void = hub.powerOff()        // the timer and a scene step together:
            async let second: Void = hub.powerOff()       // a second key would turn it back on
            _ = await (first, second)
            hub.key(19)
            let got = await until { keys(sim).contains("KEY_UP") }
            #expect(got)
            #expect(keys(sim) == ["KEY_POWER", "KEY_UP"])
            #expect(asked.get() == 1)
            hub.remote.close()
        }
    }

    @Test func samsungOffAfterTheLinkDroppedConnectsAndTurnsOff() async throws {
        let sim = try FakeSamsungRemoteServer(mode: .allow(token: nil))
        defer { sim.stop() }
        let on = SamsungTV(ip: tv.ip, name: tv.name, model: tv.model, mac: tv.mac, isOn: true)
        try await withDefaults { d in
            let hub = makeHub(sim, d, probe: { _ in on })
            hub.remote.connect(tv)
            var ready = await until { hub.ready }
            #expect(ready)
            hub.remote.close()                            // the link is down, the TV says it is on
            await hub.powerOff()
            ready = await until { hub.ready }
            #expect(ready, "state: \(hub.remote.state)")
            let got = await until { keys(sim) == ["KEY_POWER"] }
            #expect(got, "keys: \(keys(sim))")
            // that was once: the next time the link comes up nothing is sent
            hub.remote.close()
            hub.remote.connect(tv)
            ready = await until { hub.ready }
            #expect(ready)
            hub.key(19)
            _ = await until { keys(sim).contains("KEY_UP") }
            #expect(keys(sim) == ["KEY_POWER", "KEY_UP"])
            hub.remote.close()
        }
    }

    @Test func samsungOffWaitingForTheLinkAsksAgainBeforeTheKey() async throws {
        let sim = try FakeSamsungRemoteServer(mode: .allow(token: nil))
        defer { sim.stop() }
        let asked = Locked<Int>(0)
        try await withDefaults { d in
            // on when the timer fired; asleep by the time the link is back
            let hub = makeHub(sim, d, probe: { [tv] _ in
                asked.mutate { $0 += 1 }
                return SamsungTV(ip: tv.ip, name: tv.name, model: tv.model, mac: tv.mac, isOn: asked.get() == 1)
            })
            hub.remote.connect(tv)
            var ready = await until { hub.ready }
            #expect(ready)
            hub.remote.close()
            await hub.powerOff()
            ready = await until { hub.ready }
            #expect(ready)
            let again = await until { asked.get() == 2 }
            #expect(again)
            hub.key(19)
            _ = await until { keys(sim).contains("KEY_UP") }
            #expect(keys(sim) == ["KEY_UP"])              // the power key would have turned it on
            hub.remote.close()
        }
    }

    @Test func samsungOffAgainRightAfterTheKeySendsNoSecondKey() async throws {
        let sim = try FakeSamsungRemoteServer(mode: .allow(token: nil))
        defer { sim.stop() }
        let on = SamsungTV(ip: tv.ip, name: tv.name, model: tv.model, mac: tv.mac, isOn: true)
        try await withDefaults { d in
            let hub = makeHub(sim, d, probe: { _ in on })     // it still says "on" while it turns off
            hub.remote.connect(tv)
            let ready = await until { hub.ready }
            #expect(ready)
            await hub.powerOff()
            await hub.powerOff()
            hub.key(19)
            _ = await until { keys(sim).contains("KEY_UP") }
            #expect(keys(sim) == ["KEY_POWER", "KEY_UP"])
            hub.remote.close()
        }
    }

    @Test func samsungOffMeantForOneTVNeverGoesToAnother() async throws {
        let sim = try FakeSamsungRemoteServer(mode: .allow(token: nil))
        defer { sim.stop() }
        let on = SamsungTV(ip: tv.ip, name: tv.name, model: tv.model, mac: tv.mac, isOn: true)
        try await withDefaults { d in
            let hub = makeHub(sim, d, probe: { _ in on })
            hub.remote.connect(tv)                        // this TV is the one chosen now
            let ready = await until { hub.ready }
            #expect(ready)
            await hub.powerOff(only: "192.168.1.99")      // an "off" that waited for another TV's link
            hub.key(19)
            _ = await until { keys(sim).contains("KEY_UP") }
            #expect(keys(sim) == ["KEY_UP"])
            await hub.powerOff(only: tv.ip)               // its own: goes
            let got = await until { keys(sim) == ["KEY_UP", "KEY_POWER"] }
            #expect(got)
            hub.remote.close()
        }
    }

    @Test func samsungOffWaitingForTheLinkIsDroppedWhenAnotherTVIsChosen() async throws {
        let sim = try FakeSamsungRemoteServer(mode: .silent)      // the link never comes up by itself
        defer { sim.stop() }
        let on = SamsungTV(ip: tv.ip, name: tv.name, model: tv.model, mac: tv.mac, isOn: true)
        try await withDefaults { d in
            let hub = makeHub(sim, d, probe: { _ in on })
            _ = await hub.add(ip: tv.ip)
            hub.select(ip: tv.ip)
            hub.remote.close()
            await hub.powerOff()                          // waits for the link…
            hub.select(ip: nil)                           // …but the person chose another TV
            hub.select(ip: tv.ip)                         // and came back later
            // "Allow" is pressed once the TV has the new connection
            let ready = await until { if !hub.ready { sim.allowAll(token: "t") }; return hub.ready }
            #expect(ready, "state: \(hub.remote.state)")
            hub.key(19)
            _ = await until { keys(sim).contains("KEY_UP") }
            #expect(keys(sim) == ["KEY_UP"])
            hub.remote.close()
        }
    }

    @Test func deviceInfoSaysStandby() throws {
        let json = #"{"device":{"name":"TV","modelName":"QE55","wifiMac":"AA:BB:CC:DD:EE:FF","PowerState":"standby"}}"#
        let info = try #require(SamsungProtocol.deviceInfo(json: Data(json.utf8), ip: "10.0.0.5"))
        #expect(!info.isOn)
        let old = #"{"device":{"name":"TV","modelName":"UE40","wifiMac":"AA:BB:CC:DD:EE:FF"}}"#   // no PowerState: it answers, so on
        #expect(try #require(SamsungProtocol.deviceInfo(json: Data(old.utf8), ip: "10.0.0.5")).isOn)
    }

    // MARK: - Panasonic: play / pause

    @Test func vieraPlayPauseTakesTurns() {
        #expect(NetTVProto.vieraKey(85, pauseNext: true) == NetTVProto.vieraKey(127))
        #expect(NetTVProto.vieraKey(85, pauseNext: false) == NetTVProto.vieraKey(126))
        #expect(NetTVProto.vieraKey(127) != NetTVProto.vieraKey(126))
        // any other key is what it was, whichever is next
        #expect(NetTVProto.vieraKey(19, pauseNext: true) == NetTVProto.vieraKey(19))
        #expect(NetTVProto.vieraKey(126, pauseNext: true) == NetTVProto.vieraKey(126))
        #expect(NetTVProto.vieraKey(9999, pauseNext: false) == nil)
    }

    // MARK: - LG: the client key

    @Test func webosKeyIsFoundUnderWhatStays() {
        var lg = NetTV(kind: .webos, ip: "192.168.1.20", name: "LG", model: "LG")
        #expect(NetTVProto.webosKeyIDs(lg) == ["192.168.1.20"])
        // added by IP: no id yet, the key goes under the address
        var all = NetTVProto.webosKeys([:], adding: "k1", for: lg)
        #expect(all == ["192.168.1.20": "k1"])

        // a search found its id: the old key is still this TV's, and goes under the id too
        lg.uuid = "uuid:lg-1"
        #expect(NetTVProto.webosKeyIDs(lg) == ["uuid:lg-1", "192.168.1.20"])
        #expect(NetTVProto.webosKey(all, for: lg) == "k1")
        all = NetTVProto.webosKeys(all, fillingFor: lg)
        #expect(all["uuid:lg-1"] == "k1" && all["192.168.1.20"] == "k1")

        // the router gave it a new address: no "Allow?" again
        var moved = NetTV(kind: .webos, ip: "192.168.1.77", name: "LG", model: "LG")
        moved.uuid = lg.uuid
        #expect(NetTVProto.webosKey(all, for: moved) == "k1")

        // another TV is not handed this one's key
        var other = NetTV(kind: .webos, ip: "192.168.1.30", name: "LG 2", model: "LG")
        other.uuid = "uuid:lg-2"
        #expect(NetTVProto.webosKey(all, for: other) == nil)
        // the TV's own key under its id wins over an old one left under a reused address
        all["192.168.1.30"] = "stale"
        all["uuid:lg-2"] = "k2"
        #expect(NetTVProto.webosKey(all, for: other) == "k2")

        // filling never replaces a key already there, and with no key there is nothing to put
        #expect(NetTVProto.webosKeys(all, fillingFor: other)["192.168.1.30"] == "stale")
        let unknown = NetTV(kind: .webos, ip: "192.168.1.50", name: "LG 4", model: "LG")
        #expect(NetTVProto.webosKeys(all, fillingFor: unknown) == all)
    }

    /// The MAC is what a TV says about itself once it is let in: a TV naming another TV's MAC
    /// is never sent that TV's key.
    @Test func webosKeyIsNotChosenByAMACTheTVNames() {
        var b = NetTV(kind: .webos, ip: "192.168.1.30", name: "LG B", model: "LG")
        b.uuid = "uuid:lg-b"
        b.mac = "aa:bb:cc:00:11:99"
        var all = NetTVProto.webosKeys([:], adding: "kB", for: b)
        #expect(all["aa:bb:cc:00:11:99"] == nil)

        var a = NetTV(kind: .webos, ip: "192.168.1.40", name: "LG A", model: "LG")
        all = NetTVProto.webosKeys(all, adding: "kA", for: a)
        a.mac = b.mac                                        // A claims B's MAC
        #expect(NetTVProto.webosKey(all, for: a) == "kA")
        #expect(NetTVProto.webosKeys(all, fillingFor: a) == all)
        var fresh = NetTV(kind: .webos, ip: "192.168.1.60", name: "LG C", model: "LG")
        fresh.mac = b.mac                                    // an unknown address with B's MAC: it asks "Allow?"
        #expect(NetTVProto.webosKey(all, for: fresh) == nil)
    }

    @Test func aSearchThatFindsAnLGsIdPutsItsKeyUnderTheIdAtOnce() {
        let name = "fling.network.tv.keys.tests.\(UUID().uuidString)"
        let d = UserDefaults(suiteName: name)!
        defer { d.removePersistentDomain(forName: name) }
        d.set(["192.168.1.20": "k1"], forKey: NetTVHub.keysKey)       // added by IP, let in once
        let hub = NetTVHub(defaults: d)
        hub.remember([NetTV(kind: .webos, ip: "192.168.1.20", name: "LG", model: "LG")])
        #expect((d.dictionary(forKey: NetTVHub.keysKey) as? [String: String]) == ["192.168.1.20": "k1"])

        var found = NetTV(kind: .webos, ip: "192.168.1.20", name: "LG", model: "LG OLED")
        found.uuid = "uuid:lg-1"
        hub.remember([found])                                          // a search found its id
        let keys = d.dictionary(forKey: NetTVHub.keysKey) as? [String: String]
        #expect(keys?["uuid:lg-1"] == "k1" && keys?["192.168.1.20"] == "k1")

        var roku = NetTV(kind: .roku, ip: "192.168.1.21", name: "Roku", model: "Roku")
        roku.uuid = "uuid:roku"
        hub.remember([roku])                                           // not an LG: no key of its own
        #expect((d.dictionary(forKey: NetTVHub.keysKey) as? [String: String])?.count == 2)
    }

    // MARK: - the search

    @Test func searchSourcesAndGroups() {
        #expect(NetTVNet.isGroup("239.255.255.250"))
        #expect(NetTVNet.isGroup("224.0.0.251"))
        #expect(!NetTVNet.isGroup("192.168.1.20") && !NetTVNet.isGroup("127.0.0.1") && !NetTVNet.isGroup("tv.local"))
        #expect(NetTVNet.usableSource("192.168.1.5") && NetTVNet.usableSource("10.8.0.2"))
        #expect(!NetTVNet.usableSource("127.0.0.1") && !NetTVNet.usableSource("169.254.10.1"))
        #expect(!NetTVNet.usableSource("0.0.0.0") && !NetTVNet.usableSource(""))
        let mine = NetTVNet.localIPv4()
        #expect(mine.allSatisfy { NetTVNet.usableSource($0) })
        #expect(Set(mine).count == mine.count)
    }

    @Test func searchToOneAddressAndToNowhere() {
        #expect(NetTVNet.search(["x"], to: "not an address", timeout: 0.2).isEmpty)
        let started = Date()
        // nothing listens there: no answer, and it comes back when the time is up
        #expect(NetTVNet.search(["M-SEARCH"], to: "127.0.0.1", port: 9, timeout: 0.4).isEmpty)
        #expect(Date().timeIntervalSince(started) < 3)
    }
}
