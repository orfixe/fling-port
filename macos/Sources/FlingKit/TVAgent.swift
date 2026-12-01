// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Foundation
#if canImport(Darwin)
import Darwin
#endif

/// Port (desktop `fling_tvagent.py`): Fling Agent (app.fling.tv, android/tvagent) — Flingport's
/// small companion app on the TV. Installed over ADB only after the person allowed the TV helper;
/// it opens apps by their launcher entry and dims the picture (a black layer, 0–80 %).
///
/// Control link: `adb forward tcp:0 localabstract:fling-agent`, one JSON object per line. The
/// agent opens with `{"ev":"hello","proto":1,"code":7,"features":[…],"perm":{…}}`; requests
/// `{"id":n,"op":…}` get `{"id":n,"ok":true,…}` or `{"id":n,"ok":false,"err":"…"}`. Ops: ping, now,
/// launch {pkg | uri}, volume [set | delta | mute], health, sub {events}, dim [level].
public enum TVAgent {
    public static let package = "app.fling.tv"
    public static let apkName = "tv-agent"
    /// android/tvagent/AndroidManifest.xml versionCode; an older agent on the TV is updated.
    public static let versionCode = 7
    public static let service = package + "/.AgentService"
    static let socketName = "fling-agent"
    /// The dimming levels the panel offers (the agent caps at 80).
    public static let dimChoices = [0, 20, 40, 60, 80]

    // MARK: - pure parts (tested without a TV)

    /// `dumpsys package app.fling.tv | grep versionCode=` → the code, 0 when it isn't installed.
    public static func installedCode(_ dumpsys: String) -> Int {
        guard let r = dumpsys.range(of: #"versionCode=(\d+)"#, options: .regularExpression) else { return 0 }
        return Int(dumpsys[r].dropFirst("versionCode=".count)) ?? 0
    }

    /// The shell commands after an install: what the agent needs, then start it.
    public static func grantCommands(sdk: Int?) -> [String] {
        var c = [
            "pm grant \(package) android.permission.WRITE_SECURE_SETTINGS",
            "appops set \(package) SYSTEM_ALERT_WINDOW allow",            // dimming, the LIVE cursor
            "appops set \(package) GET_USAGE_STATS allow",                // the app in front
            "cmd appops write-settings",
        ]
        let s = sdk ?? 0
        if s >= 27 { c.append("cmd notification allow_listener \(package)/\(package).MediaListener") }
        if s >= 33 { c.append("pm grant \(package) android.permission.POST_NOTIFICATIONS") }
        let start = (sdk ?? 26) >= 26 ? "start-foreground-service" : "startservice"
        c.append("am \(start) -n \(service)")
        return c
    }

    /// One request line (keys sorted, so it is the same every time).
    public static func requestLine(id: Int, op: String, args: [String: Any] = [:]) -> String {
        var o = args
        o["id"] = id
        o["op"] = op
        let data = (try? JSONSerialization.data(withJSONObject: o, options: [.sortedKeys])) ?? Data("{}".utf8)
        return (String(data: data, encoding: .utf8) ?? "{}") + "\n"
    }

    public struct Hello: Equatable, Sendable {
        public var proto: Int
        public var code: Int
        public var features: [String]
        public var perm: [String: Bool]
        public func has(_ feature: String) -> Bool { features.contains(feature) }
    }

    /// The agent's first line; nil for anything else (an old agent: adb closes at once).
    public static func hello(_ line: String) -> Hello? {
        guard let o = object(line), o["ev"] as? String == "hello" else { return nil }
        let proto = (o["proto"] as? NSNumber)?.intValue ?? 0
        guard proto >= 1 else { return nil }
        var perm: [String: Bool] = [:]
        for (k, v) in (o["perm"] as? [String: Any]) ?? [:] { perm[k] = (v as? NSNumber)?.boolValue ?? false }
        return Hello(proto: proto, code: (o["code"] as? NSNumber)?.intValue ?? 0,
                     features: (o["features"] as? [Any])?.compactMap { $0 as? String } ?? [], perm: perm)
    }

    public struct Reply {
        public let id: Int
        public let ok: Bool
        public let err: String?
        public let body: [String: Any]
    }

    /// A reply to request `id`; nil for events (`ev` without `id`) and broken lines.
    public static func reply(_ line: String) -> Reply? {
        guard let o = object(line), let id = (o["id"] as? NSNumber)?.intValue else { return nil }
        let ok = (o["ok"] as? NSNumber)?.boolValue ?? false
        return Reply(id: id, ok: ok, err: ok ? nil : ((o["err"] as? String) ?? "failed"), body: o)
    }

    /// `health`'s rows ([key, value] pairs): the TV's state and the problems the agent found.
    public struct Health: Equatable, Sendable {
        public var values: [String: String] = [:]
        public var problems: [(code: String, detail: String)] = []
        public var fixed: [String] = []
        public static func == (a: Health, b: Health) -> Bool {
            a.values == b.values && a.fixed == b.fixed
                && a.problems.map(\.code) == b.problems.map(\.code) && a.problems.map(\.detail) == b.problems.map(\.detail)
        }
    }

    public static func health(_ body: [String: Any]) -> Health {
        var h = Health()
        for row in (body["rows"] as? [Any]) ?? [] {
            guard let r = row as? [Any], r.count >= 2, let k = r[0] as? String, let v = r[1] as? String else { continue }
            switch k {
            case "problem":
                let parts = v.split(separator: "\t", maxSplits: 1).map(String.init)
                let code = parts.first?.trimmingCharacters(in: .whitespaces) ?? ""
                let detail = parts.count > 1 ? parts[1].trimmingCharacters(in: .whitespaces) : ""
                h.problems.append((code: code, detail: detail))
            case "fixed": h.fixed.append(v.trimmingCharacters(in: .whitespaces))
            default: h.values[k] = v.trimmingCharacters(in: .whitespaces)
            }
        }
        return h
    }

    static func object(_ line: String) -> [String: Any]? {
        guard let d = line.trimmingCharacters(in: .whitespacesAndNewlines).data(using: .utf8), !d.isEmpty else { return nil }
        return (try? JSONSerialization.jsonObject(with: d)) as? [String: Any]
    }

    // MARK: - on the TV (blocking: call off the main actor)

    /// Installs or updates the agent, grants what it needs, starts it. "ok", or why not.
    public static func ensure(ip: String, adb: ADBClient, apk: String?) -> String {
        func sh(_ cmd: String, _ t: TimeInterval = 12) -> String {
            guard let r = try? adb.shell(ip, cmd, timeout: t) else { return "" }
            return r.stdout + r.stderr
        }
        if installedCode(sh("dumpsys package \(package) | grep -m1 versionCode=")) < versionCode {
            guard let apk else { return "tv-agent.apk is missing from this Flingport" }
            if let why = adb.install(ip: ip, apks: [apk]) {
                guard why.contains("UPDATE_INCOMPATIBLE") else { return why }
                _ = try? adb.adb(["-s", adb.serial(ip), "uninstall", package], timeout: 30)   // signed by someone else
                if let again = adb.install(ip: ip, apks: [apk]) { return again }
            }
        }
        let sdk = Int(sh("getprop ro.build.version.sdk", 8).trimmingCharacters(in: .whitespacesAndNewlines))
        for c in grantCommands(sdk: sdk) { _ = sh(c) }
        return "ok"
    }
}

/// The open control link to one TV's agent. Blocking; one request at a time.
public final class TVAgentLink: @unchecked Sendable {
    public enum Failure: Error, Equatable { case closed, timeout, agent(String) }

    public let ip: String
    public private(set) var hello: TVAgent.Hello?
    private let adb: ADBClient
    private var fd: Int32 = -1
    private var port = 0
    private var buffer = Data()
    private var nextID = 0
    private let lock = NSLock()

    public init(ip: String, adb: ADBClient) {
        self.ip = ip
        self.adb = adb
    }

    deinit { close() }

    public var alive: Bool { lock.lock(); defer { lock.unlock() }; return fd >= 0 }

    /// Connects and reads the hello; false when the agent is old, not running or ADB is off.
    public func open(timeout: TimeInterval = 2) -> Bool {
        lock.lock(); defer { lock.unlock() }
        guard fd < 0 else { return true }
        guard let fw = try? adb.adb(["-s", adb.serial(ip), "forward", "tcp:0", "localabstract:\(TVAgent.socketName)"], timeout: 5),
              let p = Int(fw.stdout.trimmingCharacters(in: .whitespacesAndNewlines)), p > 0 else { return false }
        port = p
        let s = socket(AF_INET, SOCK_STREAM, 0)
        guard s >= 0 else { closeLocked(); return false }
        var addr = sockaddr_in()
        addr.sin_family = sa_family_t(AF_INET)
        addr.sin_port = in_port_t(UInt16(p).bigEndian)
        addr.sin_addr.s_addr = inet_addr("127.0.0.1")
        let ok = withUnsafePointer(to: &addr) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                connect(s, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) == 0
            }
        }
        guard ok else { Darwin.close(s); closeLocked(); return false }
        var one: Int32 = 1
        setsockopt(s, Int32(IPPROTO_TCP), TCP_NODELAY, &one, socklen_t(MemoryLayout<Int32>.size))
        setsockopt(s, SOL_SOCKET, SO_NOSIGPIPE, &one, socklen_t(MemoryLayout<Int32>.size))
        fd = s
        buffer = Data()
        guard let line = readLine(deadline: Date().addingTimeInterval(timeout)), let h = TVAgent.hello(line) else {
            closeLocked()
            return false
        }
        hello = h
        return true
    }

    /// One request; the agent's answer, or `Failure` (its "err", or closed / timeout).
    public func call(_ op: String, _ args: [String: Any] = [:], timeout: TimeInterval = 4) throws -> [String: Any] {
        lock.lock(); defer { lock.unlock() }
        guard fd >= 0 else { throw Failure.closed }
        nextID += 1
        let id = nextID
        let bytes = Array(TVAgent.requestLine(id: id, op: op, args: args).utf8)
        let sent = bytes.withUnsafeBytes { send(fd, $0.baseAddress, $0.count, 0) }
        guard sent == bytes.count else { closeLocked(); throw Failure.closed }
        let deadline = Date().addingTimeInterval(timeout)
        while true {
            guard let line = readLine(deadline: deadline) else {
                if fd < 0 { throw Failure.closed }
                throw Failure.timeout
            }
            guard let r = TVAgent.reply(line), r.id == id else { continue }       // events, older replies
            if !r.ok { throw Failure.agent(r.err ?? "failed") }
            return r.body
        }
    }

    /// Opens an app by its TV launcher entry (or a link); nil, or the agent's reason
    /// ("missing", "no_activity", "denied", "bad_pkg", "closed", "timeout").
    public func launch(package: String = "", uri: String = "") -> String? {
        var args: [String: Any] = [:]
        if !package.isEmpty { args["pkg"] = package }
        if !uri.isEmpty { args["uri"] = uri }
        do { _ = try call("launch", args, timeout: 8); return nil }
        catch let f as Failure { return Self.word(f) }
        catch { return "failed" }
    }

    /// Dims the picture (0–80 %); the level now in force. `Failure.agent("overlay")` when the TV
    /// doesn't let the agent draw over other apps.
    public func dim(_ level: Int? = nil) throws -> Int {
        let body = try call("dim", level.map { ["level": $0] } ?? [:])
        return (body["dim"] as? NSNumber)?.intValue ?? 0
    }

    public func health() throws -> TVAgent.Health { TVAgent.health(try call("health")) }

    /// Round trip to the agent in ms (ADB's link included).
    public func ping() throws -> Double {
        let t0 = Date()
        _ = try call("ping", timeout: 3)
        return Date().timeIntervalSince(t0) * 1000
    }

    /// The agent answers right now. Android 14 freezes an app in the background: its socket stays
    /// open and nothing comes back, so a call would wait out its whole timeout. A silent agent's
    /// link is closed.
    public func answering(timeout: TimeInterval = 1) -> Bool {
        do {
            _ = try call("ping", timeout: timeout)
            return true
        } catch Failure.agent {
            return true
        } catch {
            close()
            return false
        }
    }

    public func close() {
        lock.lock(); defer { lock.unlock() }
        closeLocked()
    }

    static func word(_ f: Failure) -> String {
        switch f {
        case .closed: return "closed"
        case .timeout: return "timeout"
        case .agent(let e): return e
        }
    }

    private func closeLocked() {
        if fd >= 0 { Darwin.close(fd); fd = -1 }
        if port > 0 {
            _ = try? adb.adb(["-s", adb.serial(ip), "forward", "--remove", "tcp:\(port)"], timeout: 5)
            port = 0
        }
    }

    /// The next line from the agent, or nil (closed, or nothing before `deadline`).
    private func readLine(deadline: Date) -> String? {
        while true {
            if let nl = buffer.firstIndex(of: 0x0A) {
                let line = buffer[buffer.startIndex..<nl]
                buffer.removeSubrange(buffer.startIndex...nl)
                return String(decoding: line, as: UTF8.self)
            }
            let left = deadline.timeIntervalSinceNow
            guard left > 0, fd >= 0 else { return nil }
            var tv = timeval(tv_sec: Int(left), tv_usec: Int32((left - Double(Int(left))) * 1_000_000))
            setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, socklen_t(MemoryLayout<timeval>.size))
            var chunk = [UInt8](repeating: 0, count: 4096)
            let n = recv(fd, &chunk, chunk.count, 0)
            if n > 0 {
                buffer.append(contentsOf: chunk[0..<n])
            } else if n < 0 && (errno == EAGAIN || errno == EWOULDBLOCK || errno == EINTR) {
                continue
            } else {
                closeLocked()
                return nil
            }
        }
    }
}
