// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import SwiftUI
import FlingKit

/// Port: the part of the panel under the remote when an LG, Roku, Philips or Panasonic TV is
/// selected — what its network remote is doing and the TV's own apps (LG, Roku) in the order of
/// its home screen. The TV volume is RemoteView's slider (AppState routes it here).
struct NetTVRows: View {
    @ObservedObject var state: AppState
    private let columns = [GridItem(.adaptive(minimum: 92), spacing: 6)]

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            if let line = state.netTVStatus {
                HStack(spacing: 6) {
                    Image(systemName: state.tvPaired ? "dot.radiowaves.left.and.right" : "wifi.exclamationmark")
                        .font(.system(size: 10))
                    Text(tr(line)).lineLimit(2)
                }
                .font(.system(size: 10.5)).foregroundStyle(.secondary)
            }
            let apps = state.netTVApps
            if !apps.isEmpty {
                Text(tr("Apps on this TV")).font(.system(size: 10.5, weight: .semibold)).foregroundStyle(.secondary)
                    .padding(.top, 2)
                LazyVGrid(columns: columns, alignment: .leading, spacing: 6) {
                    ForEach(apps.prefix(24), id: \.id) { app in
                        Button { state.launchNetTVApp(app) } label: {
                            Text(app.name).lineLimit(1).font(.system(size: 11))
                                .frame(maxWidth: .infinity).padding(.vertical, 5)
                                .background(RoundedRectangle(cornerRadius: 6).fill(Color.primary.opacity(0.07)))
                        }
                        .buttonStyle(.plain)
                        .help(app.name)
                    }
                }
            }
        }
        .padding(.horizontal, 14).padding(.top, 2).padding(.bottom, 6)
    }
}
