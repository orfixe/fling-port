// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Testing
import Foundation
@testable import FlingKit

/// Port: the panel layout's rules (desktop tests/test_layout.py).
struct PanelLayoutTests {
    @Test func normalizeDropsJunkAndRestoresBlocks() {
        let raw = PanelLayout(preset: "nope", order: ["volume", "header", "volume", "cast"],
                              hidden: ["menu", "apps", "apps"], tiles: 9, keys: "xl")
        let l = raw.normalized()
        #expect(Set(l.order) == Set(PanelLayout.ids) && l.order.count == PanelLayout.ids.count)
        #expect(l.order.first == "tv" || l.order.contains("volume"))
        #expect(l.hidden == ["apps"])
        #expect(l.tiles == 0 && l.keys == "m")
        #expect(l.preset == nil)
    }

    @Test func missingBlockComesBackAfterItsNeighbour() {
        let l = PanelLayout(preset: nil, order: ["cast", "tv", "modes", "volume", "keyboard"], hidden: [], tiles: 0, keys: "m").normalized()
        #expect(l.order == ["cast", "tv", "apps", "modes", "volume", "keyboard"])
    }

    @Test func presets() {
        #expect(PanelLayout.standard.normalized().preset == "classic")
        #expect(PanelLayout.preset("big").normalized().preset == "big")
        #expect(PanelLayout.preset("big").castFirst == false)
        #expect(PanelLayout.preset("compact").tilesPerRow == 5)
        #expect(PanelLayout.preset("big").keyScale == 1.25)
        #expect(PanelLayout.standard.tilesPerRow == 4)
        #expect(PanelLayout.standard.remoteOrder == ["tv", "apps", "modes", "volume", "keyboard"])
    }

    @Test func moveAndToggle() {
        let l = PanelLayout.standard.moving("cast", by: 1)
        #expect(l.order.prefix(2) == ["tv", "cast"])
        #expect(l.preset == nil)
        #expect(PanelLayout.standard.moving("cast", by: -3).order.first == "cast")
        let h = PanelLayout.standard.toggling("keyboard")
        #expect(!h.shows("keyboard"))
        #expect(h.toggling("keyboard").shows("keyboard"))
        #expect(PanelLayout.standard.toggling("menu").hidden.isEmpty)
    }

    @Test func storedAndDefaultForgotten() {
        let d = UserDefaults(suiteName: "layout-\(UUID().uuidString)")!
        #expect(PanelLayout.load(d) == .standard)
        PanelLayout.preset("big").save(d)
        #expect(PanelLayout.load(d).preset == "big")
        PanelLayout.standard.save(d)
        #expect(d.data(forKey: "panelLayout") == nil)
    }
}
