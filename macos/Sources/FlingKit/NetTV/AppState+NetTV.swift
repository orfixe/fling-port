// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Foundation

public extension AppState {

    /// Turns on LG / Roku / Philips / Panasonic support: discovery joins the TV search, and the
    /// remote, apps, casting and the TV volume go to a selected TV of these makers.
    func enableNetTV(_ hub: NetTVHub? = nil) {
        let hub = hub ?? NetTVHub()
        netTV = hub
        hub.onChange = { [weak self] in self?.netTVChanged() }
        hub.onMessage = { [weak self] line in self?.netTVMessage(line) }
    }

    /// The selected TV when it is one of these.
    var selectedNetTV: NetTV? {
        guard let ip = selectedDevice?.ip else { return nil }
        return netTV?.tv(ip: ip)
    }

    var isNetTVSelected: Bool { selectedNetTV != nil }

    /// The status line for the panel, nil for other TVs.
    var netTVStatus: String? { isNetTVSelected ? netTV?.statusLine : nil }

    /// The TV's own apps (LG, Roku), as its home screen lists them.
    var netTVApps: [NetTVApp] {
        guard let ip = selectedNetTV?.ip else { return [] }
        return netTV?.apps(ip: ip) ?? []
    }

    func launchNetTVApp(_ app: NetTVApp) { netTV?.launch(appID: app.id) }

    /// A TV added by address: is an LG / Roku / Philips / Panasonic answering there?
    func addNetTV(ip: String) async -> Bool {
        guard let tv = await netTV?.add(ip: ip) else { return false }
        devices.removeAll { $0.ip == tv.ip }
        devices.append(tv.device)
        await select(device: tv.device)
        return true
    }

    // MARK: - routing (called from AppState)

    internal func netTVScan() async -> [NetTV] {
        guard let netTV else { return [] }
        return await netTV.scan()
    }

    /// Cast devices and Samsungs, plus these TVs; one seen over Cast too is listed once, as itself.
    internal func mergeNetTVs(_ list: [DeviceInfo], net: [NetTV]) -> [DeviceInfo] {
        let ips = Set(net.map(\.ip))
        return list.filter { !ips.contains($0.ip) } + net.map(\.device)
    }

    internal func netTVSelectionChanged() {
        netTV?.select(ip: selectedNetTV?.ip)
        if isNetTVSelected { tvVolume = netTV?.volume }
    }

    /// The ports the online dot knocks on for this address.
    internal func reachabilityPorts(_ host: String) -> [UInt16] {
        if let tv = netTV?.tv(ip: host) { return tv.kind.ports.compactMap { UInt16(exactly: $0) } }
        if samsung?.tv(ip: host) != nil { return [8001, 8002] + TVReachability.ports }
        return TVReachability.ports
    }

    private func netTVChanged() {
        if let hub = netTV, isNetTVSelected {
            tvPaired = hub.ready
            tvIsOn = hub.ready ? true : nil
            tvVolume = hub.volume
        }
        objectWillChange.send()
    }

    private func netTVMessage(_ line: String?) {
        guard isNetTVSelected else { return }
        if let line {
            lastError = line
        } else if let e = lastError, Self.netTVLines.contains(e) {
            lastError = nil
        }
    }

    private static let netTVLines: Set<String> = [
        NetTVText.pressAllow, NetTVText.denied, NetTVText.noAnswer, NetTVText.refused, NetTVText.noText,
        NetTVText.noApp, NetTVText.noApps, NetTVText.noLinks, NetTVText.noWake, NetTVText.noMAC, "Turning the TV on…",
    ]
}
