// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Foundation
import CryptoKit

/// Port (desktop `fling_tvicons.py`): the real names and icons of the TV's apps, read on the TV.
///
/// ADB alone gives only package names (labels and icons are inside each APK). A small program
/// (tv-icons.dex, source android/tvtool/Icons.java) is pushed to /data/local/tmp — as
/// scrcpy-server is — and run with app_process: it asks the TV's PackageManager and prints
/// "package TAB label TAB base64 PNG" per app. It only reads; nothing on the TV changes.
/// Icons are kept in ~/Library/Application Support/Fling Port/tv-icons (names in names.json),
/// so the tiles show them later without ADB.
public enum TVIcons {
    public static let dexName = "tv-icons"
    static let devicePath = "/data/local/tmp/fling-icons.dex"
    static let size = 192
    static let run = "CLASSPATH=\(devicePath) app_process / app.fling.tv.Icons "

    public struct Entry: Equatable, Sendable {
        public let package: String
        public let label: String
        public let png: Data
    }

    /// An Android package name (they go through the TV's shell, so nothing else may pass).
    public static func isPackage(_ s: String) -> Bool {
        s.count <= 255 && s.range(of: #"^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$"#, options: .regularExpression) != nil
    }

    /// The helper's output → entries with a real PNG (≤ 2 MB); `only` keeps those packages.
    public static func parse(_ out: String, only: Set<String>? = nil) -> [Entry] {
        var got: [Entry] = []
        for raw in out.split(whereSeparator: \.isNewline) {
            let f = raw.split(separator: "\t", omittingEmptySubsequences: false).map(String.init)
            guard f.count >= 3, isPackage(f[0]) else { continue }
            if let only, !only.contains(f[0]) { continue }
            let b64 = f[2].trimmingCharacters(in: .whitespaces)
            guard !b64.isEmpty, let png = Data(base64Encoded: b64, options: .ignoreUnknownCharacters),
                  png.count <= 2_000_000, png.starts(with: [0x89, 0x50, 0x4E, 0x47]) else { continue }
            let label = String(f[1].trimmingCharacters(in: .whitespaces).prefix(80))
            got.append(Entry(package: f[0], label: label, png: png))
        }
        return got
    }

    /// Runs the helper with `args`, pushing it first when the TV has another copy (or none).
    /// Blocking: call off the main actor.
    public static func runHelper(_ args: String, ip: String, adb: ADBClient, dex: String,
                                 timeout: TimeInterval = 60) throws -> String {
        guard let local = FileManager.default.contents(atPath: dex) else { throw TVAgentError("tv-icons.dex is missing from this Flingport") }
        let want = SHA256.hash(data: local).map { String(format: "%02x", $0) }.joined()
        let have = (try? adb.shell(ip, "sha256sum \(devicePath) 2>/dev/null", timeout: 8))?.stdout ?? ""
        if !have.trimmingCharacters(in: .whitespaces).hasPrefix(want) {
            let r = try adb.adb(["-s", adb.serial(ip), "push", dex, devicePath], timeout: 30)
            guard r.succeeded else { throw TVAgentError(ADBParse.lastLine(r.stderr + r.stdout) ?? "adb push failed") }
        }
        return try adb.shell(ip, run + args, timeout: timeout).stdout
    }

    /// Names and icons of these packages from the TV.
    public static func fetch(_ packages: [String], ip: String, adb: ADBClient, dex: String) throws -> [Entry] {
        var seen = Set<String>()
        let ok = packages.filter { isPackage($0) && seen.insert($0).inserted }
        guard !ok.isEmpty else { return [] }
        return parse(try runHelper(([String(size)] + ok).joined(separator: " "), ip: ip, adb: adb, dex: dex), only: Set(ok))
    }

    /// Every app the TV's launcher lists, in its order, with names and icons.
    public static func allApps(ip: String, adb: ADBClient, dex: String) throws -> [Entry] {
        parse(try runHelper("apps \(size)", ip: ip, adb: adb, dex: dex, timeout: 90))
    }
}

public struct TVAgentError: Error, CustomStringConvertible {
    public let description: String
    public init(_ d: String) { description = d }
}

/// Where the icons and names live on the Mac.
public final class TVIconStore: @unchecked Sendable {
    public let folder: URL
    private let lock = NSLock()
    private var names: [String: String]

    public static let standard = TVIconStore(folder: FileManager.default
        .urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        .appendingPathComponent("Fling Port/tv-icons", isDirectory: true))

    public init(folder: URL) {
        self.folder = folder
        let file = folder.appendingPathComponent("names.json")
        names = (try? Data(contentsOf: file)).flatMap { try? JSONDecoder().decode([String: String].self, from: $0) } ?? [:]
    }

    public func label(_ package: String) -> String? {
        lock.lock(); defer { lock.unlock() }
        return names[package]
    }

    public func iconURL(_ package: String) -> URL? {
        guard TVIcons.isPackage(package) else { return nil }
        let u = folder.appendingPathComponent(package + ".png")
        return FileManager.default.fileExists(atPath: u.path) ? u : nil
    }

    public func missing(_ packages: [String]) -> [String] {
        var seen = Set<String>()
        return packages.filter { TVIcons.isPackage($0) && seen.insert($0).inserted && iconURL($0) == nil }
    }

    /// Saves the icons and names; the packages that came with an icon.
    @discardableResult
    public func save(_ entries: [TVIcons.Entry]) -> [String] {
        let fm = FileManager.default
        try? fm.createDirectory(at: folder, withIntermediateDirectories: true)
        var got: [String] = []
        lock.lock(); defer { lock.unlock() }
        for e in entries {
            let dest = folder.appendingPathComponent(e.package + ".png")
            guard (try? e.png.write(to: dest, options: .atomic)) != nil else { continue }
            if !e.label.isEmpty { names[e.package] = e.label }
            got.append(e.package)
        }
        if !got.isEmpty, let data = try? JSONEncoder().encode(names) {
            try? data.write(to: folder.appendingPathComponent("names.json"), options: .atomic)
        }
        return got
    }
}
