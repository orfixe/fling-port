// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
//
// Port: the problems found on Android and the PC, where the Mac had them too — a TV that
// answers only on its ADB port, typing while the remote session is down, the volume slider
// of a box on HDMI-CEC fixed volume, Fling Agent frozen by the TV, a saved ADB port of the
// wrong type.
import Foundation
import Network
import Testing
@testable import FlingKit

private struct Quiet: ProcessRunning {
    func run(_ executable: String, _ args: [String], timeout: TimeInterval) throws -> ProcessResult {
        ProcessResult(exitCode: 0, stdout: "", stderr: "", timedOut: false)
    }
    func run(_ executable: String, _ args: [String]) throws -> String { "" }
}

private func waitFor(_ timeout: TimeInterval = 3, _ cond: () -> Bool) async -> Bool {
    let start = Date()
    while Date().timeIntervalSince(start) < timeout {
        if cond() { return true }
        try? await Task.sleep(nanoseconds: 10_000_000)
    }
    return cond()
}

private final class Typed: @unchecked Sendable {
    private let lock = NSLock()
    private var texts: [String] = []
    func add(_ t: String) { lock.lock(); texts.append(t); lock.unlock() }
    var all: [String] { lock.lock(); defer { lock.unlock() }; return texts }
}

// MARK: - online while ADB drives the TV

@Suite struct PortFixesReachabilityTests {
    @Test func savedADBPortIsKnockedToo() {
        #expect(TVReachability.portsWith(adb: nil) == TVReachability.ports)
        #expect(TVReachability.portsWith(adb: 5555) == TVReachability.ports)
        #expect(TVReachability.portsWith(adb: 37123) == TVReachability.ports + [37123])
        #expect(TVReachability.portsWith(adb: 70000) == TVReachability.ports)
        #expect(TVReachability.portsWith(adb: 0) == TVReachability.ports)
    }

    @MainActor @Test func tvAnsweringOnlyOnItsADBPortIsOnline() async throws {
        let listener = try NWListener(using: .tcp, on: .any)
        listener.newConnectionHandler = { $0.cancel() }
        listener.start(queue: .global())
        defer { listener.cancel() }
        #expect(await waitFor { listener.port?.rawValue ?? 0 != 0 })
        let port = try #require(listener.port?.rawValue)

        let state = AppState(catt: nil, browsers: BrowserReader(runner: Quiet()))
        let ports = MemoryADBPortStore()
        ports.ports["127.0.0.1"] = Int(port)
        state.adbPorts = ports
        #expect(state.reachabilityPorts("127.0.0.1").contains(port))
        state.devices = [DeviceInfo(ip: "127.0.0.1", name: "Box", model: "")]
        await state.checkOnline(force: true)
        #expect(state.tvOnline["127.0.0.1"] == true)
    }
}

// MARK: - typing while the remote session is down

@Suite struct PortFixesTypingTests {
    @Test func whichErrorsMeanTheRemoteIsDown() {
        #expect(TVConnectionText.remoteIsDown(ATVError.connectionFailed("refused")))
        #expect(TVConnectionText.remoteIsDown(ATVError.tlsHandshakeFailed("-9806")))
        #expect(TVConnectionText.remoteIsDown(ATVError.connectionTimeout))
        #expect(!TVConnectionText.remoteIsDown(ATVError.commandDropped))
        #expect(!TVConnectionText.remoteIsDown(ATVError.notPaired))
        #expect(!TVConnectionText.remoteIsDown(ATVError.invalidText))
    }

    @MainActor @Test func textGoesOverADBWhenTheRemoteDoesNotAnswer() async throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("fling-port-fixes-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        try Data().write(to: dir.appendingPathComponent("atv-identity.p12"))
        try Data().write(to: dir.appendingPathComponent("atv-client-cert.der"))
        let store = ATVCertificateStore(directory: dir)
        store.recordPairedHost("10.9.9.9")
        let remote = ATVRemoteClient(store: store, transportFactory: { _, _ in
            throw ATVError.connectionFailed("Connection refused")
        })
        let atv = AndroidTVRemote(store: store, remote: remote, retryWaits: [], refusalMemory: 60)
        let state = AppState(catt: nil, browsers: BrowserReader(runner: Quiet()), atv: atv)
        state.selectedDevice = DeviceInfo(ip: "10.9.9.9", name: "Box", model: "")
        state.applyTVRemote(paired: true, isOn: nil, currentApp: nil)

        // ADB isn't connected: the remote's error stays
        state.adbTypeText = { _ in false }
        await state.sendTVText("hello")
        #expect(state.lastError == TVConnectionText.unreachable)

        let typed = Typed()
        state.adbTypeText = { text in typed.add(text); return true }
        await state.sendTVText("hello")
        #expect(typed.all == ["hello"])
        #expect(state.lastError == nil)
    }
}

// MARK: - the volume slider

@Suite struct PortFixesVolumeTests {
    @Test func fixedVolumeIsALevelThatStaysAtTheTopWhileKeysGoOut() {
        var f = FixedVolume()
        let top = TVVolume(level: 15, max: 15, muted: false)
        #expect(f.shown(top, host: "box") == top)
        f.walkStuck(host: "box", level: 8, max: 15, target: 3)        // stuck below the top: a limit
        #expect(f.shown(top, host: "box") == top)
        f.walkStuck(host: "box", level: 15, max: 15, target: 15)
        #expect(f.shown(top, host: "box") == top)
        f.walkStuck(host: "box", level: 15, max: 15, target: 6)
        #expect(f.shown(top, host: "box") == nil)
        #expect(f.shown(top, host: "tv") == top, "another TV keeps its slider")
        #expect(f.shown(nil, host: "box") == nil)
        let moved = TVVolume(level: 14, max: 15, muted: false)
        #expect(f.shown(moved, host: "box") == moved, "the level moves after all: a slider again")
        #expect(f.shown(top, host: "box") == top)
    }

    @MainActor @Test func boxOnFixedVolumeGetsNoSliderUntilItsLevelMoves() async {
        let state = AppState(catt: nil, browsers: BrowserReader(runner: Quiet()))
        state.selectedDevice = DeviceInfo(ip: "10.0.0.7", name: "Box", model: "")
        let top = TVVolume(level: 15, max: 15, muted: false)
        state.gotTVVolume(top)
        #expect(state.tvVolume == top)

        state.setTVVolume(6)                    // the keys go out, the level stays at 15
        #expect(state.tvVolumeTarget == 6)
        await state.flushTVVolume()
        #expect(state.tvVolumeTarget == nil)
        #expect(state.tvVolume == nil, "no slider to jump back")

        state.gotTVVolume(top)
        #expect(state.tvVolume == nil)
        state.gotTVVolume(TVVolume(level: 12, max: 15, muted: false))
        #expect(state.tvVolume?.level == 12)
    }

    @MainActor @Test func levelStuckBelowTheTopKeepsTheSlider() async {
        let state = AppState(catt: nil, browsers: BrowserReader(runner: Quiet()))
        state.selectedDevice = DeviceInfo(ip: "10.0.0.8", name: "TV", model: "")
        state.gotTVVolume(TVVolume(level: 8, max: 15, muted: false))
        state.setTVVolume(3)
        await state.flushTVVolume()
        #expect(state.tvVolumeTarget == nil)
        #expect(state.tvVolume?.level == 8)
    }

    @MainActor @Test func newTargetReplacesTheWalkInFlight() async {
        let state = AppState(catt: nil, browsers: BrowserReader(runner: Quiet()))
        state.selectedDevice = DeviceInfo(ip: "10.0.0.9", name: "TV", model: "")
        state.gotTVVolume(TVVolume(level: 8, max: 15, muted: false))
        state.setTVVolume(3)
        try? await Task.sleep(nanoseconds: 300_000_000)      // the first walk has pressed a key
        state.setTVVolume(8)                                 // back where the TV is
        #expect(state.tvVolumeTarget == 8)
        await state.flushTVVolume()
        #expect(state.tvVolumeTarget == nil)
        #expect(state.tvVolume?.level == 8)
    }
}

// MARK: - Fling Agent frozen by the TV

/// Fling Agent behind `adb forward`: says hello, then answers every request or stays silent
/// (frozen: the socket is open and nothing comes back).
private final class FakeAgent: @unchecked Sendable {
    private let listener: NWListener
    private let lock = NSLock()
    private var connections: [NWConnection] = []
    private let answers: Bool

    init(answers: Bool) throws {
        self.answers = answers
        listener = try NWListener(using: .tcp, on: .any)
        listener.newConnectionHandler = { [weak self] c in
            guard let self else { c.cancel(); return }
            self.lock.lock(); self.connections.append(c); self.lock.unlock()
            c.start(queue: .global())
            let hello = #"{"ev":"hello","proto":1,"code":7,"features":["ping","launch"],"perm":{}}"# + "\n"
            c.send(content: Data(hello.utf8), completion: .contentProcessed { _ in })
            if self.answers { self.read(c) }
        }
        listener.start(queue: .global())
    }

    var port: Int { Int(listener.port?.rawValue ?? 0) }

    private func read(_ c: NWConnection) {
        c.receive(minimumIncompleteLength: 1, maximumLength: 4096) { [weak self] data, _, done, error in
            for line in String(decoding: data ?? Data(), as: UTF8.self).split(separator: "\n") {
                guard let o = TVAgent.object(String(line)), let id = (o["id"] as? NSNumber)?.intValue else { continue }
                c.send(content: Data("{\"id\":\(id),\"ok\":true}\n".utf8), completion: .contentProcessed { _ in })
            }
            if done || error != nil { return }
            self?.read(c)
        }
    }

    func stop() {
        listener.cancel()
        lock.lock(); let all = connections; connections = []; lock.unlock()
        all.forEach { $0.cancel() }
    }
}

@Suite struct PortFixesAgentTests {
    private func makeLink(to agent: FakeAgent) -> (TVAgentLink, ADBScriptRunner) {
        let runner = ADBScriptRunner()
        runner.on(["forward", "tcp:0"], stdout: "\(agent.port)\n")
        let adb = ADBClient(executable: "/nonexistent/adb", runner: runner, store: MemoryADBPortStore(),
                            probe: { _, _ in true })
        return (TVAgentLink(ip: "10.0.0.5", adb: adb), runner)
    }

    @Test func frozenAgentIsDroppedAfterAShortPing() async throws {
        let agent = try FakeAgent(answers: false)
        defer { agent.stop() }
        #expect(await waitFor { agent.port != 0 })
        let (link, runner) = makeLink(to: agent)
        let r = await Task.detached { () -> (opened: Bool, answering: Bool, alive: Bool, took: TimeInterval) in
            let opened = link.open()
            let t0 = Date()
            let answering = link.answering(timeout: 0.3)
            return (opened, answering, link.alive, Date().timeIntervalSince(t0))
        }.value
        #expect(r.opened, "the socket is open and the hello came")
        #expect(!r.answering)
        #expect(!r.alive, "a silent agent's link is closed")
        #expect(r.took < 2, "not the launch call's 8 s")
        #expect(runner.calls.contains { $0.contains("--remove") })
    }

    @Test func agentThatAnswersKeepsItsLink() async throws {
        let agent = try FakeAgent(answers: true)
        defer { agent.stop() }
        #expect(await waitFor { agent.port != 0 })
        let (link, _) = makeLink(to: agent)
        let r = await Task.detached { () -> (opened: Bool, answering: Bool, alive: Bool, launch: String?) in
            let opened = link.open()
            let answering = link.answering()
            return (opened, answering, link.alive, link.launch(package: "com.example.tv"))
        }.value
        #expect(r.opened)
        #expect(r.answering)
        #expect(r.alive)
        #expect(r.launch == nil)
        link.close()
    }
}

// MARK: - a saved value of the wrong type

@Suite struct PortFixesSettingsTests {
    @Test func oneWrongADBPortDoesNotHideTheOthers() throws {
        let suite = "fling-port-fixes-\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let stored: [String: Any] = ["10.0.0.2": 37123, "10.0.0.3": "5555", "10.0.0.4": "abc", "10.0.0.5": 0]
        defaults.set(stored, forKey: "adb.ports")
        let store = UserDefaultsADBPortStore(defaults: defaults)
        #expect(store.port(for: "10.0.0.2") == 37123)
        #expect(store.port(for: "10.0.0.3") == 5555, "written by hand as text")
        #expect(store.port(for: "10.0.0.4") == nil)
        #expect(store.port(for: "10.0.0.5") == nil)
        store.setPort(5555, for: "10.0.0.9")
        #expect(store.port(for: "10.0.0.2") == 37123)
        #expect(store.port(for: "10.0.0.9") == 5555)
    }
}
