// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Foundation
import Network

/// Port: is a TV answering right now — one TCP knock on the Cast and remote
/// ports, all at once, about a second for a TV that's gone (as on Windows / Linux).
public enum TVReachability {
    /// Cast (8009, 8008), Android TV remote (6466), ADB (5555).
    public static let ports: [UInt16] = [8009, 8008, 6466, 5555]

    /// The usual ports plus the ADB port that last worked for this TV (wireless debugging has its own).
    public static func portsWith(adb: Int?) -> [UInt16] {
        guard let adb, let p = UInt16(exactly: adb), p > 0, !ports.contains(p) else { return ports }
        return ports + [p]
    }

    public static func isReachable(host: String, ports: [UInt16] = ports,
                                   timeout: TimeInterval = 1.0) async -> Bool {
        await withTaskGroup(of: Bool.self) { group in
            for port in ports {
                group.addTask { await knock(host: host, port: port, timeout: timeout) }
            }
            for await open in group where open {
                group.cancelAll()
                return true
            }
            return false
        }
    }

    private final class Once: @unchecked Sendable {
        private let lock = NSLock()
        private var done = false
        func claim() -> Bool {
            lock.lock(); defer { lock.unlock() }
            if done { return false }
            done = true
            return true
        }
    }

    private static let queue = DispatchQueue(label: "fling.port.reachability")

    static func knock(host: String, port: UInt16, timeout: TimeInterval) async -> Bool {
        guard let nwPort = NWEndpoint.Port(rawValue: port) else { return false }
        let connection = NWConnection(host: NWEndpoint.Host(host), port: nwPort, using: .tcp)
        let once = Once()
        return await withCheckedContinuation { (cont: CheckedContinuation<Bool, Never>) in
            let finish: @Sendable (Bool) -> Void = { open in
                guard once.claim() else { return }
                connection.stateUpdateHandler = nil
                connection.cancel()
                cont.resume(returning: open)
            }
            connection.stateUpdateHandler = { state in
                switch state {
                case .ready: finish(true)
                case .failed, .waiting, .cancelled: finish(false)   // refused, unreachable
                default: break
                }
            }
            connection.start(queue: queue)
            queue.asyncAfter(deadline: .now() + timeout) { finish(false) }
        }
    }
}

/// Port: the TV in use stopped answering (two checks in a row) while another
/// known TV answers — offer that one, one click (0.5.4 on Windows / Linux).
public struct SwitchAdvisor {
    private var away = 0
    private var awayHost: String?

    public init() {}

    /// `preferred`: TVs to offer first (paired Android TVs can do the most).
    public mutating func suggestion(current: DeviceInfo?, devices: [DeviceInfo],
                                    online: [String: Bool],
                                    preferred: Set<String> = []) -> DeviceInfo? {
        guard let current else { reset(); return nil }
        if awayHost != current.ip { away = 0; awayHost = current.ip }
        away = online[current.ip] == false ? away + 1 : 0
        guard away >= 2 else { return nil }
        let alternatives = devices.filter { $0.ip != current.ip && online[$0.ip] == true }
        return alternatives.min { a, b in
            let pa = preferred.contains(a.ip), pb = preferred.contains(b.ip)
            if pa != pb { return pa }
            return a.name.lowercased() < b.name.lowercased()
        }
    }

    public mutating func reset() { away = 0; awayHost = nil }
}
