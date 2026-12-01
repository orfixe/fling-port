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
        #expect(TVConnectionText.remoteIsDown(ATVError.connectionClosed))
        #expect(TVConnectionText.remoteIsDown(ATVError.notConnected))
        #expect(!TVConnectionText.remoteIsDown(ATVError.connectionTimeout), "the text may have arrived")
        #expect(!TVConnectionText.remoteIsDown(ATVError.commandDropped))
        #expect(!TVConnectionText.remoteIsDown(ATVError.notPaired))
        #expect(!TVConnectionText.remoteIsDown(ATVError.invalidText))
    }

    /// A paired TV at 10.9.9.9 whose remote session is whatever `transport` gives.
    @MainActor private func pairedState(
        _ transport: @escaping @Sendable () throws -> ATVTransporting
    ) throws -> (AppState, URL) {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("fling-port-fixes-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        try Data().write(to: dir.appendingPathComponent("atv-identity.p12"))
        try Data().write(to: dir.appendingPathComponent("atv-client-cert.der"))
        let store = ATVCertificateStore(directory: dir)
        store.recordPairedHost("10.9.9.9")
        let remote = ATVRemoteClient(store: store, transportFactory: { _, _ in try transport() })
        let atv = AndroidTVRemote(store: store, remote: remote, retryWaits: [], refusalMemory: 60)
        let state = AppState(catt: nil, browsers: BrowserReader(runner: Quiet()), atv: atv)
        state.selectedDevice = DeviceInfo(ip: "10.9.9.9", name: "Box", model: "")
        state.applyTVRemote(paired: true, isOn: nil, currentApp: nil)
        return (state, dir)
    }

    @MainActor @Test func textGoesOverADBWhenTheRemoteIsRefused() async throws {
        let (state, dir) = try pairedState { throw ATVError.connectionFailed("Connection refused") }
        defer { try? FileManager.default.removeItem(at: dir) }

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

    @MainActor @Test func textIsNotTypedTwiceWhenTheRemoteTimesOut() async throws {
        let (state, dir) = try pairedState { throw ATVError.connectionTimeout }
        defer { try? FileManager.default.removeItem(at: dir) }
        let typed = Typed()
        state.adbTypeText = { text in typed.add(text); return true }
        await state.sendTVText("hello")
        #expect(typed.all.isEmpty, "the TV may have got the text over the remote")
        #expect(state.lastError == TVConnectionText.timeout)
    }
}

// MARK: - a held arrow

@Suite struct PortHeldArrowTests {
    /// A paired Android TV at 10.9.9.8 with its remote session open on `transport`.
    @MainActor private func connected() throws -> (AppState, FakeTransport, URL) {
        let transport = FakeTransport()
        var configure = ProtoWriter()
        configure.message(1) { c in c.varint(1, 0x26F) }
        transport.push(configure.data)
        transport.push(Data([0x12, 0x00]))                          // RemoteSetActive
        transport.push(Data([0xc2, 0x02, 0x02, 0x08, 0x01]))        // RemoteStart, on

        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("fling-port-hold-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        try Data().write(to: dir.appendingPathComponent("atv-identity.p12"))
        try Data().write(to: dir.appendingPathComponent("atv-client-cert.der"))
        let store = ATVCertificateStore(directory: dir)
        store.recordPairedHost("10.9.9.8")
        let remote = ATVRemoteClient(store: store, transportFactory: { _, _ in transport })
        let atv = AndroidTVRemote(store: store, remote: remote, retryWaits: [], refusalMemory: 60)
        let state = AppState(catt: nil, browsers: BrowserReader(runner: Quiet()), atv: atv)
        state.selectedDevice = DeviceInfo(ip: "10.9.9.8", name: "Box", model: "")
        state.applyTVRemote(paired: true, isOn: nil, currentApp: nil)
        return (state, transport, dir)
    }

    private func keys(_ transport: FakeTransport, _ code: Int32) -> [String] {
        let names = [ATVRemoteMessage.keyInject(keyCode: code): "press",
                     ATVRemoteMessage.keyInject(keyCode: code, direction: .startLong): "down",
                     ATVRemoteMessage.keyInject(keyCode: code, direction: .endLong): "up"]
        return transport.sentMessages.compactMap { names[$0] }
    }

    @MainActor @Test func heldArrowIsAPressThenKeyDownAndKeyUp() async throws {
        let (state, transport, dir) = try connected()
        defer { try? FileManager.default.removeItem(at: dir) }
        defer { transport.close() }
        state.holdTVKey(ATVKeyCode.dpadDown)
        #expect(await waitFor { keys(transport, ATVKeyCode.dpadDown) == ["press", "down"] })
        _ = await state.releaseTVKey()?.value
        #expect(keys(transport, ATVKeyCode.dpadDown) == ["press", "down", "up"])
        _ = await state.releaseTVKey()?.value
        #expect(keys(transport, ATVKeyCode.dpadDown) == ["press", "down", "up"], "one key up")
    }

    @MainActor @Test func clickedArrowIsOnePress() async throws {
        let (state, transport, dir) = try connected()
        defer { try? FileManager.default.removeItem(at: dir) }
        defer { transport.close() }
        state.holdTVKey(ATVKeyCode.dpadLeft)
        _ = await state.releaseTVKey()?.value
        try await Task.sleep(for: .milliseconds(AppState.keyHoldDelay + 150))
        #expect(keys(transport, ATVKeyCode.dpadLeft) == ["press"])

        state.holdTVKey(ATVKeyCode.dpadLeft)                // another arrow straight after
        state.holdTVKey(ATVKeyCode.dpadRight)
        _ = await state.releaseTVKey()?.value
        #expect(keys(transport, ATVKeyCode.dpadLeft) == ["press", "press"])
        #expect(keys(transport, ATVKeyCode.dpadRight) == ["press"])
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
    let port: Int
    private let fd: Int32
    private let lock = NSLock()
    private var stopped = false

    init(answers: Bool) throws {
        let s = socket(AF_INET, SOCK_STREAM, 0)
        guard s >= 0 else { throw POSIXError(.EIO) }
        var addr = sockaddr_in()
        addr.sin_family = sa_family_t(AF_INET)
        addr.sin_port = 0
        addr.sin_addr.s_addr = inet_addr("127.0.0.1")
        let size = socklen_t(MemoryLayout<sockaddr_in>.size)
        let bound = withUnsafePointer(to: &addr) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { bind(s, $0, size) == 0 }
        }
        var len = size
        let named = withUnsafeMutablePointer(to: &addr) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { getsockname(s, $0, &len) == 0 }
        }
        guard bound, named, listen(s, 4) == 0 else {
            close(s)
            throw POSIXError(.EADDRNOTAVAIL)
        }
        fd = s
        port = Int(UInt16(bigEndian: addr.sin_port))
        Thread { [self] in serve(answers: answers) }.start()
    }

    private var isStopped: Bool { lock.lock(); defer { lock.unlock() }; return stopped }

    func stop() { lock.lock(); stopped = true; lock.unlock() }

    private func write(_ c: Int32, _ line: String) {
        let bytes = Array(line.utf8)
        _ = bytes.withUnsafeBytes { send(c, $0.baseAddress, $0.count, 0) }
    }

    private func serve(answers: Bool) {
        defer { close(fd) }
        var waiting = pollfd(fd: fd, events: Int16(POLLIN), revents: 0)
        while !isStopped {
            guard poll(&waiting, 1, 50) > 0 else { continue }
            let c = accept(fd, nil, nil)
            guard c >= 0 else { continue }
            defer { close(c) }
            var one: Int32 = 1
            setsockopt(c, SOL_SOCKET, SO_NOSIGPIPE, &one, socklen_t(MemoryLayout<Int32>.size))
            write(c, #"{"ev":"hello","proto":1,"code":7,"features":["ping","launch"],"perm":{}}"# + "\n")
            var buffer = Data()
            var readable = pollfd(fd: c, events: Int16(POLLIN), revents: 0)
            while !isStopped {
                guard poll(&readable, 1, 50) > 0 else { continue }
                var chunk = [UInt8](repeating: 0, count: 4096)
                let n = recv(c, &chunk, chunk.count, 0)
                if n <= 0 { break }
                guard answers else { continue }
                buffer.append(contentsOf: chunk[0..<n])
                while let nl = buffer.firstIndex(of: 0x0A) {
                    let line = String(decoding: buffer[buffer.startIndex..<nl], as: UTF8.self)
                    buffer.removeSubrange(buffer.startIndex...nl)
                    if let o = TVAgent.object(line), let id = (o["id"] as? NSNumber)?.intValue {
                        write(c, "{\"id\":\(id),\"ok\":true}\n")
                    }
                }
            }
        }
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
