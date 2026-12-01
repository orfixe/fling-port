// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Foundation

/// Port (desktop "Помощник на ТВ" / conf `tv_helper`): what Flingport puts on the TV over ADB, and
/// only after the person said yes — Fling Agent (TVAgent) and the one-off icon reader (TVIcons).
/// With it the app tiles show the TV's own names and icons, "Add an app from the TV" lists every
/// app on the TV, tiles open apps by their launcher entry, and the "⋯" menu can dim the picture.
@MainActor
public final class TVHelper: ObservableObject {
    public enum Consent: String, Sendable { case yes, no }
    static let consentKey = "tvHelper"

    @Published public private(set) var consent: Consent?
    /// Bumped when names or icons arrive, so the tiles redraw.
    @Published public private(set) var revision = 0
    /// The apps the TV's launcher lists (packages, in its order), read once per TV per run.
    @Published public private(set) var tvApps: [String] = []
    /// The dimming level the agent reported last.
    @Published public private(set) var dimLevel = 0
    @Published public private(set) var working = false

    public let icons: TVIconStore
    /// A line for the panel (English; the panel translates).
    public var onMessage: ((String) -> Void)?

    private let adb: ADBController
    private let defaults: UserDefaults
    private let resource: (String, String) -> String?
    private var links: [String: TVAgentLink] = [:]
    private var ensured: Set<String> = []
    private var listed: [String: [String]] = [:]
    /// When a TV's agent last gave no answer; its link is tried again a minute later.
    private var silentAt: [String: Date] = [:]
    static let silentRetry: TimeInterval = 60

    public init(adb: ADBController, defaults: UserDefaults = .standard, icons: TVIconStore = .standard,
                resource: @escaping (String, String) -> String? = { Bundle.main.path(forResource: $0, ofType: $1) }) {
        self.adb = adb
        self.defaults = defaults
        self.icons = icons
        self.resource = resource
        self.consent = defaults.string(forKey: Self.consentKey).flatMap(Consent.init(rawValue:))
    }

    public func setConsent(_ yes: Bool, favorites: [String] = []) {
        consent = yes ? .yes : .no
        defaults.set(consent?.rawValue, forKey: Self.consentKey)
        if yes { Task { await connected(favorites: favorites) } }
    }

    /// The TV's own name for this app, read before; nil if not known.
    public func label(_ package: String) -> String? { package.isEmpty ? nil : icons.label(package) }
    public func iconURL(_ package: String) -> URL? { package.isEmpty ? nil : icons.iconURL(package) }

    /// ADB is connected (or the person just said yes): the agent, names and icons of the tiles,
    /// the TV's app list. Each TV is set up once per run.
    public func connected(favorites: [String]) async {
        guard consent == .yes, let cc = adb.connectedClient, !working else { return }
        let c = cc.client, ip = cc.ip
        if let list = listed[ip] { tvApps = list }
        let needAgent = !ensured.contains(ip)
        let needList = listed[ip] == nil
        let missing = icons.missing(favorites)
        guard needAgent || needList || !missing.isEmpty else { return }
        working = true
        defer { working = false }
        ensured.insert(ip)                     // one try per run: a refused install never loops
        let apk = resource(TVAgent.apkName, "apk")
        let dex = resource(TVIcons.dexName, "dex")
        let store = icons
        let link = linkFor(ip, c)
        let (why, apps, dim) = await Task.detached(priority: .utility) { () -> (String?, [String]?, Int?) in
            var why: String?
            if needAgent {
                let r = TVAgent.ensure(ip: ip, adb: c, apk: apk)
                if r != "ok" { why = r }
                link.close()                   // a new agent: open the link afresh
            }
            var apps: [String]?
            if let dex {
                if needList, let all = try? TVIcons.allApps(ip: ip, adb: c, dex: dex) {
                    store.save(all)
                    apps = all.map(\.package)
                }
                let still = store.missing(missing)
                if !still.isEmpty, let got = try? TVIcons.fetch(still, ip: ip, adb: c, dex: dex) { store.save(got) }
            }
            var dim: Int?
            if (link.alive || link.open()), link.hello?.has("dim") == true { dim = try? link.dim() }
            return (why, apps, dim)
        }.value
        if let apps {
            listed[ip] = apps
            if adb.ip == ip { tvApps = apps }
        }
        if let dim { dimLevel = dim }
        if needAgent { silentAt[ip] = nil }    // a fresh agent: try its link at once
        revision += 1
        if let why { onMessage?(TVHelperText.agentFailed(why)) }
    }

    /// The panel's TV changed.
    public func tvChanged(ip: String?) {
        tvApps = ip.flatMap { listed[$0] } ?? []
        dimLevel = 0
    }

    /// Opens an app through the agent. False when there is no agent link (the caller uses the
    /// remote instead); true when it opened or the agent said why not (shown).
    public func launch(_ package: String, name: String) async -> Bool {
        guard consent == .yes, TVIcons.isPackage(package), let cc = adb.connectedClient else { return false }
        let c = cc.client, ip = cc.ip
        if let at = silentAt[ip], Date().timeIntervalSince(at) < Self.silentRetry { return false }
        let link = linkFor(ip, c)
        let why = await Task.detached(priority: .userInitiated) { () -> String? in
            if !link.alive && !link.open() { return "silent" }
            guard link.hello?.has("launch") == true else { return "closed" }
            guard link.answering() else { return "silent" }      // frozen by the TV: the remote opens it now
            return link.launch(package: package)
        }.value
        switch why {
        case nil: silentAt[ip] = nil; return true
        case "missing"?: onMessage?(TVHelperText.notInstalled(name)); return true
        case "silent"?: silentAt[ip] = Date(); return false
        default: return false
        }
    }

    /// Dims the picture: 0 = off, up to 80 %.
    public func setDim(_ level: Int) async {
        guard let cc = adb.connectedClient else { onMessage?(TVHelperText.dimNeedsAgent); return }
        let c = cc.client, ip = cc.ip
        let link = linkFor(ip, c)
        let r = await Task.detached(priority: .userInitiated) { () -> Result<Int, TVAgentLink.Failure> in
            if !link.alive && !link.open() { return .failure(.closed) }
            guard link.hello?.has("dim") == true else { return .failure(.closed) }
            do { return .success(try link.dim(level)) }
            catch let f as TVAgentLink.Failure { return .failure(f) }
            catch { return .failure(.closed) }
        }.value
        switch r {
        case .success(let now): dimLevel = now
        case .failure(.agent("overlay")): onMessage?(TVHelperText.noOverlay)
        case .failure: onMessage?(TVHelperText.dimNeedsAgent)
        }
    }

    private func linkFor(_ ip: String, _ c: ADBClient) -> TVAgentLink {
        if let l = links[ip] { return l }
        let l = TVAgentLink(ip: ip, adb: c)
        links[ip] = l
        return l
    }
}

/// The helper's lines, in one place for L10n (wording of desktop fling_remote.py / fling_tvagent.py).
public enum TVHelperText {
    public static let dimNeedsAgent = "Dimming works through Fling Agent on the TV — ADB is needed."
    public static let noOverlay = "The TV didn't let Fling Agent draw over other apps."
    public static func notInstalled(_ name: String) -> String { name + " isn't installed on the TV." }
    public static func agentFailed(_ why: String) -> String { "Fling Agent didn't install: " + why }
}
