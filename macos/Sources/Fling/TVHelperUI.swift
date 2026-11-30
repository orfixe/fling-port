// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import AppKit
import SwiftUI
import Combine
import FlingKit

/// Port: wires the TV helper (FlingKit/TVHelper.swift: Fling Agent + the TV's app names and
/// icons) to ADB and the panel.
@MainActor
enum HelperGlue {
    static let shared = TVHelper(adb: ADBGlue.shared)
    private static var cancellables = Set<AnyCancellable>()

    static func install(state: AppState) {
        let helper = shared
        let adb = ADBGlue.shared
        helper.onMessage = { [weak state] line in state?.lastError = line }
        adb.$ip.removeDuplicates().receive(on: RunLoop.main)
            .sink { helper.tvChanged(ip: $0) }
            .store(in: &cancellables)
        adb.$link.removeDuplicates().receive(on: RunLoop.main)
            .sink { [weak state] link in
                guard case .connected = link, let state else { return }
                let favs = RemoteExtrasController.of(state).favorites.map(\.package)
                Task { await helper.connected(favorites: favs) }
            }
            .store(in: &cancellables)
    }
}

/// Icons read from the TV, decoded once.
@MainActor
enum TVIconCache {
    private static var images: [URL: NSImage] = [:]

    static func image(_ url: URL?) -> NSImage? {
        guard let url else { return nil }
        if let i = images[url] { return i }
        guard let i = NSImage(contentsOf: url) else { return nil }
        images[url] = i
        return i
    }

    static func clear() { images.removeAll() }
}

/// Under the tiles while nothing was decided: "Show the names and icons of the TV's apps?"
/// (desktop: the same question on the tiles when `tv_helper` stayed "ask").
struct HelperConsentRow: View {
    @ObservedObject var helper: TVHelper
    let favorites: () -> [String]

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 6) {
                Image(systemName: "square.grid.2x2").font(.system(size: 10)).foregroundStyle(.secondary)
                Text(tr("TV helper")).font(.system(size: 11, weight: .semibold))
                Spacer()
                Button(tr("Install it")) { helper.setConsent(true, favorites: favorites()) }
                    .controlSize(.small)
                Button(tr("Without it")) { helper.setConsent(false) }
                    .controlSize(.small)
            }
            Text(tr("Shows the names and icons of the TV's apps. Flingport installs Fling Agent on the TV over ADB; it also opens apps and dims the picture."))
                .font(.system(size: 10.5)).foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(8)
        .background(Color.primary.opacity(0.05), in: RoundedRectangle(cornerRadius: 6))
    }
}

/// "Dimming" in the "⋯" menu: Off, 20 … 80 %.
struct DimmingMenu: View {
    @ObservedObject var helper: TVHelper

    var body: some View {
        Menu(tr("Dimming")) {
            ForEach(TVAgent.dimChoices, id: \.self) { pct in
                Button((helper.dimLevel == pct ? "✓ " : "") + (pct == 0 ? tr("Off") : "\(pct) %")) {
                    Task { await helper.setDim(pct) }
                }
            }
            Divider()
            Text(tr("Dims the picture with a black layer over it. The TV's backlight stays as it is."))
        }
    }
}
