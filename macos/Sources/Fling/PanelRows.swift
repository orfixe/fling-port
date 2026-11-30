import SwiftUI
import FlingKit

// MARK: - primitives

/// `Divider()` renders almost invisibly on the popover's material, so this
/// draws an explicit hairline instead.
struct Separator: View {
    var body: some View {
        Rectangle()
            .fill(Color.primary.opacity(0.13))
            .frame(height: 1)
            .padding(.horizontal, 12)
            .padding(.vertical, 5)
    }
}

/// 3pt track, 11pt knob — the stock `Slider` is too heavy for a menu panel.
struct SlimSlider: View {
    @Binding var value: Double
    var range: ClosedRange<Double> = 0...100

    private let knob: CGFloat = 11

    var body: some View {
        GeometryReader { geo in
            let w = geo.size.width
            let frac = CGFloat((value - range.lowerBound) / (range.upperBound - range.lowerBound))
            ZStack(alignment: .leading) {
                Capsule().fill(Color.primary.opacity(0.18)).frame(height: 3)
                Capsule().fill(Color.primary.opacity(0.85))
                    .frame(width: max(0, w * frac), height: 3)
                Circle().fill(.white)
                    .frame(width: knob, height: knob)
                    .shadow(color: .black.opacity(0.4), radius: 1, y: 0.5)
                    .offset(x: min(max(0, w * frac - knob / 2), w - knob))
            }
            .frame(height: knob)
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0).onChanged { g in
                    let f = min(1, max(0, g.location.x / max(w, 1)))
                    value = range.lowerBound + Double(f) * (range.upperBound - range.lowerBound)
                }
            )
        }
        .frame(height: knob)
    }
}

/// Matching 3pt bar for playback position, tinted rather than system-grey.
struct SlimProgress: View {
    let value: Double

    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Capsule().fill(Color.primary.opacity(0.18)).frame(height: 3)
                Capsule().fill(Color.accentColor)
                    .frame(width: geo.size.width * min(max(value, 0), 1), height: 3)
            }
        }
        .frame(height: 3)
    }
}

/// Real preview image when the URL yields one, gradient placeholder otherwise.
struct Artwork: View {
    let url: URL?
    var height: CGFloat = 84

    var body: some View {
        ZStack {
            LinearGradient(colors: [Color(red: 0.18, green: 0.23, blue: 0.32),
                                    Color(red: 0.29, green: 0.20, blue: 0.32)],
                           startPoint: .topLeading, endPoint: .bottomTrailing)
            if let url {
                AsyncImage(url: url) { phase in
                    if let image = phase.image {
                        image.resizable().aspectRatio(contentMode: .fill)
                    } else if phase.error != nil {
                        placeholderGlyph
                    } else {
                        ProgressView().controlSize(.small)
                    }
                }
            } else {
                placeholderGlyph
            }
        }
        .frame(height: height)
        .frame(maxWidth: .infinity)
        .clipped()
    }

    private var placeholderGlyph: some View {
        Image(systemName: "play.fill")
            .font(.system(size: 22))
            .foregroundStyle(.white.opacity(0.35))
    }
}

// MARK: - rows

/// A menu-flavoured row: tight, with an optional right-aligned shortcut.
struct MenuRow: View {
    let title: String
    var icon: String? = nil
    var shortcut: String? = nil
    var accented = false
    var enabled = true
    let action: () -> Void

    @State private var hovering = false

    var body: some View {
        Button(action: action) {
            HStack(spacing: 8) {
                if let icon {
                    Image(systemName: icon)
                        .font(.system(size: 11))
                        .foregroundStyle(accented ? Color.accentColor : Color.secondary)
                        .frame(width: 15)
                }
                Text(tr(title))
                    .foregroundStyle(accented ? Color.accentColor : Color.primary)
                    .fontWeight(accented ? .semibold : .regular)
                Spacer(minLength: 8)
                if let shortcut {
                    Text(tr(shortcut)).foregroundStyle(.tertiary)
                }
            }
            .font(.system(size: 12.5))
            .padding(.horizontal, 8)
            .padding(.vertical, 3.5)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(hovering && enabled ? Color.accentColor.opacity(0.2) : Color.clear,
                        in: RoundedRectangle(cornerRadius: 5))
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.32)
        .onHover { hovering = $0 }
        .padding(.horizontal, 6)
    }
}

/// Occupies the same slot in every panel state.
struct VolumeRow: View {
    @ObservedObject var state: AppState

    var body: some View {
        HStack(spacing: 9) {
            Image(systemName: state.volume == 0 ? "speaker.slash.fill" : "speaker.wave.2.fill")
                .font(.system(size: 10.5))
                .foregroundStyle(.secondary)
                .frame(width: 13)

            SlimSlider(value: Binding(
                get: { Double(state.volume) },
                set: { state.setVolume(Int($0.rounded())) }
            ))

            Text(tr("\(state.volume)"))
                .font(.system(size: 10.5).monospacedDigit())
                .foregroundStyle(.tertiary)
                .frame(width: 20, alignment: .trailing)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 3)
    }
}

/// Tiny uppercase section heading.
struct SectionLabel: View {
    let text: String

    var body: some View {
        Text(tr(text))
            .font(.system(size: 9.5, weight: .bold))
            .tracking(0.8)
            .foregroundStyle(.secondary)
    }
}

/// PIN entry for Android TV Remote pairing, shown while the TV displays its
/// 6-character code.
struct TVPinEntry: View {
    @ObservedObject var state: AppState
    @State private var pin = ""

    private var verifying: Bool { state.tvPairing == .verifying }
    private var code: String { pin.trimmingCharacters(in: .whitespaces).uppercased() }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(tr("Enter the code on the TV screen"))
                .font(.system(size: 11.5)).foregroundStyle(.secondary)
            HStack(spacing: 6) {
                TextField(tr("A1B2C3"), text: $pin)
                    .textFieldStyle(.roundedBorder)
                    .font(.system(size: 12, design: .monospaced))
                    .disabled(verifying)
                    .onSubmit { submit() }
                    .onChange(of: pin) { _, v in let c = pinClean(v); if c != v { pin = c } }
                if verifying {
                    ProgressView().controlSize(.small)
                } else {
                    Button(tr("Pair")) { submit() }
                        .font(.system(size: 11.5))
                        .disabled(code.count != 6)
                    Button(tr("Cancel")) { Task { await state.cancelTVPairing() } }
                        .font(.system(size: 11.5))
                }
            }
        }
        .padding(.horizontal, 14).padding(.vertical, 6)
    }

    private func submit() {
        guard code.count == 6 else { return }
        Task { await state.submitTVPIN(code) }
    }
}

/// Always the last row of the panel, in every state.
struct DeviceFooter: View {
    @ObservedObject var state: AppState
    // Port: "Add TV by IP…" edited in place (a dialog would close the panel)
    @State private var addingIP = false
    @State private var ipText = ""
    @State private var checking = false
    @State private var message: String?
    @FocusState private var ipFocused: Bool

    private var addRow: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(tr("The TV's IP address (Settings → Network on the TV):"))
                .font(.system(size: 10.5)).foregroundStyle(.secondary)
            HStack(spacing: 6) {
                TextField("192.0.2.10", text: $ipText)
                    .textFieldStyle(.roundedBorder)
                    .font(.system(size: 11.5, design: .monospaced))
                    .focused($ipFocused)
                    .disabled(checking)
                    .onSubmit { addTV() }
                    .onExitCommand { addingIP = false }
                if checking {
                    ProgressView().controlSize(.small)
                } else {
                    Button(tr("Add")) { addTV() }.controlSize(.small)
                        .disabled(ipText.trimmingCharacters(in: .whitespaces).isEmpty)
                    Button(tr("Cancel")) { addingIP = false; message = nil }.controlSize(.small)
                }
            }
            if let message {
                Text(tr(message)).font(.system(size: 10.5)).foregroundStyle(.orange)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(.top, 4)
        .onAppear { DispatchQueue.main.async { ipFocused = true } }
    }

    private func addTV() {
        let ip = ipText
        guard !checking else { return }
        checking = true
        message = nil
        Task {
            let why = await state.addTV(ip: ip)
            checking = false
            if let why { message = why } else { addingIP = false; ipText = "" }
        }
    }

    private var online: Bool? { state.selectedDevice.flatMap { state.tvOnline[$0.ip] } }
    private var dotColor: Color {
        guard state.selectedDevice != nil else { return .secondary }
        switch online {
        case true?: return .green
        case false?: return .red
        case nil: return .secondary
        }
    }
    private var dotHelp: String {
        guard state.selectedDevice != nil else { return "" }
        switch online {
        case true?: return tr("Online")
        case false?: return tr("Offline — Flingport can't reach this TV")
        case nil: return tr("Checking…")
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            // Port: the TV in use is offline and another known TV answers — one click.
            if let alt = state.suggestedDevice, let cur = state.selectedDevice {
                Button(tr("“{a}” is offline — switch to “{b}”")
                        .replacingOccurrences(of: "{a}", with: cur.name)
                        .replacingOccurrences(of: "{b}", with: alt.name)) {
                    Task { await state.select(device: alt) }
                }
                .buttonStyle(.plain)
                .font(.system(size: 11))
                .foregroundStyle(Color.accentColor)
            }
            HStack(spacing: 7) {
                // Port: a real check (green answers, red doesn't, grey not checked yet)
                Circle()
                    .fill(dotColor)
                    .frame(width: 6, height: 6)
                Text(tr(state.selectedDevice?.name ?? "No device found"))
                    .font(.system(size: 11.5))
                    .lineLimit(1)
                    .help(dotHelp)
                TailnetBadge(state: state)    // port: "via Tailscale · 38 ms"
                Spacer()
                // Port: always there, for the TVs on Tailscale (RemoteAccessView.swift)
                Menu(tr(state.devices.count > 1 ? "Switch" : "TVs")) {
                    // Port: sorted by kind, each labelled with it (Google TV, Chromecast, Samsung)
                    ForEach(state.devicesByKind) { device in
                        Button(state.chooserLabel(device, translate: { tr($0) })
                               + (device.isTailnet ? " · Tailscale" : "")
                               + (state.tvOnline[device.ip] == false ? " — " + tr("Offline") : "")) {
                            Task { await state.select(device: device) }
                        }
                    }
                    if !state.devices.isEmpty { Divider() }
                    // Port: a TV discovery can't see (another subnet, SSDP blocked)
                    Button(tr("Add TV by IP…")) { addingIP = true; message = nil }
                    let own = state.forgettableNetTVs
                    if !own.isEmpty {
                        Menu(tr("Forget a TV")) {
                            ForEach(own) { d in
                                Button(d.name + " (" + d.ip + ")") { Task { await state.forgetNetTV(ip: d.ip) } }
                            }
                        }
                    }
                    Button(tr("TVs on Tailscale…")) { RemoteAccessWindow.show(state: state) }
                }
                .menuStyle(.borderlessButton)
                .fixedSize()
                .font(.system(size: 11))
            }
            if addingIP { addRow }
        }
        .padding(.horizontal, 14)
        .padding(.top, 5)
        .padding(.bottom, 9)
    }
}

/// Shown whenever more than one supported browser is installed, running or
/// not, so a browser with no windows open stays reachable.
struct SourcePicker: View {
    @ObservedObject var state: AppState
    let options: [Browser]

    var body: some View {
        HStack(spacing: 3) {
            ForEach(options) { browser in
                let selected = state.activeBrowser == browser
                Button(tr(browser.displayName)) { Task { await state.select(browser: browser) } }
                    .buttonStyle(.plain)
                    .font(.system(size: 11, weight: selected ? .semibold : .regular))
                    .foregroundStyle(selected ? Color.accentColor : Color.secondary)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 3.5)
                    .background(selected ? Color.accentColor.opacity(0.18)
                                         : Color.primary.opacity(0.06),
                                in: RoundedRectangle(cornerRadius: 5))
            }
        }
        .padding(.horizontal, 12)
        .padding(.top, 9)
        .padding(.bottom, 2)
    }
}
