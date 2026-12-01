import Foundation
import Combine

/// Android TV pairing progress, driven by AppState and rendered by the panel.
public enum TVPairing: Equatable {
    case idle
    /// `startPairing` in flight — the TV shows its PIN when this completes.
    case starting
    case waitingForPIN
    case verifying
    case failed(String)
}

@MainActor
public final class AppState: ObservableObject {

    @Published public private(set) var panel: PanelState
    @Published public private(set) var status: CastStatus = .empty
    @Published public var tab: TabRef?
    @Published public var devices: [DeviceInfo] = []
    @Published public var selectedDevice: DeviceInfo?
    @Published public var volume: Int = 50
    /// True while a `catt cast` subprocess is loading media onto the TV.
    @Published public private(set) var castInFlight = false
    @Published public var lastError: String?
    /// Browsers present on this Mac, running or not. Drives picker visibility.
    @Published public var installedBrowsers: [Browser] = Browser.installed
    /// Which browser the panel is currently reading from.
    @Published public var activeBrowser: Browser?
    /// True when the selected device has completed Android TV Remote pairing.
    @Published public internal(set) var tvPaired = false
    @Published public private(set) var tvPairing: TVPairing = .idle
    /// Set by the app (ADBGlue): types over ADB through Flingport's keyboard on the TV; false when
    /// ADB isn't connected. Used while the network remote isn't paired.
    public var adbTypeText: ((String) async -> Bool)?
    /// nil until a remote session has reported power state.
    @Published public internal(set) var tvIsOn: Bool?
    /// Foreground app package the TV last reported, nil when unknown.
    @Published public private(set) var tvCurrentApp: String?
    /// Port: the TV's own volume as it reports it; nil when it doesn't
    /// (sound through a soundbar / receiver, some makers).
    @Published public internal(set) var tvVolume: TVVolume?
    /// Port: where the slider asked the TV volume to go while the walk runs.
    @Published public private(set) var tvVolumeTarget: Int?
    private var tvVolumeTask: Task<Void, Never>?
    private var fixedVolume = FixedVolume()
    /// Port: the arrow held with the mouse (`holdTVKey`); the same timing as on the PC.
    static let keyHoldDelay = 350, keyHoldRepeat = 110
    private var keyHold: Task<Void, Never>?
    private var keyRelease: Task<Void, Never>?
    private var keyDown: Int32?
    /// True while the Mac microphone is streaming to the TV's voice search.
    @Published public private(set) var tvVoiceActive = false
    /// Port: which known TVs answer right now (ip → online); absent = not checked yet.
    @Published public private(set) var tvOnline: [String: Bool] = [:]
    /// Port: another known TV that answers while the chosen one is offline.
    @Published public private(set) var suggestedDevice: DeviceInfo?
    private var switchAdvisor = SwitchAdvisor()
    private var lastOnlineCheck: Date?
    /// Port: the ADB port that last worked for a TV; the online check knocks on it too.
    var adbPorts: ADBPortStore = UserDefaultsADBPortStore()
    private var checkingOnline = false
    /// Port: the TV search succeeded once this run; until then it is retried.
    private var scanned = false
    private var lastScanTry: Date?
    private let deviceMemory = DeviceMemory.standard
    /// What the current tab's page is actually playing, from the in-page probe.
    @Published public private(set) var tabMedia: TabMedia?
    /// Browser whose "Allow JavaScript from Apple Events" toggle is off.
    @Published public private(set) var probeHint: Browser?

    private let catt: CattClient?
    private let browsers: BrowserReader
    private let prober: TabProber?
    let atv: AndroidTVRemote?
    /// Port: Smart View for Samsung TVs (Samsung/), nil until `enableSamsung()`.
    public internal(set) var samsung: SamsungHub?
    /// Port: LG / Roku / Philips / Panasonic over their own network remotes (NetTV/), nil until `enableNetTV()`.
    public internal(set) var netTV: NetTVHub?
    private var atvEvents: Task<Void, Never>?
    private var voiceCapture: VoiceCapture?
    private var voiceFeed: AsyncStream<Data>.Continuation?
    private var voiceSendTask: Task<Void, Never>?
    private var lastUsedBrowser: Browser?
    private var refreshing = false
    /// Bumped by explicit user choices (device/browser switch); an in-flight
    /// refresh that started before the bump discards its results.
    private var interactionGeneration = 0
    private var volumeTask: Task<Void, Never>?
    /// Port: when the slider last asked for a level (see `apply`).
    private var volumeAskedAt: Date?
    /// Port: how long a level asked from the slider stands against what the device reports.
    public static let volumeSettle: TimeInterval = 3

    /// Port: does a reported level replace the one on the slider?
    static func takesReportedVolume(_ reported: Int, shown: Int, askedAt: Date?, now: Date = Date()) -> Bool {
        guard let askedAt, now.timeIntervalSince(askedAt) < volumeSettle else { return true }
        return reported == shown
    }

    /// How long the volume slider settles before a command is sent. Dragging
    /// emits an event per pixel, and each one would spawn a `catt` subprocess.
    public static let volumeDebounce = Duration.milliseconds(180)

    /// Seek step in seconds; UI labels derive from it so they can't drift.
    public static let seekStep = 30

    public init(catt: CattClient?, browsers: BrowserReader, atv: AndroidTVRemote? = nil,
                prober: TabProber? = nil) {
        self.catt = catt
        self.browsers = browsers
        self.atv = atv
        self.prober = prober
        self.panel = catt == nil ? .setupNeeded : .idleNotCastable(reason: "No page open")
        // Port: the TV chosen before a restart (an update) is still the one in use.
        if let saved = deviceMemory?.load() {
            devices = DeviceMemory.merge(found: nil, known: saved.known, selected: saved.selected).devices
            selectedDevice = saved.selected ?? saved.known.first
        }
        // Port: TVs added over Tailscale are on the list before (and without) a scan
        devices = TailnetTVStore.shared.merged(into: devices)
        if selectedDevice != nil { refreshTVPaired() }
    }

    // MARK: - derived labels

    public var elapsedLabel: String { Self.clock(status.elapsed) }
    public var remainingLabel: String {
        guard let r = status.remaining else { return "" }
        return "−" + Self.clock(r)
    }
    public var progress: Double {
        guard let e = status.elapsed, let d = status.duration, d > 0 else { return 0 }
        return min(1, e / d)
    }

    private static func clock(_ t: TimeInterval?) -> String {
        guard let t, t.isFinite, t >= 0 else { return "0:00" }
        let total = Int(t.rounded())
        let h = total / 3600, m = (total % 3600) / 60, s = total % 60
        return h > 0 ? String(format: "%d:%02d:%02d", h, m, s)
                     : String(format: "%d:%02d", m, s)
    }

    // MARK: - state transitions

    /// Setter for previews and tests. In production these values arrive only
    /// from pairing and the remote session's event stream.
    public func applyTVRemote(paired: Bool, isOn: Bool?, currentApp: String?) {
        tvPaired = paired
        tvIsOn = isOn
        tvCurrentApp = currentApp
    }

    /// Pure transition, separated from I/O so it can be tested directly.
    public func apply(tab: TabRef?, status: CastStatus) {
        self.tab = tab
        self.status = status
        // Port: a status read before the TV took the level just asked for would put the
        // slider back for a moment; what was asked stays for `volumeSettle`.
        if let v = status.volume, Self.takesReportedVolume(v, shown: volume, askedAt: volumeAskedAt) { self.volume = v }

        guard catt != nil else { panel = .setupNeeded; return }

        // hasMedia, not isPlaying — a paused video is still casting.
        if status.hasMedia {
            panel = .casting
        } else if let tab, CastPlanner.plan(tab: tab, media: tabMedia).kind.isCastable {
            // Planner, not tab.kind: the in-page probe can make a "not a video
            // page" castable by finding its actual stream.
            panel = .idleCastable
        } else if case .notCastable(let reason)? = tab?.kind {
            panel = .idleNotCastable(reason: reason)
        } else {
            panel = .idleNotCastable(reason: "No page open")
        }
    }

    // MARK: - refresh

    /// Every call here is blocking subprocess I/O, so it runs off the main
    /// actor. Two phases: the browser/tab/status read applies as soon as it
    /// lands, and the ~10s first-run device scan lands separately — the panel
    /// must never wait on discovery to show the current tab.
    public func refresh() async {
        guard let catt, !refreshing else { return }
        refreshing = true
        defer { refreshing = false }
        let gen = interactionGeneration

        let browsers = self.browsers
        let prober = self.prober
        let lastUsed = self.lastUsedBrowser
        // catt takes an IP directly and skips mDNS discovery; targeting by
        // name re-resolves every call and intermittently misses.
        // Port: not a tailnet TV whose Cast port is closed — catt would wait out its timeout.
        // Port: a Samsung TV has no Cast status to read (catt would only time out).
        let knownDevice = isSamsungSelected || isNetTVSelected ? nil : self.castTarget
        // Port: known TVs (from the last run) and saved tailnet TVs don't skip the search of
        // home TVs; a failed one is retried.
        let needsScan = !scanned && (!devices.contains { !$0.isTailnet }
                                     || lastScanTry.map { Date().timeIntervalSince($0) > 30 } ?? true)

        let fast = await Task.detached(priority: .userInitiated) { () -> RefreshResult in
            let running = Browser.allCases.filter { browsers.isRunning($0) }
            let choice = BrowserResolver.resolve(running: running,
                                                 frontmostApp: browsers.frontmostApp(),
                                                 lastUsed: lastUsed)
            // With no frontmost signal, a guess beats a blank panel; the
            // source picker corrects a wrong guess in one click.
            var newTab: TabRef?
            switch choice {
            case .single(let browser):
                newTab = try? browsers.readTab(browser)
            case .ambiguous(let candidates):
                if let browser = lastUsed ?? candidates.first {
                    newTab = try? browsers.readTab(browser)
                }
            case .none:
                break
            }
            let (media, hint) = Self.probe(newTab, with: prober)
            let status = knownDevice.flatMap { try? catt.status(device: $0) } ?? .empty
            return RefreshResult(tab: newTab, status: status, media: media, probeHint: hint)
        }.value

        // A device or browser the user switched mid-read owns the panel now.
        guard gen == interactionGeneration else { return }
        if let browser = fast.tab?.browser { activeBrowser = browser }
        tabMedia = fast.media
        probeHint = fast.probeHint
        apply(tab: fast.tab, status: fast.status)
        Task { await self.checkOnline() }

        guard needsScan else { return }
        lastScanTry = Date()
        async let samsungFound = samsungScan()          // port: Samsung TVs over SSDP, in parallel
        async let netFound = netTVScan()                // port: LG / Roku / Philips / Panasonic
        let castFound = await Task.detached(priority: .userInitiated) { try? catt.scan() }.value
        let samsungList = await samsungFound
        let netList = await netFound
        // nil = the search failed (keeps the known TVs, see below)
        let found: [DeviceInfo]? = (castFound == nil && samsungList.isEmpty && netList.isEmpty)
            ? nil : mergeNetTVs(mergeDevices(cast: castFound ?? [], samsung: samsungList), net: netList)
        guard gen == interactionGeneration else { return }
        // Port: a failed search keeps the known TVs; a chosen TV that didn't answer stays
        // chosen; away from home (nothing found, nothing chosen) a saved TV — e.g. on the
        // tailnet — is picked.
        if let found, !found.isEmpty { scanned = true }
        let merged = DeviceMemory.merge(found: found, known: devices, selected: selectedDevice)
        devices = TailnetTVStore.shared.merged(into: merged.devices)
        guard !devices.isEmpty else { return }
        let before = selectedDevice?.ip
        selectedDevice = merged.selected ?? devices.first
        if selectedDevice?.ip != before { samsungSelectionChanged(); netTVSelectionChanged() }
        deviceMemory?.save(selected: selectedDevice, known: devices)
        refreshTVPaired()
        Task { await self.checkOnline(force: true) }
        if knownDevice == nil, !isSamsungSelected, !isNetTVSelected, let ip = castTarget {
            let status = await Task.detached(priority: .userInitiated) {
                try? catt.status(device: ip)
            }.value
            guard gen == interactionGeneration else { return }
            apply(tab: tab, status: status ?? .empty)
        }
    }

    /// Cheap poll for the menu-bar clock while the panel is closed: one catt
    /// status call, no browser reads, no probing.
    public func refreshStatus() async {
        guard let catt, let ip = castTarget, !isSamsungSelected, !isNetTVSelected else { return }
        let gen = interactionGeneration
        let status = await Task.detached(priority: .utility) {
            try? catt.status(device: ip)
        }.value
        guard gen == interactionGeneration else { return }
        apply(tab: tab, status: status ?? .empty)
    }

    /// Best-effort: a failed probe never blocks casting by URL.
    private nonisolated static func probe(_ tab: TabRef?, with prober: TabProber?)
        -> (TabMedia?, Browser?) {
        guard let prober, let tab else { return (nil, nil) }
        do { return (try prober.probe(tab.browser), nil) }
        catch TabProbeError.jsFromAppleEventsDisabled(let browser) { return (nil, browser) }
        catch { return (nil, nil) }
    }

    private struct RefreshResult: Sendable {
        let tab: TabRef?
        let status: CastStatus
        let media: TabMedia?
        let probeHint: Browser?
    }

    // MARK: - actions

    public func select(browser: Browser) async {
        interactionGeneration += 1
        lastUsedBrowser = browser
        activeBrowser = browser

        // Read the chosen browser directly: refresh() would let
        // frontmost-resolution override the explicit choice.
        let reader = self.browsers
        let prober = self.prober
        let (tab, media, hint) = await Task.detached(priority: .userInitiated)
            { () -> (TabRef?, TabMedia?, Browser?) in
            let tab = try? reader.readTab(browser)
            let (media, hint) = Self.probe(tab, with: prober)
            return (tab, media, hint)
        }.value
        tabMedia = media
        probeHint = hint
        apply(tab: tab, status: status)
    }

    public func select(device: DeviceInfo) async {
        interactionGeneration += 1
        // Port: another TV — the last one's volume is not this one's. The slider would show the
        // old level, and a walk still running would send its volume keys to the new TV.
        if selectedDevice?.ip != device.ip {
            tvVolumeTask?.cancel()
            tvVolumeTarget = nil
            tvVolume = nil
            volumeAskedAt = nil
        }
        selectedDevice = device
        lastError = nil
        // Port: a retry wait for the previous TV ends now; the choice survives a restart.
        await atv?.stopReconnecting()
        switchAdvisor.reset()
        suggestedDevice = nil
        deviceMemory?.save(selected: device, known: devices)
        samsungSelectionChanged()
        netTVSelectionChanged()
        refreshTVPaired()
        await refresh()
    }

    /// Global-shortcut path: reads the frontmost browser's tab directly so an
    /// in-flight poll refresh can never serve a stale page.
    public func castFrontmostTab() async {
        let browsers = self.browsers
        let lastUsed = self.lastUsedBrowser
        let fresh = await Task.detached(priority: .userInitiated) { () -> TabRef? in
            let running = Browser.allCases.filter { browsers.isRunning($0) }
            let choice = BrowserResolver.resolve(running: running,
                                                 frontmostApp: browsers.frontmostApp(),
                                                 lastUsed: lastUsed)
            switch choice {
            case .single(let browser): return try? browsers.readTab(browser)
            case .ambiguous(let candidates):
                return (lastUsed ?? candidates.first).flatMap { try? browsers.readTab($0) }
            case .none: return nil
            }
        }.value
        guard let fresh else { lastError = "No page open"; return }
        tab = fresh
        lastUsedBrowser = fresh.browser
        let plan = CastPlanner.plan(tab: fresh, media: nil)
        await cast(plan.url, kind: plan.kind, seekTo: plan.seekTo)
    }

    public func castCurrentTab() async {
        guard let tab else { lastError = "No page open"; return }
        lastUsedBrowser = tab.browser
        let plan = CastPlanner.plan(tab: tab, media: tabMedia)
        await cast(plan.url, kind: plan.kind, seekTo: plan.seekTo)
    }

    /// Seek position the next cast would start at, nil when starting fresh.
    public var resumeAt: TimeInterval? {
        guard let tab else { return nil }
        return CastPlanner.plan(tab: tab, media: tabMedia).seekTo
    }

    public var resumeLabel: String? {
        resumeAt.map { "Resume on TV at " + Self.clock($0) }
    }

    public func castClipboard() async {
        guard let raw = ClipboardReader.read() else { lastError = "There's no link on the clipboard."; return }
        await cast(raw, kind: URLClassifier.classify(raw))
    }

    /// Port: a link from the browser extension or the global hotkey (PortServices), with
    /// the page's player position. Clears an old error first: the extension reads `lastError`
    /// once `castInFlight` drops to tell success from failure.
    public func castLink(_ url: String, kind: CastKind? = nil, seekTo: TimeInterval? = nil) async {
        lastError = nil
        await cast(url, kind: kind ?? URLClassifier.classify(url), seekTo: seekTo)
    }

    public func togglePlayPause() async {
        if isSamsungSelected { await samsung?.transport("Toggle"); return }
        if isNetTVSelected { netTV?.transport("Toggle"); return }
        let playing = status.isPlaying
        await send { catt, device in
            playing ? try catt.pause(device: device) : try catt.play(device: device)
        }
    }

    public func seek(by seconds: Int) async {
        if isSamsungSelected { samsungKey(seconds < 0 ? 89 : 90); return }   // rewind / fast-forward
        if isNetTVSelected { netTV?.key(seconds < 0 ? 89 : 90); return }
        await send { catt, device in try catt.seek(by: seconds, device: device) }
    }

    public func stopCasting() async {
        if isSamsungSelected { await samsung?.transport("Stop"); return }
        if isNetTVSelected { netTV?.transport("Stop"); return }
        await send { catt, device in try catt.stop(device: device) }
    }

    public func wakeTV() async {
        if isSamsungSelected { samsung?.powerOn(); return }    // Wake-on-LAN
        if isNetTVSelected { netTV?.powerOn(); return }
        await send { catt, device in try catt.wake(device: device) }
    }

    // MARK: - TV power (Android TV Remote)

    public func startTVPairing() async {
        if isSamsungSelected { samsung?.connect(); return }   // the TV asks "Allow?"
        if isNetTVSelected { netTV?.connect(); return }        // an LG asks on its screen
        guard let atv else { return }
        guard let host = selectedDevice?.ip else { lastError = "No device selected"; return }
        tvPairing = .starting
        do {
            try await atv.startPairing(host: host)
            tvPairing = .waitingForPIN
        } catch {
            tvPairing = .failed(Self.atvMessage(error) ?? TVConnectionText.generic)
        }
    }

    public func submitTVPIN(_ pin: String) async {
        guard let atv else { return }
        tvPairing = .verifying
        do {
            try await atv.finishPairing(pin: pin)
            tvPairing = .idle
            refreshTVPaired()
        } catch {
            tvPairing = .failed(Self.atvMessage(error) ?? TVConnectionText.generic)
        }
    }

    public func cancelTVPairing() async {
        await atv?.cancelPairing()
        tvPairing = .idle
    }

    public func toggleTVPower() async {
        // The .powerChanged event delivers the resulting state; reading isOn
        // eagerly here would race the TV's async RemoteStart push.
        if isSamsungSelected { samsungKey(ATVKeyCode.power); return }
        if isNetTVSelected { netTV?.key(ATVKeyCode.power); return }
        await sendATV { atv, host in try await atv.togglePower(host: host) }
    }

    public func launchTVApp(_ app: TVApp) async {
        if isSamsungSelected { samsungLaunch(app); return }
        if isNetTVSelected { netTV?.launch(app); return }
        await sendATV { atv, host in try await atv.launchApp(link: app.link, host: host) }
    }

    public func pressTVKey(_ code: Int32) async {
        if isSamsungSelected { samsungKey(code); return }
        if isNetTVSelected { netTV?.key(code); return }
        await sendATV { atv, host in try await atv.pressKey(code, host: host) }
    }

    /// Port: an arrow held with the mouse. The key goes at once; still held 350 ms later, an
    /// Android TV gets the real key down (it repeats the key itself) and the key up on release,
    /// any other TV the key every 110 ms.
    public func holdTVKey(_ code: Int32) {
        let previous = releaseTVKey()
        let timed = isSamsungSelected || isNetTVSelected
        keyHold = Task { [weak self] in
            await previous?.value
            guard let self else { return }
            if timed {
                await self.pressTVKey(code)
            } else if await self.sendATV({ atv, host in try await atv.pressKey(code, host: host) }) != nil {
                return
            }
            try? await Task.sleep(for: .milliseconds(Self.keyHoldDelay))
            if Task.isCancelled { return }
            if !timed {
                let failure = await self.sendATV { atv, host in try await atv.holdKey(code, down: true, host: host) }
                if failure == nil { self.keyDown = code }
                return
            }
            while !Task.isCancelled {
                await self.pressTVKey(code)
                try? await Task.sleep(for: .milliseconds(Self.keyHoldRepeat))
            }
        }
    }

    /// Port: the held arrow is let go. The task ends once the key up has gone out.
    @discardableResult
    public func releaseTVKey() -> Task<Void, Never>? {
        guard let hold = keyHold else { return keyRelease }
        keyHold = nil
        hold.cancel()
        let before = keyRelease
        let release = Task { [weak self] in
            await before?.value
            await hold.value
            guard let self, let code = self.keyDown else { return }
            self.keyDown = nil
            await self.sendATV { atv, host in try await atv.holdKey(code, down: false, host: host) }
        }
        keyRelease = release
        return release
    }

    /// Port (same as the Windows build): walk the TV volume to `level` with
    /// VOLUME_UP / VOLUME_DOWN — the remote protocol has no "set level". One
    /// step per answer from the TV so a slow TV doesn't overshoot; a newer
    /// target replaces the walk; stops if the TV ignores three steps.
    public func setTVVolume(_ level: Int) {
        if isNetTVSelected, let hub = netTV {          // port: these TVs take a level
            hub.setVolume(level)
            tvVolume = hub.volume
            return
        }
        guard let v = tvVolume else { return }
        let target = min(v.max, max(0, level))
        let chosen = selectedDevice?.ip                     // the walk is this TV's only
        let host = chosen ?? ""
        tvVolumeTarget = target
        let previous = tvVolumeTask
        previous?.cancel()
        tvVolumeTask = Task { [weak self] in
            _ = await previous?.value                           // one walk at a time
            try? await Task.sleep(for: .milliseconds(150))      // until the slider settles
            var stuck = 0
            for _ in 0..<200 {
                guard !Task.isCancelled, let self, self.selectedDevice?.ip == chosen,
                      let now = self.tvVolume?.level else { return }
                if now == target { self.tvVolumeTarget = nil; return }
                let code = target > now ? ATVKeyCode.volumeUp : ATVKeyCode.volumeDown
                let failure = await self.sendATV { atv, host in try await atv.pressKey(code, host: host) }
                if failure != nil {                             // the key didn't go out
                    if !Task.isCancelled { self.tvVolumeTarget = nil }
                    return
                }
                var moved = false
                for _ in 0..<20 {
                    try? await Task.sleep(for: .milliseconds(20))
                    if Task.isCancelled { return }
                    if self.tvVolume?.level != now { moved = true; break }
                }
                stuck = moved ? 0 : stuck + 1
                if stuck >= 3 {                                 // limit / locked / fixed volume
                    self.fixedVolume.walkStuck(host: host, level: now, max: v.max, target: target)
                    self.tvVolumeTarget = nil
                    self.gotTVVolume(self.tvVolume)
                    return
                }
            }
        }
    }

    /// Port: the level the TV reported; a box on HDMI-CEC fixed volume shows the volume keys.
    func gotTVVolume(_ volume: TVVolume?) {
        tvVolume = fixedVolume.shown(volume, host: selectedDevice?.ip ?? "")
    }

    /// Awaits the walk in flight. For tests.
    func flushTVVolume() async {
        await tvVolumeTask?.value
    }

    public func sendTVText(_ text: String) async {
        guard !text.isEmpty else { return }
        if isSamsungSelected { samsungText(text); return }
        if isNetTVSelected { netTV?.text(text); return }
        // No paired remote but ADB works: Flingport's keyboard on the TV (any alphabet)
        if !tvPaired, let adbTypeText, await adbTypeText(text) { return }
        let failure = await sendATV { atv, host in try await atv.sendText(text, host: host) }
        // Port: the text certainly didn't go over the remote and ADB works — it goes over ADB, no error shown.
        if let failure, TVConnectionText.remoteIsDown(failure), let adbTypeText, await adbTypeText(text) {
            lastError = nil
        }
    }

    /// One press opens voice search on the TV and starts streaming the Mac
    /// microphone; the next press ends the utterance.
    public func toggleVoiceSearch() async {
        if tvVoiceActive { await endVoiceSearch(); return }
        if isSamsungSelected { lastError = SamsungText.noVoice; return }
        if isNetTVSelected { lastError = SamsungText.noVoice; return }
        guard let atv else { return }
        guard let host = selectedDevice?.ip else { lastError = "No device selected"; return }
        watchATVEvents()
        do {
            try await atv.beginVoice(host: host)
        } catch {
            lastError = Self.atvMessage(error)
            if case ATVError.tlsHandshakeFailed = error { refreshTVPaired() }   // port
            return
        }
        let capture = VoiceCapture()
        let (chunks, feed) = AsyncStream<Data>.makeStream()
        do {
            try capture.start { feed.yield($0) }
        } catch {
            // The TV is already listening; leaving the session open would wedge
            // every later mic press on voiceSessionActive.
            feed.finish()
            try? await atv.endVoice()
            lastError = Self.atvMessage(error)
            return
        }
        // A single consumer keeps chunks in utterance order; a Task per chunk
        // would let them interleave.
        voiceSendTask = Task {
            for await chunk in chunks { try? await atv.sendVoice(pcm: chunk) }
        }
        voiceCapture = capture
        voiceFeed = feed
        tvVoiceActive = true
        lastError = nil
    }

    public func endVoiceSearch() async {
        guard tvVoiceActive else { return }
        let tail = voiceCapture?.stop() ?? Data()
        if !tail.isEmpty { voiceFeed?.yield(tail) }
        voiceFeed?.finish()
        await voiceSendTask?.value
        voiceCapture = nil
        voiceFeed = nil
        voiceSendTask = nil
        tvVoiceActive = false
        if let atv { try? await atv.endVoice() }
    }

    /// Port: keeps the TV list and the chosen TV for the next start (AppState+NetTV's forget).
    internal func saveDeviceMemory() { deviceMemory?.save(selected: selectedDevice, known: devices) }

    internal func refreshTVPairedState() { refreshTVPaired() }

    private func refreshTVPaired() {
        if let hub = samsung, isSamsungSelected { tvPaired = hub.ready; return }
        if let hub = netTV, isNetTVSelected { tvPaired = hub.ready; return }
        guard let atv, let host = selectedDevice?.ip else { tvPaired = false; return }
        tvPaired = atv.hasPairing(host: host)
    }

    /// Counterpart of `send` for the remote session: resolves the host, starts
    /// consuming the event stream, and routes failures into `lastError`.
    /// Port: returns the failure, nil when the command went out.
    @discardableResult
    private func sendATV(_ body: (AndroidTVRemote, String) async throws -> Void) async -> Error? {
        guard let atv else { return nil }
        guard let host = selectedDevice?.ip else { lastError = "No device selected"; return nil }
        watchATVEvents()
        do {
            try await body(atv, host)
            lastError = nil
            if !tvPaired { refreshTVPaired() }       // port: the TV still trusted us — mark restored
            return nil
        } catch {
            lastError = Self.atvMessage(error)
            // Port: the TV forgot this Mac (mark dropped) → the panel shows "Pair with TV".
            if case ATVError.tlsHandshakeFailed = error { refreshTVPaired() }
            if case ATVError.notPaired = error { refreshTVPaired() }
            return error
        }
    }

    // MARK: - port: connection robustness

    /// Port: a remote key while the panel shows "Pair with TV". Nothing is sent
    /// into the void: one attempt only when the TV may still trust this Mac,
    /// otherwise say (once) what to press.
    public func pressTVKeyUnpaired(_ code: Int32) async {
        guard let atv, let host = selectedDevice?.ip else { lastError = "No device selected"; return }
        if await atv.mayTry(host: host) {
            await pressTVKey(code)
        } else if lastError != TVConnectionText.notPaired {
            lastError = TVConnectionText.notPaired
        }
    }

    /// Port: which known TVs answer — the footer dot and the one-click switch
    /// offer. At most every 6 s (the panel refreshes every 2 s while open).
    public func checkOnline(force: Bool = false) async {
        guard !checkingOnline else { return }
        if !force, let last = lastOnlineCheck, Date().timeIntervalSince(last) < 6 { return }
        let hosts = devices.map(\.ip)
        guard !hosts.isEmpty else { return }
        let portsOf = Dictionary(hosts.map { ($0, reachabilityPorts($0)) }, uniquingKeysWith: { a, _ in a })
        checkingOnline = true
        defer { checkingOnline = false }
        lastOnlineCheck = Date()
        let results = await withTaskGroup(of: (String, Bool).self) { group -> [String: Bool] in
            for host in hosts {
                let ports = portsOf[host] ?? TVReachability.ports
                group.addTask { (host, await TVReachability.isReachable(host: host, ports: ports)) }
            }
            var online: [String: Bool] = [:]
            for await (host, ok) in group { online[host] = ok }
            return online
        }
        tvOnline.merge(results) { $1 }
        let paired = Set(hosts.filter { atv?.hasPairing(host: $0) == true })
        let alt = switchAdvisor.suggestion(current: selectedDevice, devices: devices,
                                           online: tvOnline, preferred: paired)
        if alt != suggestedDevice {
            if let alt, let cur = selectedDevice {
                ATVLog.shared.log("app", "\(cur.name) is offline, \(alt.name) answers: offering it")
            }
            suggestedDevice = alt
        }
    }

    private func atvSessionConnected() {
        if lastError == TVConnectionText.reconnecting { lastError = nil }
        if !tvPaired { refreshTVPaired() }
        if let ip = selectedDevice?.ip { tvOnline[ip] = true }
    }

    /// The TV pushes power flips over the open session; without this the row
    /// label would update only after a toggle sent from here.
    private func watchATVEvents() {
        guard atvEvents == nil, let atv else { return }
        atvEvents = Task { [weak self] in
            for await event in await atv.events() {
                switch event {
                case .connected: self?.atvSessionConnected()
                case .powerChanged(let on): self?.tvIsOn = on
                case .appChanged(let package): self?.tvCurrentApp = package
                case .volumeChanged(let level, let max, let muted):
                    // Port: the Android TV session can outlive the choice of a Samsung / LG /
                    // Roku…: its level is not the selected TV's
                    if let s = self, !s.isSamsungSelected, !s.isNetTVSelected {
                        s.gotTVVolume(max > 0 ? TVVolume(level: level, max: max, muted: muted) : nil)
                        if s.tvVolumeTarget == level { s.tvVolumeTarget = nil }
                    }
                case .disconnected:
                    self?.tvVolume = nil
                    self?.tvVolumeTarget = nil
                    self?.tvIsOn = nil
                    self?.tvCurrentApp = nil
                }
            }
            // The stream ends with the session; without this reset the next
            // command would never re-subscribe and power state would freeze.
            self?.atvEvents = nil
        }
    }

    /// Port: plain words instead of raw errors (details go to the log); nil
    /// when there is nothing to say (a press dropped while reconnecting).
    private static func atvMessage(_ error: Error) -> String? {
        TVConnectionText.message(for: error)
    }

    /// Updates the slider immediately and sends the command once dragging
    /// settles. Synchronous because the UI binding must not await.
    public func setVolume(_ level: Int) {
        volume = min(100, max(0, level))
        let target = volume
        volumeAskedAt = Date()
        volumeTask?.cancel()
        if isSamsungSelected { return }      // port: Samsung volume is the remote's Vol keys
        if isNetTVSelected { netTV?.setVolume(target); return }
        volumeTask = Task { [weak self] in
            try? await Task.sleep(for: Self.volumeDebounce)
            guard !Task.isCancelled, let self else { return }
            await self.send { catt, device in try catt.setVolume(target, device: device) }
        }
    }

    /// Awaits any in-flight debounced volume command. For tests and for shutdown.
    public func flushVolume() async {
        await volumeTask?.value
    }

    // MARK: - plumbing

    private func cast(_ url: String, kind: CastKind, seekTo: TimeInterval? = nil) async {
        if case .notCastable(let reason) = kind { lastError = reason; return }
        // A second cast while yt-dlp is still resolving the first would kill
        // the loading session and race the error display.
        guard !castInFlight else { return }
        castInFlight = true
        defer { castInFlight = false }
        if isSamsungSelected { await samsungCast(url, kind: kind); return }   // DLNA / TV apps
        if isNetTVSelected { lastError = await netTV?.cast(url, kind: kind); return }
        await send { catt, device in
            try catt.cast(url, kind: kind, device: device, seekTo: seekTo)
        }
    }

    /// Runs a blocking `catt` command off the main actor, then reports the
    /// outcome back on it.
    private func send(_ body: @escaping @Sendable (CattClient, String) throws -> Void) async {
        guard let catt else { lastError = "catt is not installed"; return }
        guard let device = selectedDevice?.ip else { lastError = "No device selected"; return }
        if let blocked = Tailnet.castBlockedReason(selectedDevice) { lastError = blocked; return }

        let failure = await Task.detached(priority: .userInitiated) { () -> String? in
            do { try body(catt, device); return nil }
            catch let error as CattError { return error.message }
            catch { return error.localizedDescription }
        }.value

        lastError = failure
    }

    // MARK: - Port: TVs over Tailscale (see Tailscale.swift)

    /// The address catt talks to: the selected TV unless it's a tailnet TV whose Cast port is closed.
    private var castTarget: String? {
        guard let d = selectedDevice, Tailnet.castBlockedReason(d) == nil else { return nil }
        return d.ip
    }

    /// Adds a TV found on the tailnet (remembered across launches) and selects it. A TV
    /// already paired at home trusts this Mac's key on any address, so the pairing is
    /// carried over when the TV accepts it; otherwise the usual pairing flow asks for the code.
    public func addTailnetTV(_ tv: TailnetTV) async {
        TailnetTVStore.shared.save(tv)
        let device = tv.device
        devices.removeAll { $0.ip == device.ip }
        devices.append(device)
        await select(device: device)
        guard let atv, tv.remote, atv.store.identityExists, !atv.hasPairing(host: tv.ip),
              !atv.store.pairedHosts().isEmpty else { return }
        atv.store.recordPairedHost(tv.ip)
        do {
            try await atv.connect(host: tv.ip)
        } catch {
            atv.store.removePairedHost(tv.ip)
        }
        refreshTVPaired()
    }

    /// Forgets a TV added over Tailscale.
    public func removeTailnetTV(ip: String) {
        TailnetTVStore.shared.remove(ip: ip)
        devices.removeAll { $0.ip == ip }
        if selectedDevice?.ip == ip {
            selectedDevice = devices.first
            refreshTVPaired()
        }
    }
}
