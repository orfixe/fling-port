import AppKit
import FlingKit

@MainActor
struct ContextMenuBuilder {
    let state: AppState

    func build() -> NSMenu {
        let menu = NSMenu()
        // Without this, AppKit ignores `isEnabled` and auto-enables everything.
        menu.autoenablesItems = false

        let casting = state.panel == .casting
        let castable = state.panel == .idleCastable || casting

        menu.addItem(action(casting ? "Cast this tab instead" : "Cast this tab",
                            key: "C", modifiers: [.command, .shift],
                            enabled: castable) { Task { await state.castCurrentTab() } })
        menu.addItem(action("Cast clipboard URL") { Task { await PortServices.shared.castClipboard() } })
        menu.addItem(.separator())
        // port: files, slideshow, queue, notifications, Settings
        PortMenu.items { action($0, key: $1, modifiers: $2, enabled: $3, handler: $4) }.forEach(menu.addItem)
        menu.addItem(.separator())

        if state.installedBrowsers.count > 1 {
            menu.addItem(submenu("Source", items: state.installedBrowsers.map { browser in
                action(browser.displayName) { Task { await state.select(browser: browser) } }
            }))
        }
        if !state.devices.isEmpty {
            menu.addItem(submenu("Device", items: state.devicesByKind.map { device in
                let item = action(state.chooserLabel(device, translate: { tr($0) })) {
                    Task { await state.select(device: device) }
                }
                item.state = device == state.selectedDevice ? .on : .off
                return item
            }))
        }
        // Port: TVs on Tailscale, what works away from home (RemoteAccessView.swift)
        menu.addItem(action("Remote access (Tailscale)…") { RemoteAccessWindow.show(state: state) })
        menu.addItem(.separator())

        menu.addItem(action(state.status.isPlaying ? "Pause" : "Play",
                            enabled: casting) { Task { await state.togglePlayPause() } })
        menu.addItem(action("Back \(AppState.seekStep)s", enabled: casting) {
            Task { await state.seek(by: -AppState.seekStep) }
        })
        menu.addItem(action("Forward \(AppState.seekStep)s", enabled: casting) {
            Task { await state.seek(by: AppState.seekStep) }
        })

        // NSMenu cannot host a slider, so offer presets instead.
        menu.addItem(submenu("Volume — \(state.volume)%",
                             items: stride(from: 0, through: 100, by: 10).map { level in
            let item = action("\(level)%") { state.setVolume(level) }
            item.state = abs(state.volume - level) < 5 ? .on : .off
            return item
        }))

        menu.addItem(.separator())
        // Port: scenes and the sleep timer (RemoteMore.swift)
        RemoteStatusMenu.items(state: state).forEach { menu.addItem($0) }
        menu.addItem(.separator())
        menu.addItem(action("Stop casting", key: ".", modifiers: [.command],
                            enabled: casting) { Task { await state.stopCasting() } })
        menu.addItem(.separator())
        menu.addItem(LiveMenu.item(state: state))   // port: TV screen (scrcpy), LiveUI.swift
        menu.addItem(.separator())

        menu.addItem(action("Tools & Catalog…") { ToolsWindowController.shared.show(state: state) })
        let login = action("Open at Login") { LoginItem.toggle() }
        login.state = LoginItem.isEnabled ? .on : .off
        menu.addItem(login)

        menu.addItem(action(Lang.switchTitle) { Lang.toggle() })
        menu.addItem(action("Quit Flingport", key: "q", modifiers: [.command]) {
            NSApp.terminate(nil)
        })
        return menu
    }

    // MARK: - helpers

    private func action(_ title: String,
                        key: String = "",
                        modifiers: NSEvent.ModifierFlags = [],
                        enabled: Bool = true,
                        handler: @escaping () -> Void) -> NSMenuItem {
        let item = NSMenuItem(title: tr(title), action: #selector(Trampoline.fire), keyEquivalent: key)
        item.keyEquivalentModifierMask = modifiers
        item.isEnabled = enabled
        let trampoline = Trampoline(handler)
        item.target = trampoline
        item.representedObject = trampoline   // keeps the trampoline alive
        return item
    }

    private func submenu(_ title: String, items: [NSMenuItem]) -> NSMenuItem {
        let parent = NSMenuItem(title: tr(title), action: nil, keyEquivalent: "")
        let sub = NSMenu()
        sub.autoenablesItems = false
        items.forEach { sub.addItem($0) }
        parent.submenu = sub
        return parent
    }
}

/// `NSMenuItem` needs an ObjC target; this carries a Swift closure to one.
final class Trampoline: NSObject {
    private let handler: () -> Void
    init(_ handler: @escaping () -> Void) { self.handler = handler }
    @objc func fire() { handler() }
}
