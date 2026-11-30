// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Foundation

/// Port (desktop `fling_layout.py`): the panel's layout, chosen by the person — the order of the
/// blocks, which ones show, tiles per row and the size of the keys, with three presets. Kept in
/// UserDefaults ("panelLayout"). Only these blocks move or hide: the ADB and LIVE blocks, the
/// menu rows and the TV chooser are not in the list, so no stored value can move or hide them.
/// The remote's blocks (tv … keyboard) stay together; "cast" goes above or below them.
public struct PanelLayout: Codable, Equatable, Sendable {
    public var preset: String?
    public var order: [String]
    public var hidden: [String]
    public var tiles: Int            // 0: Flingport picks (4 per row)
    public var keys: String          // "s" | "m" | "l"

    /// id → English name (the editor translates).
    public static let blocks: [(id: String, name: String)] = [
        ("cast", "Now playing and casting"), ("tv", "On the TV"), ("apps", "Apps"),
        ("modes", "Arrows and modes"), ("volume", "Volume"), ("keyboard", "Keyboard"),
    ]
    public static let ids = blocks.map(\.id)
    public static let tileChoices = [0, 2, 3, 4, 5]
    public static let keyScales: [String: Double] = ["s": 0.85, "m": 1.0, "l": 1.25]
    public static let presetIDs = ["classic", "compact", "big"]
    public static let presetNames = ["classic": "Classic", "compact": "Compact", "big": "Big keys"]
    public static let defaultPreset = "classic"
    static let storeKey = "panelLayout"

    public static func preset(_ id: String) -> PanelLayout {
        switch id {
        case "compact":
            return PanelLayout(preset: "compact", order: ["cast", "tv", "modes", "volume", "apps", "keyboard"],
                               hidden: [], tiles: 5, keys: "s")
        case "big":
            return PanelLayout(preset: "big", order: ["tv", "modes", "volume", "apps", "keyboard", "cast"],
                               hidden: [], tiles: 3, keys: "l")
        default:
            return PanelLayout(preset: "classic", order: ids, hidden: [], tiles: 0, keys: "m")
        }
    }

    public static var standard: PanelLayout { preset(defaultPreset) }

    /// Whatever was stored → a layout the panel can show: unknown ids, duplicates and wrong
    /// values dropped; blocks it doesn't mention come back after their default neighbour.
    public func normalized() -> PanelLayout {
        var order: [String] = []
        for b in self.order where Self.ids.contains(b) && !order.contains(b) { order.append(b) }
        for (i, b) in Self.ids.enumerated() where !order.contains(b) {
            let before = Self.ids[..<i].compactMap { order.firstIndex(of: $0) }
            order.insert(b, at: (before.max() ?? -1) + 1)
        }
        var hidden: [String] = []
        for h in self.hidden where Self.ids.contains(h) && !hidden.contains(h) { hidden.append(h) }
        var out = PanelLayout(preset: nil, order: order, hidden: hidden,
                              tiles: Self.tileChoices.contains(tiles) ? tiles : 0,
                              keys: Self.keyScales[keys] != nil ? keys : "m")
        if let p = preset, Self.presetIDs.contains(p), out.same(as: Self.preset(p)) { out.preset = p }
        return out
    }

    public func same(as b: PanelLayout) -> Bool {
        order == b.order && tiles == b.tiles && keys == b.keys && Set(hidden) == Set(b.hidden)
    }

    public func moving(_ block: String, by step: Int) -> PanelLayout {
        var l = self
        if let i = l.order.firstIndex(of: block) {
            let j = max(0, min(l.order.count - 1, i + step))
            l.order.insert(l.order.remove(at: i), at: j)
        }
        l.preset = nil
        return l.normalized()
    }

    public func toggling(_ block: String) -> PanelLayout {
        var l = self
        if let i = l.hidden.firstIndex(of: block) { l.hidden.remove(at: i) } else if Self.ids.contains(block) { l.hidden.append(block) }
        l.preset = nil
        return l.normalized()
    }

    public func shows(_ block: String) -> Bool { !hidden.contains(block) }
    public var keyScale: Double { Self.keyScales[keys] ?? 1 }
    public var tilesPerRow: Int { tiles == 0 ? 4 : tiles }
    /// The casting block goes above the remote when it comes before every remote block.
    public var castFirst: Bool { order.first == "cast" }
    /// The remote's blocks in order (cast left out).
    public var remoteOrder: [String] { order.filter { $0 != "cast" } }

    public static func load(_ defaults: UserDefaults = .standard) -> PanelLayout {
        guard let d = defaults.data(forKey: storeKey), let l = try? JSONDecoder().decode(PanelLayout.self, from: d) else {
            return standard
        }
        return l.normalized()
    }

    public func save(_ defaults: UserDefaults = .standard) {
        let l = normalized()
        if l.same(as: Self.standard) { defaults.removeObject(forKey: Self.storeKey); return }
        if let d = try? JSONEncoder().encode(l) { defaults.set(d, forKey: Self.storeKey) }
    }
}
