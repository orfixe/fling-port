// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Foundation

/// Port (desktop `fling_tvtweaks.py`, Android `TvTweaks.java`): Optimise TV — switch off the
/// maker's ad, promo and telemetry preinstalls on an Android TV / Google TV, reversibly, only
/// when the person ticks them.
///
/// - looks (read-only): getprop, settings, `pm list packages` (and `-d`), what answers Home;
///   offers only packages from tv-cleanup.json that are installed — never Home, the keyboard in
///   use or anything protected;
/// - switches off with `pm disable-user --user 0 <pkg>`, one package per command, the name
///   checked. Never uninstall, never `pm clear`;
/// - remembers every change per TV, so "Restore all" turns exactly those back on
///   (`pm enable`, `cmd package install-existing` when the package went missing for the user);
/// - optional: the three animation scales 0.5, the old values kept and put back.
public enum TVTweaks {
    public enum Risk: String, Codable, CaseIterable, Sendable { case safe, caution, expert }

    public struct Vendor: Codable, Equatable, Sendable {
        public let id: String
        public let title: String
        public let props: String
        public let markers: [String]
    }

    public struct Tweak: Codable, Equatable, Sendable {
        public let pkg: String           // exact, or "prefix.*" for a family
        public let vendor: String
        public let risk: Risk
        public let name: String
        public let ru: String
        public let en: String

        public func matches(_ p: String) -> Bool {
            if pkg.hasSuffix(".*") {
                let prefix = String(pkg.dropLast())          // keeps the dot
                return p.hasPrefix(prefix) && p.count > prefix.count
            }
            return p == pkg
        }
    }

    /// android/assets/tv-cleanup.json — the same lists as the PC and Android apps.
    public struct Catalog: Codable, Sendable {
        public let vendors: [Vendor]
        public let protected: [String]
        public let protectedPrefixes: [String]
        public let tweaks: [Tweak]

        public static func load(_ data: Data) -> Catalog? { try? JSONDecoder().decode(Catalog.self, from: data) }

        public func isProtected(_ p: String, extra: Set<String> = []) -> Bool {
            protected.contains(p) || extra.contains(p) || protectedPrefixes.contains { p.hasPrefix($0) }
        }

        /// The entry that covers this package (an exact name wins over a family).
        public func tweak(for p: String, vendors: [String]? = nil) -> Tweak? {
            var best: Tweak?
            for t in tweaks where vendors == nil || vendors!.contains(t.vendor) {
                guard t.matches(p) else { continue }
                if !t.pkg.hasSuffix(".*") { return t }
                if best == nil { best = t }
            }
            return best
        }

        public func vendorTitle(_ id: String) -> String { vendors.first { $0.id == id }?.title ?? id }
    }

    public static let animKeys = ["window_animation_scale", "transition_animation_scale", "animator_duration_scale"]
    public static let animFast = "0.5"

    public static func isPackage(_ s: String) -> Bool {
        s.count <= 255 && s.range(of: #"^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$"#, options: .regularExpression) != nil
    }

    // MARK: - reading the TV

    /// One fixed command line for the TV's sh (nothing from outside goes into it).
    public static let probe: String = {
        let props = [("maker", "ro.product.manufacturer"), ("brand", "ro.product.brand"), ("model", "ro.product.model"),
                     ("device", "ro.product.device"), ("chars", "ro.build.characteristics"),
                     ("android", "ro.build.version.release"), ("serial", "ro.serialno"),
                     ("osname", "ro.build.version.name")]
        var parts = props.map { "echo \($0.0)=$(getprop \($0.1))" }
        parts.append("echo ime=$(settings get secure default_input_method)")
        parts += animKeys.map { "echo \($0)=$(settings get global \($0))" }
        return parts.joined(separator: "; ")
    }()
    static let home = "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME"

    public static func parseKV(_ text: String) -> [String: String] {
        var out: [String: String] = [:]
        for line in text.replacingOccurrences(of: "\r", with: "").split(separator: "\n") {
            guard let eq = line.firstIndex(of: "=") else { continue }
            let k = line[..<eq].trimmingCharacters(in: .whitespaces)
            if !k.isEmpty { out[k] = line[line.index(after: eq)...].trimmingCharacters(in: .whitespaces) }
        }
        return out
    }

    public static func parsePackages(_ text: String) -> Set<String> {
        var out = Set<String>()
        for line in text.replacingOccurrences(of: "\r", with: "").split(separator: "\n") {
            let l = line.trimmingCharacters(in: .whitespaces)
            guard l.hasPrefix("package:") else { continue }
            let p = String(l.dropFirst(8))
            if isPackage(p) { out.insert(p) }
        }
        return out
    }

    /// Packages of the activities that answer Home (`pkg/.Activity` lines).
    public static func parseHome(_ text: String) -> Set<String> {
        var out = Set<String>()
        for line in text.replacingOccurrences(of: "\r", with: "").split(separator: "\n") {
            let l = line.trimmingCharacters(in: .whitespaces)
            guard l.range(of: #"^[A-Za-z][\w.]*/[\w.$]+$"#, options: .regularExpression) != nil,
                  let slash = l.firstIndex(of: "/") else { continue }
            let p = String(l[..<slash])
            if isPackage(p) { out.insert(p) }
        }
        return out
    }

    public static func matchVendors(_ props: [String: String], installed: Set<String>, catalog: Catalog) -> [String] {
        let hay = ["maker", "brand", "model", "device"].map { props[$0] ?? "" }.joined(separator: " ").lowercased()
        var out = ["android"]
        for v in catalog.vendors where v.id != "android" {
            let byProps = !v.props.isEmpty && hay.range(of: v.props, options: .regularExpression) != nil
            let byMarker = v.markers.contains { m in installed.contains { $0.hasPrefix(m) } }
            if byProps || byMarker { out.append(v.id) }
        }
        return out
    }

    /// Where this TV's changes are kept: maker|model|serial (the address when the TV hides it).
    public static func tvKey(_ props: [String: String], ip: String) -> String {
        var serial = props["serial"] ?? ""
        if serial.range(of: #"^[\w.:-]{3,64}$"#, options: .regularExpression) == nil { serial = ip }
        let parts = ["maker", "model"].map { k -> String in
            let v = props[k] ?? ""
            let clean = (v.isEmpty ? "?" : v).replacingOccurrences(of: #"[^\w.-]+"#, with: "_", options: .regularExpression)
            return String(clean.prefix(40))
        }
        return (parts + [serial]).joined(separator: "|")
    }

    public struct Offer: Equatable, Sendable {
        public let pkg: String
        public let tweak: Tweak
        public let disabled: Bool        // already off on the TV (by anyone)
    }

    public static func offers(installed: Set<String>, disabled: Set<String>, vendors: [String],
                              protected: Set<String>, catalog: Catalog) -> [Offer] {
        var out: [Offer] = []
        for p in installed.sorted() where !catalog.isProtected(p, extra: protected) {
            if let t = catalog.tweak(for: p, vendors: vendors) { out.append(Offer(pkg: p, tweak: t, disabled: disabled.contains(p))) }
        }
        let risk = Dictionary(uniqueKeysWithValues: Risk.allCases.enumerated().map { ($1, $0) })
        let vorder = Dictionary(catalog.vendors.enumerated().map { ($1.id, $0) }, uniquingKeysWith: { a, _ in a })
        out.sort { a, b in
            let ra = risk[a.tweak.risk] ?? 9, rb = risk[b.tweak.risk] ?? 9
            if ra != rb { return ra < rb }
            let va = vorder[a.tweak.vendor] ?? 99, vb = vorder[b.tweak.vendor] ?? 99
            if va != vb { return va < vb }
            return a.pkg < b.pkg
        }
        return out
    }

    public struct Detection: Sendable {
        public var ip = ""
        public var props: [String: String] = [:]
        public var vendors: [String] = []
        public var fireOS = false
        public var installed = Set<String>()
        public var disabled = Set<String>()
        public var protected = Set<String>()
        public var offers: [Offer] = []
        public var anim: [String: String] = [:]
        public var key = ""
        public var error = ""

        public init() {}

        public func offer(_ p: String) -> Offer? { offers.first { $0.pkg == p } }

        public var title: String {
            let maker = (props["maker"] ?? "").isEmpty ? (props["brand"] ?? "") : (props["maker"] ?? "")
            let model = props["model"] ?? ""
            if !maker.isEmpty, model.lowercased().contains(maker.lowercased()) { return model }
            return [maker, model].filter { !$0.isEmpty }.joined(separator: " ")
        }

        /// The animation scales are all 0.5 already.
        public var animFast: Bool { TVTweaks.animKeys.allSatisfy { anim[$0] == TVTweaks.animFast } }
    }

    /// (adb args after `-s serial`, timeout) → the result.
    public typealias Run = ([String], TimeInterval) -> ProcessResult

    static func out(_ r: ProcessResult) -> String { (r.stdout + r.stderr).replacingOccurrences(of: "\r", with: "") }

    /// Read-only look at the TV.
    public static func detect(_ run: Run, ip: String, catalog: Catalog) -> Detection {
        var d = Detection()
        d.ip = ip
        let r = run(["shell", probe], 15)
        guard r.exitCode == 0 else {
            d.error = String(out(r).trimmingCharacters(in: .whitespacesAndNewlines).prefix(200))
            if d.error.isEmpty { d.error = "no answer" }
            return d
        }
        let kv = parseKV(r.stdout)
        for k in ["maker", "brand", "model", "device", "chars", "android", "serial", "osname"] { d.props[k] = kv[k] ?? "" }
        for k in animKeys { d.anim[k] = (kv[k] ?? "").isEmpty ? "null" : kv[k]! }
        let list = run(["shell", "pm", "list", "packages"], 20)
        guard list.exitCode == 0 else {
            d.error = String(out(list).trimmingCharacters(in: .whitespacesAndNewlines).prefix(200))
            if d.error.isEmpty { d.error = "pm list packages failed" }
            return d
        }
        d.installed = parsePackages(list.stdout)
        d.disabled = parsePackages(run(["shell", "pm", "list", "packages", "-d"], 20).stdout)
        d.protected = parseHome(run(["shell", home], 15).stdout)
        let ime = String((kv["ime"] ?? "").split(separator: "/").first ?? "")
        if isPackage(ime) { d.protected.insert(ime) }
        d.vendors = matchVendors(d.props, installed: d.installed, catalog: catalog)
        d.fireOS = d.vendors.contains("amazon") || (d.props["osname"] ?? "").lowercased().contains("fire os")
        if d.fireOS, !d.vendors.contains("amazon") { d.vendors.append("amazon") }
        d.key = tvKey(d.props, ip: ip)
        d.offers = offers(installed: d.installed, disabled: d.disabled, vendors: d.vendors,
                          protected: d.protected, catalog: catalog)
        return d
    }

    // MARK: - changing the TV (only on request)

    public struct Result: Equatable, Sendable {
        public let pkg: String
        public let ok: Bool
        public let msg: String
    }

    public static func disableArgs(_ p: String) -> [String]? { isPackage(p) ? ["shell", "pm", "disable-user", "--user", "0", p] : nil }
    public static func enableArgs(_ p: String) -> [String]? { isPackage(p) ? ["shell", "pm", "enable", "--user", "0", p] : nil }
    public static func installExistingArgs(_ p: String) -> [String]? {
        isPackage(p) ? ["shell", "cmd", "package", "install-existing", "--user", "0", p] : nil
    }

    static func lastLine(_ s: String) -> String {
        String((s.split(separator: "\n").last.map(String.init) ?? "").prefix(200))
    }

    /// Switches one offered package off; refuses anything not offered for this TV.
    public static func disable(_ run: Run, _ det: Detection, _ p: String, catalog: Catalog) -> Result {
        guard let args = disableArgs(p) else { return Result(pkg: String(p.prefix(80)), ok: false, msg: "bad package name") }
        guard let o = det.offer(p), !catalog.isProtected(p, extra: det.protected) else {
            return Result(pkg: p, ok: false, msg: "not offered for this TV")
        }
        if o.disabled { return Result(pkg: p, ok: true, msg: "already off") }
        let r = run(args, 20)
        let text = out(r).trimmingCharacters(in: .whitespacesAndNewlines)
        let ok = r.exitCode == 0 && text.contains("disabled-user") && !text.contains("Error") && !text.contains("Exception")
        return Result(pkg: p, ok: ok, msg: lastLine(text))
    }

    /// Turns a package Flingport switched off back on (install-existing first if it went missing).
    public static func enable(_ run: Run, _ p: String) -> Result {
        guard let on = enableArgs(p), let again = installExistingArgs(p) else {
            return Result(pkg: String(p.prefix(80)), ok: false, msg: "bad package name")
        }
        let r = run(on, 20)
        let text = out(r).trimmingCharacters(in: .whitespacesAndNewlines)
        if r.exitCode == 0 && text.contains("new state: enabled") { return Result(pkg: p, ok: true, msg: lastLine(text)) }
        let r2 = run(again, 30)
        let r3 = run(on, 20)
        let text3 = out(r3).trimmingCharacters(in: .whitespacesAndNewlines)
        let ok = r3.exitCode == 0 && text3.contains("new state: enabled")
        let any = [text3, out(r2).trimmingCharacters(in: .whitespacesAndNewlines), text].first { !$0.isEmpty } ?? ""
        return Result(pkg: p, ok: ok, msg: lastLine(any))
    }

    public static func animApplyArgs(_ key: String) -> [String]? {
        animKeys.contains(key) ? ["shell", "settings", "put", "global", key, animFast] : nil
    }

    /// The old value back ("null" = it was never set: delete it).
    public static func animRestoreArgs(_ key: String, _ old: String?) -> [String]? {
        guard animKeys.contains(key) else { return nil }
        guard let old, !old.isEmpty, old != "null" else { return ["shell", "settings", "delete", "global", key] }
        guard old.range(of: #"^\d{1,2}(\.\d{1,3})?$"#, options: .regularExpression) != nil else { return nil }
        return ["shell", "settings", "put", "global", key, old]
    }

    public static func animApply(_ run: Run) -> [Result] {
        animKeys.compactMap { k in
            guard let a = animApplyArgs(k) else { return nil }
            let r = run(a, 10)
            let text = out(r).trimmingCharacters(in: .whitespacesAndNewlines)
            return Result(pkg: k, ok: r.exitCode == 0 && text.isEmpty, msg: String(text.prefix(200)))
        }
    }

    public static func animRestore(_ run: Run, saved: [String: String]) -> [Result] {
        animKeys.compactMap { k in
            guard let old = saved[k] else { return nil }
            guard let a = animRestoreArgs(k, old) else { return Result(pkg: k, ok: false, msg: "bad value: \(old)") }
            let r = run(a, 10)
            let text = out(r).trimmingCharacters(in: .whitespacesAndNewlines)
            return Result(pkg: k, ok: r.exitCode == 0 && !text.contains("Error"), msg: String(text.prefix(200)))
        }
    }
}

/// What Flingport changed, per TV (UserDefaults "tvTweaks"; desktop conf "tv_tweaks").
public final class TVTweaksBook {
    public struct Record: Codable, Equatable {
        public var model = ""
        public var ip = ""
        public var serial = ""
        public var pkgs: [String: String] = [:]          // package → when Flingport switched it off
        public var anim: [String: String]?               // the values before Flingport's first change
    }

    static let key = "tvTweaks"
    private let defaults: UserDefaults
    public private(set) var records: [String: Record]

    public init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        records = defaults.data(forKey: Self.key).flatMap { try? JSONDecoder().decode([String: Record].self, from: $0) } ?? [:]
    }

    private func save() {
        if let data = try? JSONEncoder().encode(records) { defaults.set(data, forKey: Self.key) }
    }

    public func packages(_ key: String) -> [String] { (records[key]?.pkgs.keys).map { $0.filter(TVTweaks.isPackage).sorted() } ?? [] }
    public func anim(_ key: String) -> [String: String] { records[key]?.anim ?? [:] }

    /// Noted before the packages go off: a crash halfway still leaves a way back.
    public func add(_ det: TVTweaks.Detection, _ pkgs: [String], now: Date = Date()) {
        var r = records[det.key] ?? Record()
        r.model = det.title
        r.ip = det.ip
        r.serial = det.props["serial"] ?? ""
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd HH:mm:ss"
        let at = f.string(from: now)
        for p in pkgs where TVTweaks.isPackage(p) && r.pkgs[p] == nil { r.pkgs[p] = at }
        records[det.key] = r
        save()
    }

    public func drop(_ key: String, _ pkgs: [String]) {
        guard var r = records[key] else { return }
        for p in pkgs { r.pkgs[p] = nil }
        records[key] = r
        prune(key)
    }

    /// Keeps the values from before the first change (never overwrites them with 0.5).
    public func saveAnim(_ det: TVTweaks.Detection) {
        var r = records[det.key] ?? Record()
        r.model = det.title
        var a = r.anim ?? [:]
        for k in TVTweaks.animKeys where a[k] == nil { a[k] = det.anim[k] ?? "null" }
        r.anim = a
        records[det.key] = r
        save()
    }

    public func clearAnim(_ key: String) {
        records[key]?.anim = nil
        prune(key)
    }

    private func prune(_ key: String) {
        if let r = records[key], r.pkgs.isEmpty, (r.anim ?? [:]).isEmpty { records[key] = nil }
        save()
    }
}
