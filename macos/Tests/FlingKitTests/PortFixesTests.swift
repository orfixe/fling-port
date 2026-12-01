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

