// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Foundation

/// Port: LG webOS, Roku, Philips (JointSpace) and Panasonic Viera TVs as ordinary TVs of the
/// panel (desktop fling_nettv.py, android NetTv / WebOs / Roku / PhilipsTv / Viera). AppState
/// routes keys, typing, apps, casting, power and the volume here when such a TV is selected.
///
/// An address where an Android TV remote answers (port 6466) is never taken: such a TV keeps
/// Flingport's normal remote even when it also speaks one of these protocols.
@MainActor
public final class NetTVHub {
    public enum State: Equatable, Sendable { case off, connecting, waiting, ready, denied, error }

    public private(set) var known: [NetTV]
    public private(set) var state: State = .off { didSet { if state != oldValue { onChange?() } } }
    /// The selected TV's volume as it last said (0–100, muted).
    public private(set) var volume: TVVolume?
    public var onChange: (() -> Void)?
    /// A status line for the panel (English; the panel translates), nil clears ours.
    public var onMessage: ((String?) -> Void)?

    private let defaults: UserDefaults
    private var current: NetTV?
    private lazy var webos: WebOSSession = makeWebOS()
    private var philipsRange: [String: (Int, Int)] = [:]
    private var appsOf: [String: [NetTVApp]]
    private var failedAt: [String: Date] = [:]
    private var offAt: [String: Date] = [:]
    private var liveText = ""
    /// Panasonic: the next play / pause press pauses (NetTVProto.vieraKey).
    private var vieraPauseNext = true
    /// The level the slider asked for last, and when. A drag asks many times: one request
    /// at a time goes out, the newest level last; the TV's own word about older ones is not
    /// shown meanwhile (the slider would jump back).
    private var wantedVolume: (ip: String, level: Int, at: Date)?
    private var volumeSending = false
    /// Counts the levels asked: a read of the TV's level that began before a newer one is old.
    private var volumeAsks = 0
    nonisolated static let volumeSettle: TimeInterval = 1.5

    /// Is what the TV says its level is shown, or is it an echo of an older request?
    nonisolated static func takesReportedVolume(_ reported: Int, wanted: Int?, askedAt: Date?, now: Date = Date()) -> Bool {
        guard let wanted, let askedAt, now.timeIntervalSince(askedAt) < volumeSettle else { return true }
        return reported == wanted
    }
    /// The play / pause press in flight (its number), nil when none.
    private var vieraTurn: Int?
    private var vieraTurns = 0
    static let knownKey = "netTVs", keysKey = "webosKeys", appsKey = "netTVApps"

    public init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        known = (defaults.data(forKey: Self.knownKey)).flatMap { try? JSONDecoder().decode([NetTV].self, from: $0) } ?? []
        appsOf = (defaults.data(forKey: Self.appsKey)).flatMap { try? JSONDecoder().decode([String: [NetTVApp]].self, from: $0) } ?? [:]
    }

    private func makeWebOS() -> WebOSSession {
        let d = defaults
        // The key is kept under the TV's id and its address, and found under either: a TV added
        // by IP has no id yet, and the router may give it a new address — either way it must
        // not ask "Allow?" again.
        let s = WebOSSession(keys: { [weak self] id in
                                 let all = (d.dictionary(forKey: Self.keysKey) as? [String: String]) ?? [:]
                                 if let tv = self?.current, tv.kind == .webos, let k = NetTVProto.webosKey(all, for: tv) { return k }
                                 return all[id]
                             },
                             saveKey: { [weak self] id, key in
                                 var all = (d.dictionary(forKey: Self.keysKey) as? [String: String]) ?? [:]
                                 all[id] = key
                                 if let tv = self?.current, tv.kind == .webos { all = NetTVProto.webosKeys(all, adding: key, for: tv) }
                                 d.set(all, forKey: Self.keysKey)
                             })
        s.onState = { [weak self] st in self?.webosState(st) }
        s.onVolume = { [weak self] v, mute in
            guard let self else { return }
            let mine = self.wantedVolume.flatMap { $0.ip == self.current?.ip ? $0 : nil }
            let level = Self.takesReportedVolume(v, wanted: mine?.level, askedAt: mine?.at) ? v : (self.volume?.level ?? v)
            self.volume = TVVolume(level: level, max: 100, muted: mute)
            self.onChange?()
        }
        s.onApps = { [weak self] list in
            guard let self, let ip = self.current?.ip else { return }
            self.saveApps(ip, list)
        }
        s.onInfo = { [weak self] macs, model in
            guard let self, var tv = self.current else { return }
            if let m = macs.first { tv.mac = m }
            if macs.count > 1 { tv.mac2 = macs[1] }
            if tv.model.isEmpty || tv.model == "LG", !model.isEmpty { tv.model = "LG \(model)" }
            self.remember([tv])                          // (the key goes under a learned id there)
        }
        return s
    }

    // MARK: - the list

    public func tv(ip: String) -> NetTV? { known.first { $0.ip == ip } }
    public var ready: Bool { state == .ready }
    public var selected: NetTV? { current }

    func remember(_ tvs: [NetTV]) {
        for tv in tvs {
            let old = known.first { $0.ip == tv.ip || (!tv.uuid.isEmpty && $0.uuid == tv.uuid) }
            known.removeAll { $0.ip == tv.ip || (!tv.uuid.isEmpty && $0.uuid == tv.uuid) }
            known.append(old.map { $0.merged(with: tv) } ?? tv)
            if current?.ip == tv.ip { current = known.last }
        }
        if let data = try? JSONEncoder().encode(known) { defaults.set(data, forKey: Self.knownKey) }
        fillWebOSKeys(tvs)
    }

    /// An LG's key goes under an id learned since (a search found the id of a TV added by IP):
    /// at once, not at the next connection — its address may have changed by then.
    private func fillWebOSKeys(_ tvs: [NetTV]) {
        let all = (defaults.dictionary(forKey: Self.keysKey) as? [String: String]) ?? [:]
        var next = all
        for tv in tvs where tv.kind == .webos {
            guard let now = known.first(where: { $0.ip == tv.ip }) else { continue }
            next = NetTVProto.webosKeys(next, fillingFor: now)
        }
        if next != all { defaults.set(next, forKey: Self.keysKey) }
    }

    public func forget(ip: String) {
        if current?.ip == ip { select(ip: nil) }
        known.removeAll { $0.ip == ip }
        if let data = try? JSONEncoder().encode(known) { defaults.set(data, forKey: Self.knownKey) }
    }

    /// The TV's own apps as it listed them last (LG, Roku); empty for the others.
    public func apps(ip: String) -> [NetTVApp] { appsOf[ip] ?? [] }

    private func saveApps(_ ip: String, _ list: [NetTVApp]) {
        appsOf[ip] = list
        if let data = try? JSONEncoder().encode(appsOf) { defaults.set(data, forKey: Self.appsKey) }
        onChange?()
    }

    // MARK: - finding TVs

    /// Network TVs on the Wi-Fi plus the ones seen before (offline ones stay listed).
    public func scan() async -> [NetTV] {
        let targets = Array(Set(NetTVKind.allCases.flatMap(\.searchTargets)))
        let answers = await Task.detached(priority: .userInitiated) { NetTVNet.ssdp(targets: targets, timeout: 3) }.value
        var byIP: [String: [String]] = [:]
        for a in answers { byIP[a.ip, default: []].append(a.text) }
        var found: [NetTV] = []
        await withTaskGroup(of: NetTV?.self) { group in
            for (ip, texts) in byIP where !Self.isSamsungAnswer(texts) {
                group.addTask { await Self.identify(ip: ip, ssdp: texts) }
            }
            for await tv in group { if let tv { found.append(tv) } }
        }
        remember(found)
        let ips = Set(found.map(\.ip))
        return found + known.filter { !ips.contains($0.ip) }
    }

    /// Add by IP: is one of these TVs answering there?
    public func add(ip: String) async -> NetTV? {
        let texts = await Task.detached { NetTVNet.ssdp(targets: [NetTVProto.webosST, NetTVProto.rendererST], timeout: 1.2, only: ip) }
            .value.map(\.text)
        guard let tv = await Self.identify(ip: ip, ssdp: texts) else { return nil }
        remember([tv])
        return tv
    }

    nonisolated static func isSamsungAnswer(_ texts: [String]) -> Bool {
        texts.contains { $0.lowercased().contains("samsung") }
    }

    /// What kind of network TV answers at `ip`, nil when none (or an Android TV).
    nonisolated static func identify(ip: String, ssdp: [String]) async -> NetTV? {
        if await NetTVNet.answers(ip, ports: [6466], timeout: 0.6) { return nil }   // Android TV: the normal remote
        let joined = ssdp.joined(separator: "\n")
        // LG: the SSDP answer or the UPnP description says so, and the SSAP port answers
        if await NetTVNet.answers(ip, ports: NetTVKind.webos.ports) {
            for text in ssdp {
                guard let loc = NetTVProto.header(text, "LOCATION"), let u = URL(string: loc), u.scheme == "http",
                      let x = try? await NetTVNet.text("GET", "http://\(ip):\(u.port ?? 80)\(u.path)", timeout: 2.5),
                      let d = NetTVProto.webosDescribe(x, saidWebOS: NetTVProto.saysWebOS(text)) else { continue }
                var tv = NetTV(kind: .webos, ip: ip, name: d.0, model: d.1.isEmpty ? "LG" : "LG \(d.1)")
                tv.uuid = d.2
                return tv
            }
            if NetTVProto.saysWebOS(joined) { return NetTV(kind: .webos, ip: ip, name: "LG webOS TV", model: "LG") }
        }
        if await NetTVNet.answers(ip, ports: NetTVKind.roku.ports),
           let x = try? await NetTVNet.text("GET", "http://\(ip):8060/query/device-info", timeout: 2.5),
           let i = NetTVProto.rokuInfo(x) {
            var tv = NetTV(kind: .roku, ip: ip, name: i.name, model: "Roku \(i.model)".trimmingCharacters(in: .whitespaces))
            tv.mac = NetTVProto.mac(i.mac) ?? ""
            return tv
        }
        if await NetTVNet.answers(ip, ports: NetTVKind.philips.ports) {
            for path in ["system", "1/system"] {
                guard let x = try? await NetTVNet.text("GET", "http://\(ip):1925/\(path)", timeout: 2.5),
                      let s = NetTVProto.philipsSystem(x) else { continue }
                var tv = NetTV(kind: .philips, ip: ip, name: s.0, model: "Philips \(s.1)".trimmingCharacters(in: .whitespaces))
                tv.api = s.2
                if let n = try? await NetTVNet.text("GET", "http://\(ip):1925/\(s.2)/network/devices", timeout: 2.5) {
                    let macs = NetTVProto.philipsMACs(n)
                    tv.mac = macs.first ?? ""
                    tv.mac2 = macs.count > 1 ? macs[1] : ""
                }
                return tv
            }
        }
        if await NetTVNet.answers(ip, ports: NetTVKind.viera.ports),
           let x = try? await NetTVNet.text("GET", "http://\(ip):55000\(NetTVProto.vieraDesc)", timeout: 2.5),
           let v = NetTVProto.vieraInfo(x) {
            return NetTV(kind: .viera, ip: ip, name: v.0, model: "Panasonic \(v.1)".trimmingCharacters(in: .whitespaces))
        }
        return nil
    }

    // MARK: - selection and state

    public func select(ip: String?) {
        guard let ip, let tv = tv(ip: ip) else {
            webos.close()
            current = nil
            volume = nil
            state = .off
            return
        }
        if current?.ip == ip, state == .ready || state == .waiting { return }
        current = tv
        volume = nil
        wantedVolume = nil
        liveText = ""
        vieraPauseNext = true
        vieraTurn = nil
        connect()
    }

    /// Connect (again): an LG asks on its screen the first time; the others just answer.
    public func connect() {
        guard let tv = current else { return }
        switch tv.kind {
        case .webos:
            webos.connect(host: tv.ip, keyID: tv.uuid.isEmpty ? tv.ip : tv.uuid)
        default:
            state = .connecting
            Task { [weak self] in
                guard let again = await Self.identify(ip: tv.ip, ssdp: []), let self, self.current?.ip == tv.ip else {
                    self?.down(tv.ip); return
                }
                self.remember([again])
                self.state = .ready
                self.onMessage?(nil)
                await self.opened(again)
            }
        }
    }

    private func webosState(_ st: WebOSSession.State) {
        switch st {
        case .off: state = .off
        case .connecting: state = .connecting
        case .waiting: state = .waiting; onMessage?(NetTVText.pressAllow)
        case .ready: state = .ready; onMessage?(nil)
        case .denied: state = .denied; onMessage?(NetTVText.denied)
        case .error: state = .error; volume = nil; onMessage?(NetTVText.noAnswer)
        }
    }

    private func down(_ ip: String) {
        failedAt[ip] = Date()
        guard current?.ip == ip else { return }
        volume = nil
        state = .error
        onMessage?(NetTVText.noAnswer)
    }

    /// After the TV answered: what the remote shows (volume, apps).
    private func opened(_ tv: NetTV) async {
        switch tv.kind {
        case .roku:
            if let x = try? await NetTVNet.text("GET", "http://\(tv.ip):8060/query/apps", timeout: 4) {
                let list = NetTVProto.rokuApps(x)
                if !list.isEmpty { saveApps(tv.ip, list) }
            }
        case .philips, .viera: await readVolume(tv)
        case .webos: break
        }
    }

    public var statusLine: String {
        guard let tv = current else { return "" }
        switch state {
        case .ready: return tv.kind.label
        case .waiting: return NetTVText.pressAllow
        case .connecting: return "Connecting to the TV…"
        case .denied: return "\(tv.kind.maker) · not allowed on the TV"
        case .off, .error: return "\(tv.kind.maker) · the TV doesn't answer"
        }
    }

    // MARK: - requests (Roku, Philips, Viera)

    private func base(_ tv: NetTV) -> String {
        switch tv.kind {
        case .roku: return "http://\(tv.ip):8060"
        case .philips: return "http://\(tv.ip):1925/\(tv.api)/"
        case .viera: return "http://\(tv.ip):55000"
        case .webos: return ""
        }
    }

    /// One command; no answer makes the remote "not answering" (keys in the next 3 s don't each wait).
    @discardableResult
    private func send(_ tv: NetTV, _ work: @escaping () async throws -> Void) -> Bool {
        if let f = failedAt[tv.ip], Date().timeIntervalSince(f) < 3 { return false }
        Task { [weak self] in
            do {
                try await work()
                guard let self, self.current?.ip == tv.ip else { return }
                self.failedAt[tv.ip] = nil
                if self.state != .ready { self.state = .ready; self.onMessage?(nil) }
            } catch is NetTVNet.Refused {
                self?.onMessage?(NetTVText.refused)
            } catch {
                self?.down(tv.ip)
            }
        }
        return true
    }

    private func post(_ tv: NetTV, _ path: String) async throws { _ = try await NetTVNet.http("POST", base(tv) + path, body: "") }

    private func philipsKey(_ tv: NetTV, _ key: String) async throws {
        _ = try await NetTVNet.http("POST", base(tv) + "input/key", body: NetTVProto.philipsKeyBody(key), type: "application/json")
    }

    @discardableResult
    private func viera(_ tv: NetTV, _ path: String, _ call: (String, String)) async throws -> String {
        try await NetTVNet.text("POST", base(tv) + path, body: call.1, type: "text/xml; charset=\"utf-8\"",
                                headers: ["SOAPACTION": call.0])
    }

    private func readVolume(_ tv: NetTV) async {
        let asks = volumeAsks
        switch tv.kind {
        case .philips:
            guard let x = try? await NetTVNet.text("GET", base(tv) + "audio/volume", timeout: 2.5),
                  let v = NetTVProto.philipsVolume(x) else { return }
            philipsRange[tv.ip] = (v.min, v.max)
            // not over a level the slider has asked for since
            if current?.ip == tv.ip, wantedVolume == nil, asks == volumeAsks { volume = TVVolume(level: v.level, max: 100, muted: v.muted); onChange?() }
        case .viera:
            guard let x = try? await viera(tv, NetTVProto.vieraDMRPath, NetTVProto.getVolume()),
                  let v = NetTVProto.volumeOf(x) else { return }
            if current?.ip == tv.ip, wantedVolume == nil, asks == volumeAsks { volume = TVVolume(level: v, max: 100, muted: false); onChange?() }
        default: break
        }
    }

    // MARK: - keys, text, apps

    public func key(_ code: Int32) {
        guard let tv = current else { return }
        if code == ATVKeyCode.power || code == 224 { power(tv); return }
        let isVolume = code == ATVKeyCode.volumeUp || code == ATVKeyCode.volumeDown || code == 164
        switch tv.kind {
        case .webos:
            if code == 66 { webos.call(NetTVProto.uriEnter); return }                     // the keyboard's Enter
            if code == 67 { webos.call(NetTVProto.uriDelete, ["count": 1]); return }      // Delete
            let b: String?
            if code == 85 { b = webos.pauseNext ? "PAUSE" : "PLAY"; webos.pauseNext.toggle() }
            else { b = NetTVProto.webosButton(for: code) }
            guard let b else { return }
            if webos.host != tv.ip || state == .off || state == .error { connect() }
            webos.button(b)
        case .roku:
            guard let k = NetTVProto.rokuKey(code) else { return }
            send(tv) { try await self.post(tv, NetTVProto.rokuKeyPath(k)) }
        case .philips:
            guard let k = NetTVProto.philipsKey(code) else { return }
            send(tv) { try await self.philipsKey(tv, k); if isVolume { await self.readVolume(tv) } }
        case .viera:
            let turn = code == 85
            // one play / pause at a time: a second press before the TV took the first would
            // send the same key again
            if turn, vieraTurn != nil { return }
            guard let k = NetTVProto.vieraKey(code, pauseNext: vieraPauseNext) else { return }
            let pausing = vieraPauseNext
            vieraTurns += 1
            let mine = vieraTurns
            let started = send(tv) {
                // only the press that holds the turn gives it back, and only a press the TV
                // took flips play / pause (another TV may have been chosen meanwhile)
                defer { if turn, self.vieraTurn == mine { self.vieraTurn = nil } }
                try await self.viera(tv, NetTVProto.vieraNRCPath, NetTVProto.vieraSendKey(k))
                if turn, self.vieraTurn == mine { self.vieraPauseNext = !pausing }
                if isVolume { await self.readVolume(tv) }
            }
            if turn, started { vieraTurn = mine }
        }
    }

    public func text(_ s: String) {
        guard let tv = current, !s.isEmpty else { return }
        switch tv.kind {
        case .webos: webos.call(NetTVProto.uriText, ["text": s, "replace": 0])
        case .roku: send(tv) { for ch in s { try await self.post(tv, NetTVProto.rokuLit(ch)) } }
        case .philips, .viera: onMessage?(NetTVText.noText)
        }
    }

    /// An app from the panel's grid: by its link (YouTube, Netflix…), else by its name in the TV's own list.
    public func launch(_ app: TVApp) {
        guard let tv = current else { return }
        let list = apps(ip: tv.ip)
        let byName = list.first { $0.name.lowercased() == app.name.lowercased() }
            ?? list.first { $0.name.lowercased().contains(app.name.lowercased()) }
        switch tv.kind {
        case .webos:
            guard let r = byName.map({ (NetTVProto.uriLaunch, ["id": $0.id] as [String: Any]) })
                    ?? NetTVProto.webosLaunch(app.link, apps: list) ?? NetTVProto.webosLaunch(app.name, apps: list)
            else { onMessage?(NetTVText.noApp); return }
            webos.pauseNext = true
            if webos.host != tv.ip || state == .off || state == .error { connect() }
            webos.call(r.0, r.1)
        case .roku:
            guard let path = byName.map({ "/launch/\($0.id)" }) ?? NetTVProto.rokuLaunch(app.link, apps: list)
            else { onMessage?(NetTVText.noApp); return }
            send(tv) { try await self.post(tv, path) }
        case .philips, .viera:
            onMessage?(NetTVText.noApps)
        }
    }

    /// The TV's own app by its id (the tiles of `apps(ip:)`).
    public func launch(appID: String) {
        guard let tv = current else { return }
        switch tv.kind {
        case .webos: webos.call(NetTVProto.uriLaunch, ["id": appID])
        case .roku: send(tv) { try await self.post(tv, "/launch/\(appID)") }
        default: break
        }
    }

    // MARK: - power and volume

    private func power(_ tv: NetTV) {
        switch tv.kind {
        case .webos:
            if state == .ready, webos.host == tv.ip { webos.call(NetTVProto.uriOff) }
            else { powerOn(); connect() }
        case .roku:
            send(tv) {
                do { try await self.post(tv, NetTVProto.rokuKeyPath("Power")) }
                catch let e as NetTVNet.Refused { throw e }
                catch { NetTVNet.wake(tv); throw error }
            }
        case .philips:
            send(tv) {
                do { try await self.philipsKey(tv, "Standby") }
                catch let e as NetTVNet.Refused { throw e }
                catch { NetTVNet.wake(tv); throw error }
            }
        case .viera:
            send(tv) { try await self.viera(tv, NetTVProto.vieraNRCPath, NetTVProto.vieraSendKey("NRC_POWER-ONOFF")) }
        }
    }

    /// Wake-on-LAN (the TV's own setting for it must be on); Viera can't be turned on over the network.
    public func powerOn() {
        guard let tv = current else { return }
        if tv.kind == .viera { onMessage?(NetTVText.noWake); return }
        let sent = NetTVNet.wake(tv)
        if tv.kind == .roku { send(tv) { try await self.post(tv, NetTVProto.rokuKeyPath("PowerOn")) } }
        if !sent { onMessage?(NetTVText.noMAC); return }
        onMessage?("Turning the TV on…")
        Task { [weak self] in
            for _ in 0..<10 {
                try? await Task.sleep(for: .milliseconds(1500))
                guard let self, self.current?.ip == tv.ip else { return }
                if self.state == .ready { self.onMessage?(nil); return }
                if await NetTVNet.answers(tv.ip, ports: tv.kind.ports) { self.onMessage?(nil); self.connect(); return }
            }
        }
    }

    /// Off only (the sleep timer): power is a toggle on most of these TVs, so a second "off"
    /// within 15 s isn't sent.
    public func powerOff() {
        guard let tv = current else { return }
        if let at = offAt[tv.ip], Date().timeIntervalSince(at) < 15 { return }
        offAt[tv.ip] = Date()
        switch tv.kind {
        case .webos: webos.call(NetTVProto.uriOff)
        case .roku: send(tv) { try await self.post(tv, NetTVProto.rokuKeyPath("PowerOff")) }
        case .philips:
            send(tv) {
                if let st = try? await NetTVNet.text("GET", self.base(tv) + "powerstate", timeout: 2.5),
                   st.lowercased().contains("standby") { return }
                try await self.philipsKey(tv, "Standby")
            }
        case .viera: power(tv)
        }
    }

    /// The TV's volume as a level 0–100 (Roku has only the keys).
    public func setVolume(_ level: Int) {
        guard let tv = current else { return }
        let v = max(0, min(100, level))
        if let old = volume { volume = TVVolume(level: v, max: 100, muted: old.muted) }
        volumeAsks += 1
        switch tv.kind {
        case .webos:
            wantedVolume = (tv.ip, v, Date())
            webos.call(NetTVProto.uriSetVolume, ["volume": v])      // one socket: they arrive in order
        case .philips, .viera:
            wantedVolume = (tv.ip, v, Date())
            sendVolume(tv)
        case .roku: break
        }
    }

    /// Philips / Panasonic: each level is its own HTTP request, and requests sent together
    /// arrive in any order — the TV could end on an older one. One at a time, the newest last,
    /// then the TV is asked what it has.
    private func sendVolume(_ tv: NetTV) {
        guard !volumeSending else { return }
        // the TV has just not answered: nothing is sent, so nothing is waited for either
        if let f = failedAt[tv.ip], Date().timeIntervalSince(f) < 3 { wantedVolume = nil; return }
        volumeSending = true
        Task { [weak self] in
            var sent: Int?
            var failure: Error?
            while let self, let w = self.wantedVolume, w.ip == tv.ip, self.current?.ip == tv.ip, w.level != sent {
                sent = w.level
                do {
                    if tv.kind == .philips {
                        let r = self.philipsRange[tv.ip] ?? (0, 60)
                        _ = try await NetTVNet.http("POST", self.base(tv) + "audio/volume",
                                                    body: NetTVProto.philipsVolumeBody(w.level, min: r.0, max: r.1),
                                                    type: "application/json")
                    } else {
                        try await self.viera(tv, NetTVProto.vieraDMRPath, NetTVProto.setVolume(w.level))
                    }
                } catch {
                    failure = error
                    break
                }
            }
            guard let self else { return }
            self.volumeSending = false
            // another TV was chosen meanwhile and its slider moved: its level goes now
            if let now = self.current, now.ip != tv.ip, now.kind == .philips || now.kind == .viera,
               self.wantedVolume?.ip == now.ip {
                self.sendVolume(now)
            }
            if failure is NetTVNet.Refused {
                if self.wantedVolume?.ip == tv.ip { self.wantedVolume = nil }
                self.onMessage?(NetTVText.refused)
            } else if failure != nil {
                if self.wantedVolume?.ip == tv.ip { self.wantedVolume = nil }
                self.down(tv.ip)
            } else if self.current?.ip == tv.ip {
                self.failedAt[tv.ip] = nil
                if self.state != .ready { self.state = .ready; self.onMessage?(nil) }
                // a level asked while the last request was on its way: it goes now
                if let w = self.wantedVolume, w.ip == tv.ip, w.level != sent { self.sendVolume(tv); return }
                self.wantedVolume = nil
                await self.readVolume(tv)                       // what the TV really has
            }
        }
    }

    // MARK: - casting

    /// A link to the TV: files and streams in the TV's own player, YouTube in its app, other
    /// pages in its browser (LG). Returns an error line, nil on success.
    public func cast(_ url: String, kind: CastKind) async -> String? {
        guard let tv = current else { return "No device selected" }
        let title = URL(string: url)?.lastPathComponent ?? url
        let mime = SamsungDLNA.mime(for: url)
        do {
            switch (tv.kind, kind) {
            case (_, .notCastable(let reason)):
                return reason
            case (.webos, .directMedia):
                webos.pauseNext = true
                webos.call(NetTVProto.uriMedia, NetTVProto.webosMedia(url: url, title: title, mime: mime))
            case (.webos, _):
                guard let r = NetTVProto.webosLaunch(url, apps: apps(ip: tv.ip)) else { return NetTVText.noLinks }
                webos.call(r.0, r.1)
            case (.roku, .directMedia):
                try await post(tv, NetTVProto.rokuPlay(url: url, title: title, mime: mime))
            case (.roku, _):
                guard let path = NetTVProto.rokuLaunch(url, apps: apps(ip: tv.ip)) else { return NetTVText.noLinks }
                try await post(tv, path)
            case (.viera, .directMedia):
                try await viera(tv, NetTVProto.vieraDMRPath, NetTVProto.avSetURI(url: url, title: title, mime: mime))
                try await viera(tv, NetTVProto.vieraDMRPath, NetTVProto.avPlay())
                if current?.ip == tv.ip { vieraPauseNext = true }      // not another TV chosen meanwhile
            case (.viera, _), (.philips, _):
                return NetTVText.noLinks
            }
        } catch is NetTVNet.Refused {
            return NetTVText.refused
        } catch {
            return NetTVText.noAnswer
        }
        return nil
    }

    /// "Toggle" / "Stop": the remote's play / stop keys.
    public func transport(_ action: String) { key(action == "Stop" ? 86 : 85) }
}

/// The hub's lines, in one place for L10n.
public enum NetTVText {
    public static let pressAllow = "Confirm on the TV screen"
    public static let denied = "The TV refused the connection."
    public static let noAnswer = "The TV doesn't answer — it's off or on another network."
    public static let refused = "The TV refused the command."
    public static let noText = "This TV doesn't take text over the network."
    public static let noApp = "This app isn't on the TV."
    public static let noApps = "This TV has no app list over the network — open the app with its remote."
    public static let noLinks = "This TV doesn't open links."
    public static let noWake = "This TV can't be turned on over the network."
    public static let noMAC = "Flingport doesn't know the TV's MAC address yet — turn the TV on once with its remote so Flingport can remember it."
    public static let notAnIP = "That doesn't look like an IP address (e.g. 192.168.1.50)."
    /// "Add TV by IP…" found nothing it can drive at this address.
    public static func nothingAt(_ ip: String) -> String {
        "No Samsung, LG, Roku, Philips or Panasonic answers at " + ip + ". Google TV and Chromecast are found on the network by themselves."
    }
}
