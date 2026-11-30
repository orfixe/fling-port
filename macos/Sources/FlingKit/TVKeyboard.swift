// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Foundation
#if canImport(Darwin)
import Darwin
#endif

/// Port (Windows / Linux `fling_tvkeyboard.py`, Android `TvKeyboard.java`): typing on the TV
/// over ADB in any alphabet, through Flingport's own keyboard on the TV (android/tvkeyboard — an
/// input method that draws nothing). The Mac switches the TV to it for a moment, sends the
/// text and gives the TV its own keyboard back.
///
/// Protocol: the abstract socket "fling-kb" on the TV, reachable only by the shell user
/// (`adb forward`), one UTF-8 line per command — `V <ime>` (keyboard to go back to),
/// `S <base64>` (the field becomes exactly this text), `E` (Enter / the field's action),
/// `X` (hand the TV back).
public enum TVKeyboard {
    public static let package = "app.fling.keyboard"
    public static let ime = "app.fling.keyboard/.FlingKeyboard"
    static let socketName = "fling-kb"
    /// The remote service's input method: never set by hand (it crashes).
    static let bridge = "com.google.android.tv.remote.service"

    public enum Failure: Error, Equatable { case failed(String) }

    /// The lines sent to the keyboard (tested without a TV).
    public static func commands(text: String, previous: String?, enter: Bool) -> String {
        var lines: [String] = []
        if let p = previous, !p.isEmpty, p != ime, !p.hasPrefix(bridge) {
            lines.append("V \(p)")
        }
        lines.append("S " + Data(text.utf8).base64EncodedString())
        if enter { lines.append("E") }
        lines.append("X")
        return lines.joined(separator: "\n") + "\n"
    }

    /// Blocking: call it off the main actor. `apk` = the bundled tv-keyboard.apk (installed
    /// the first time). Throws `Failure.failed` with a short reason.
    public static func type(_ text: String, ip: String, adb: ADBClient, apk: String?, enter: Bool = false) throws {
        let serial = adb.serial(ip)
        func sh(_ cmd: String, _ t: TimeInterval = 8) -> String {
            guard let r = try? adb.shell(ip, cmd, timeout: t) else { return "" }
            return r.stdout + r.stderr
        }
        if !sh("pm path \(package)").contains(package) {
            guard let apk else { throw Failure.failed("tv-keyboard.apk is missing from this Flingport") }
            if let why = adb.install(ip: ip, apks: [apk]) { throw Failure.failed(why) }
        }
        var prev = sh("settings get secure default_input_method")
            .split(whereSeparator: \.isNewline).first.map { $0.trimmingCharacters(in: .whitespaces) } ?? ""
        if prev == ime || prev.hasPrefix(bridge) {
            // ours left over, or the remote service's bridge (it crashes when set by hand):
            // go back to the TV's first ordinary keyboard instead
            prev = sh("ime list -s").split(whereSeparator: \.isNewline)
                .map { $0.trimmingCharacters(in: .whitespaces) }
                .first { !$0.isEmpty && $0 != ime && !$0.hasPrefix(bridge) } ?? ""
        }
        _ = sh("ime enable \(ime) >/dev/null 2>&1; ime set \(ime)")
        guard let fw = try? adb.adb(["-s", serial, "forward", "tcp:0", "localabstract:\(socketName)"], timeout: 8),
              let port = Int(fw.stdout.trimmingCharacters(in: .whitespacesAndNewlines)) else {
            restore(prev, sh)
            throw Failure.failed("adb forward failed")
        }
        defer {
            _ = try? adb.adb(["-s", serial, "forward", "--remove", "tcp:\(port)"], timeout: 5)
            restore(prev, sh)
        }
        guard let fd = connectKeyboard(port: port) else { throw Failure.failed("the TV keyboard did not answer") }
        defer { close(fd) }
        let bytes = Array(commands(text: text, previous: prev, enter: enter).utf8)
        guard bytes.withUnsafeBytes({ send(fd, $0.baseAddress, $0.count, 0) }) == bytes.count else {
            throw Failure.failed("the TV keyboard closed the link")
        }
        usleep(300_000)                                         // let it read before the line closes
    }

    /// Android lets an input method switch only while a field is focused: put the TV's own
    /// keyboard back from the shell if the keyboard couldn't.
    private static func restore(_ prev: String, _ sh: (String, TimeInterval) -> String) {
        guard !prev.isEmpty else { return }
        for _ in 0..<3 {
            if sh("settings get secure default_input_method", 8).trimmingCharacters(in: .whitespacesAndNewlines) != ime { return }
            _ = sh("ime set \(prev)", 8)
            usleep(200_000)
        }
    }

    /// adb accepts the local end at once; while nobody listens on the TV it closes it — retry
    /// until the keyboard's socket is up (it starts when the keyboard is switched on).
    private static func connectKeyboard(port: Int) -> Int32? {
        for _ in 0..<25 {
            let fd = socket(AF_INET, SOCK_STREAM, 0)
            if fd < 0 { return nil }
            var addr = sockaddr_in()
            addr.sin_family = sa_family_t(AF_INET)
            addr.sin_port = in_port_t(UInt16(port).bigEndian)
            addr.sin_addr.s_addr = inet_addr("127.0.0.1")
            let ok = withUnsafePointer(to: &addr) {
                $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                    connect(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) == 0
                }
            }
            if ok {
                var tv = timeval(tv_sec: 0, tv_usec: 250_000)
                setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, socklen_t(MemoryLayout<timeval>.size))
                var b: UInt8 = 0
                let n = recv(fd, &b, 1, 0)
                if n < 0 && (errno == EAGAIN || errno == EWOULDBLOCK) { return fd }   // open and quiet
            }
            close(fd)
            usleep(150_000)
        }
        return nil
    }
}
